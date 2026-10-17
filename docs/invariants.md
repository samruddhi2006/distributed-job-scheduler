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
- `Job`: definition + schedule config (`ACTIVE/PAUSED`; legacy `COMPLETED/FAILED`
  values retained for read-compat, not used for scheduling. A rename to
  `ENABLED/DISABLED` is deferred — no behavior change).
- `JobRun`: one logical occurrence (`QUEUED/RUNNING/SUCCEEDED/FAILED/CANCELLED`,
  `next_attempt_at`, lease columns). Retry state lives here.
- `JobAttempt`: one worker try, append-only
  (`CLAIMED/RUNNING/SUCCEEDED/FAILED/TIMED_OUT`).

## Retry policy
- Zero-based index `n` (attempt 1 -> n=0). `maxAttempts = 1 + maxRetries`.
- `d_n = min(maxDelay, baseDelay * 2^n)`; `delay ~ U(0, d_n)` (full jitter, cap on FINAL).
- `next_attempt_at` persisted; poller claims atomically; crash-safe.

## Health vs ownership
- Heartbeat expiry = suspicion (`INACTIVE`), not proof of stop.
- Lease expiry + fencing generation = recovery trigger.
- Slow worker late completion with stale token is rejected.

## Cancellation (convergent, never destructive)
- `QUEUED` cancel transitions durably to `CANCELLED` and is never requeued.
- `RUNNING` cancel sets `cancel_requested`: renewals effectively revoked,
  worker pre-checks and the reconciler converge to `CANCELLED`; in-flight side
  effects may still complete and are recorded, never hidden.
- Terminal states (`SUCCEEDED/FAILED/CANCELLED`) are immutable to late acks.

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
