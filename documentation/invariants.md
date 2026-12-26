# Distributed invariants (must hold after every phase)

1. **Stable identity (I1):** every logical scheduled occurrence has one identity
   `(job_id + occurrence_key)`. DB UNIQUE enforces it; duplicates are rejected.
2. **Single ownership (I2):** at most one worker holds a valid lease
   `(owner + lease_token + fencing + lease_expires_at)` for a run/attempt.
   ShedLock is efficiency only; DB claim is correctness.
3. **Durable transitions (I3):** claim/lease/retry/completion committed to
   PostgreSQL before dispatching or acknowledging.
4. **Duplicate-safe handlers (I4):** attempts may repeat after side effects.
   Workers are idempotent via `(run_id, attempt_number)` and `lease_token`
   checks; late acks with stale tokens are rejected.

## State model
- `Job`: definition + schedule config (`ACTIVE/PAUSED`; `COMPLETED/FAILED` are
  terminal for `ONCE` jobs and retained for legacy read-compat. A rename to
  `ENABLED/DISABLED` is deferred — no behavior change). `schedule_type` is
  `CRON` (recurring expression), `INTERVAL` (fixed-rate recurring, V14) or
  `ONCE` (single `run_at` occurrence, V13). Recurring jobs persist
  `last_slot_at` (cursor), `next_run_at` (informational next fire instant) and
  `schedule_generation` (bumped on schedule/timezone edits and resume).
- `JobRun`: one logical occurrence
  (`QUEUED/RUNNING/SUCCEEDED/FAILED/EXHAUSTED/CANCELLED`, `next_attempt_at`,
  lease columns). Retry state lives here. `EXHAUSTED` is a first-class
  terminal state (V11), distinct from a retryable `FAILED`. Terminal
  `FAILED`/`EXHAUSTED` runs carry dead-letter metadata (V16:
  `failure_category`, `dead_lettered_at`, `dead_letter_reason`).
- `JobAttempt`: one worker try, append-only
  (`CLAIMED/RUNNING/SUCCEEDED/FAILED/TIMED_OUT`). Failed/timeout attempts carry
  diagnostics (V16: `failure_category`, `retry_decision`, `retry_delay_seconds`,
  `next_retry_at`, `lease_expired`, `error_code`).

## Retry policy (Feature 6)
- Zero-based index `n` (attempt 1 -> n=0). `maxAttempts = 1 + maxRetries`.
- `bound_n = min(maxDelay, baseDelay * multiplier^n)` (defaults: base 60s,
  multiplier 2.0, max 3600s; per-job `retryDelaySeconds` replaces only the base).
- `delay_n = bound_n * (1 - j) + U(0, bound_n * j)` where
  `j = jitterPercent / 100`; 100% (default) is full jitter, 0% is deterministic
  capped exponential. Arithmetic saturates at `maxDelay`; deadline overflow
  clamps to `LocalDateTime.MAX`.
- `next_attempt_at` persisted; poller claims atomically; crash-safe.

## Failure classification and dead letters (Feature 6)
- `FailureClassifier` deterministically classifies failed attempts into
  `TRANSIENT/PERMANENT/TIMEOUT/WORKER_UNAVAILABLE/LEASE_EXPIRED/EXECUTION_ERROR/
  CONFIGURATION_ERROR/VALIDATION_ERROR/CANCELLED/UNKNOWN`.
- Retryable categories are configured by `retry.retryable-categories` (default
  `TRANSIENT,TIMEOUT,WORKER_UNAVAILABLE,LEASE_EXPIRED,EXECUTION_ERROR,UNKNOWN`).
  Non-retryable failures become terminal `FAILED` dead letters (`NO_RETRY`) and
  are never retried automatically.
- Retryable failures requeue with decision `RETRY` and persisted delay/deadline
  while `attempts < maxAttempts`; the attempt that reaches the budget becomes
  `EXHAUSTED` (`EXHAUSTED` decision) and is dead-lettered. Cancel-requested acks
  converge `CANCELLED`. Success/requeue/cancellation clear run failure metadata;
  attempt rows are never deleted or reused.
- Stored/returned errors and dead-letter reasons are sanitized (ANSI/control
  stripping, stack-frame removal, redaction of tokens/passwords/secrets/URL
  userinfo) and truncated to `retry.max-error-length` (default 512). Attempt
  diagnostics/lease tokens are never exposed beyond the sanitized fields.
- Terminal dead letters are surfaced by `/runs?deadLettered`/`failureCategory`,
  `/runs/dead-letters`, and `/runs/failures/summary`; metrics use bounded
  category/decision labels only.

## Health vs ownership
- Heartbeat expiry = suspicion (`STALE`, derived `INACTIVE`), then longer expiry
  (`OFFLINE` liveness); never proof of stop. Disabled workers are sticky `OFFLINE`
  status and are not mutated by the health monitor.
- Lease expiry + fencing generation = recovery trigger.
- Slow worker late completion with stale token is rejected.

## Cancellation (convergent, never destructive)
- `QUEUED` cancel transitions durably to `CANCELLED` and is never requeued.
- `RUNNING` cancel sets `cancel_requested`: renewals effectively revoked,
  worker pre-checks and the reconciler converge to `CANCELLED`; in-flight side
  effects may still complete and are recorded, never hidden.
- Terminal states (`SUCCEEDED/FAILED/EXHAUSTED/CANCELLED`) are immutable to late acks.
- Job-level cancel (`POST /jobs/{id}/cancel`) pauses the job, durably marks all
  `QUEUED` runs `CANCELLED`, and sets `cancel_requested` on `RUNNING` runs; it
  does not block waiting for in-flight side effects. Terminal jobs are rejected.

## Delivery guarantees (at-least-once effects, exactly-once claims)
- Claim ownership is exclusive: at most one valid lease per run (I2), enforced
  by row-locked compare-and-set plus fencing — duplicate *claims* are prevented.
- External side effects are at-least-once: ambiguous outcomes (timeouts, crashes
  after side effects) are retried, so non-idempotent handlers may execute more
  than once. HTTP executors propagate `Idempotency-Key`; anything else must be
  idempotent by handler design. Exactly-once execution is NOT claimed.
- Lease renewal is wired (Phase 4): the worker renews its token-gated lease every
  ~20 s while an attempt executes, so healthy long executions are never reclaimed
  mid-flight (proven live on a 75 s execution against the 60 s lease). Renewal
  extends only the current holder's lease; a `false` result flags the session
  superseded and the execution reports failure instead of doing orphaned work.
  If the worker dies, renewals stop with it and the reconciler still recovers.
- Executor timeouts bound every execution path (API honors per-job
  `timeoutSeconds`; script/DB enforce it; scheduler→worker dispatch waits
  job-timeout + 30 s, floor 60 s). A timeout still yields at-least-once
  duplicates on retry — renewal removes the *lease-expiry* duplicate source,
  not the ambiguity source.

## Multi-scheduler assumptions
- Pollers (`jobPoll`, `retryPoll`, reconciler, health monitor) are serialized
  across instances by ShedLock (efficiency); correctness rests on DB constraints
  (`UNIQUE(job_id, occurrence_key)`, `UNIQUE(run_id, attempt_number)`,
  row-locked claims) even if two instances ever overlap.
- Overlap deferral and pause semantics are enforced at dispatch time, so a paused
  job's queued durable runs wait instead of burning attempts.

## Misfire policies (S1)
- `SKIP`: missed slots (older than the 60 s default threshold) are dropped;
  the next due slot is computed from `now()`.
- `LATEST_ONLY` (default; accepted alias `RUN_ONCE`): collapse all missed slots
  into a single latest run; earlier slots are counted as skipped.
- `CATCH_UP`: execute missed slots (bounded per tick by `max-catchup-slots`,
  default 500).
- Maximum missed-execution age (`max-missed-age-seconds`, default 86400):
  slots older than the cutoff are never materialized under any policy. If the
  latest due slot is stale (or a collapsing policy hits the per-tick cap), all
  due slots are skipped and the cursor resets to now. Skipped slots are exposed
  through `metrics.misfireSlotsSkipped`.
- Invalid policy values are rejected with 400 at create/update; global defaults
  are normalized (`RUN_ONCE` → `LATEST_ONLY`).

## One-time scheduling (S2, V13)
- `ONCE` shape: `schedule_expression IS NULL AND run_at IS NOT NULL` plus NULL
  interval fields; `CRON` shape: `schedule_expression IS NOT NULL AND run_at IS NULL`
  plus NULL interval fields; `INTERVAL` shape: interval fields present,
  expression/run_at NULL (DB CHECK `chk_jobs_schedule_shape`).
- Exactly one durable run (`occurrence_key='once'`) is inserted in the same
  transaction as the job, with `next_attempt_at = run_at`.
- `runAt` and `delay` are mutually exclusive; a past `runAt` (>1 s skew) is
  rejected; cross-type fields are rejected. `ONCE` schedule fields are immutable.
- Public status is normalized by `StatusMapper`: `QUEUED` (0 attempts) →
  `PENDING`, `QUEUED` (>0 attempts) → `RETRYING`, `RUNNING` → `RUNNING`,
  `SUCCEEDED` → `COMPLETED`, `FAILED/EXHAUSTED` → `FAILED`, `CANCELLED` →
  `CANCELLED`; internal enums remain the persisted source of truth.

## Interval scheduling (S3, V14)
- `INTERVAL` requires integer `interval_value > 0` and `interval_unit` ∈
  `SECONDS|MINUTES|HOURS|DAYS`; total ≤ 10 years. Other schedule fields rejected.
- Slots are elapsed-time based (UTC), anchored on the previous scheduled slot
  (`last_slot_at`), second-aligned, and never depend on execution completion.
- Occurrence key: `interval:<zone>:<UTC yyyyMMdd'T'HHmmss>` (UTC instant key,
  deterministic across scheduler instances); cron keys remain
  `cron:<zone>:<wall yyyyMMdd'T'HHmmss>`.
- Creation/resume/edit rebase the cursor to now and publish `next_run_at`;
  resume rejects terminal `COMPLETED`/`FAILED` jobs with 409.
- Due detection selects `ACTIVE` `CRON`/`INTERVAL` jobs with
  `next_run_at IS NULL OR next_run_at <= now` using `idx_jobs_due_schedule`.
- Schedule preview/validation and `GET /jobs/{id}/schedule` are read-only and
  use the same `OccurrenceKeyGenerator` as the live engine.

## Worker management (Feature 4, V15)
- Persisted fields are separated: `enabled` (admin intent), `draining`
  (acceptance intent), and `liveness` (`ONLINE|STALE|OFFLINE|UNKNOWN`). Derived
  compatibility `status` (`ACTIVE|INACTIVE|DRAINING|OFFLINE`) is:
  disabled → `OFFLINE`; draining → `DRAINING`; enabled/non-draining/`ONLINE` →
  `ACTIVE`; otherwise `INACTIVE`.
- Selection is hard-filtered with **no fallback**: enabled, not draining,
  `ACTIVE`, `ONLINE`, fresh persisted heartbeat, compatible capabilities, and
  capacity (`running < maxConcurrency`, null = unlimited). Empty pool throws
  and leaves the run `QUEUED`.
- Claims re-check assignability and capacity after locking the job then worker
  row (`FOR UPDATE`), serializing capacity decisions for a worker.
- Registration deliberately activates (`enabled=true`, `draining=false`,
  `liveness=ONLINE`, fresh heartbeat); heartbeats preserve draining and never
  revive disabled/liveness-`OFFLINE` workers. Admin enable clears draining,
  converts `OFFLINE` liveness to `UNKNOWN`, and waits for a fresh heartbeat if
  previously disabled. Disable/deregister is sticky.
- Health monitor transitions `STALE` after `timeout-seconds` (default 90) and
  `OFFLINE` after `offline-timeout-seconds` (default 300), only worsens liveness,
  skips disabled workers, and preserves `DRAINING` status.
- Capabilities are blank/null = all, otherwise normalized uppercase CSV validated
  against `JobType` (`API|SCRIPT|DATABASE`), deduplicated.
- Graceful shutdown drains on SIGTERM; in-flight leases complete or expire via reconciler.

## Exhausted run surfacing and manual recovery (R1, Feature 6)
- A run that spent its retry budget is persisted as `EXHAUSTED` (V11), not
  `FAILED`; `/runs?status=EXHAUSTED` and `?publicStatus=FAILED` both find it.
- `POST /runs/{id}/retry` allows `FAILED`/`CANCELLED` only while attempts
  remain. `EXHAUSTED` (or any run whose attempts are spent) requires
  `overrideExhausted=true` by an **ADMIN**; OPERATOR override returns 403 and
  exhausted retry without override returns 409.
- An override extends `maxAttempts = attempts + 1` (one more slot), clears
  dead-letter metadata/cancel flag, preserves append-only attempt history and
  attempt numbers, and audits the sanitized optional reason.
- `POST /runs/{id}/rerun` is accepted only for terminal sources, mints a new
  `manual:` run identity, and never mutates the source run.
- No automatic revival of exhausted runs by the reconciler or retry poller.
