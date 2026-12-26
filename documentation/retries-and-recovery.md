# Retries & Recovery

> Deep dive into the durable retry mechanism, failure classification,
> dead-letter state, lease reconciliation, and manual recovery paths. See
> `invariants.md` for the formal guarantees and `FEATURE_6_AUDIT.md` for the
> Feature 6 gap analysis.

---

## 1. Retry Policy

**Capped exponential backoff with configurable multiplier and jitter** (Feature 6).
The existing durable `job_run.next_attempt_at` mechanism is unchanged: the
chosen delay and absolute deadline are persisted at ack/reconciliation time, so
retries survive scheduler restarts, crashes, and rolling deployments.

```
n = zero-based retry index (first retry -> n=0)
bound_n = min(maxDelay, baseDelay * multiplier^n)
delay_n = bound_n * (1 - j) + U(0, bound_n * j)     j = jitterPercent / 100
```

| Parameter | Default | Config |
|---|---|---|
| Base delay | 60s | `retry.base-delay-seconds` or per-job `retryDelaySeconds` (>=1) |
| Max delay | 3600s (1h) | `retry.max-delay-seconds` |
| Multiplier | 2.0 | `retry.multiplier` (values <1.0 or non-finite fall back to 2.0) |
| Jitter | 100% (full jitter) | `retry.jitter-percent` (clamped 0..100) |

- **100% jitter** preserves the historical full-jitter behavior:
  `delay ~ U(0, bound_n)`.
- **0% jitter** is deterministic: `delay = bound_n` (capped exponential).
- Intermediate values randomize only the configured fraction of the bound,
  keeping the remainder fixed.
- `schedule(n, base)` returns both `delaySeconds` and `nextAttemptAt` computed
  from **one** jitter sample using an injected `Clock` (tests use a fixed clock
  and deterministic random source). `nextDelay`/`nextAttemptAt` remain for
  compatibility.
- Arithmetic saturates at `maxDelaySeconds`; an extreme `nextAttemptAt`
  overflow is clamped to `LocalDateTime.MAX` rather than throwing.
- A per-job `retryDelaySeconds` replaces the base delay; the global
  `retry.max-delay-seconds` cap still applies.

**Example with default 100% jitter** (base=60s, multiplier=2, max=3600s):

| Attempt (n) | Bound | Delay Range |
|---|---|---|
| 0 (1st retry) | 60s | 0-60s |
| 1 (2nd retry) | 120s | 0-120s |
| 2 (3rd retry) | 240s | 0-240s |
| 3 (4th retry) | 480s | 0-480s |
| 5 | 1920s | 0-1920s |
| 6+ | 3600s (capped) | 0-3600s |

With `jitter-percent=0`, the same bounds are the exact delays (60, 120, 240,
480, ... 3600s).

---

## 2. Failure Classification & Sanitization

Every failed ack is classified deterministically from its error text (and
exception type when a `Throwable` is classified) by `FailureClassifier`. There
is no second failure registry or side channel; the scheduler ack path and lease
reconciler share the same classifier.

| `FailureCategory` | Typical signals |
|---|---|
| `TRANSIENT` | transient/temporary/unavailable, rate limit, connection reset, network/socket I/O, 5xx |
| `PERMANENT` | permanent, unauthorized/forbidden/not found/conflict, disabled, 401/403/404/409 |
| `TIMEOUT` | timeout/timed out/deadline exceeded, 408/504, `SocketTimeoutException`, `TimeoutException` |
| `WORKER_UNAVAILABLE` | no worker/worker offline/unreachable, connection refused, unknown host |
| `LEASE_EXPIRED` | lease expired/superseded/stale/lost, no longer owns the lease |
| `EXECUTION_ERROR` | execution failed/job failed/script failed, worker-reported execution errors |
| `CONFIGURATION_ERROR` | misconfiguration, unknown job type, executor/class not found, unsupported schedule |
| `VALIDATION_ERROR` | validation/invalid input/payload/schema/malformed, 400/422, `IllegalArgumentException` fallback |
| `CANCELLED` | cancellation won |
| `UNKNOWN` | anything not matched |

Classification precedence is deterministic: cancellation, lease expiry,
timeout, worker unavailability, validation, configuration, permanent, transient,
execution error, then `UNKNOWN`.

**Retryable categories** default to
`TRANSIENT,TIMEOUT,WORKER_UNAVAILABLE,LEASE_EXPIRED,EXECUTION_ERROR,UNKNOWN`
(`retry.retryable-categories`). `UNKNOWN` is included to preserve historical
retry-on-any-failure behavior. Non-retryable categories (`PERMANENT`,
`CONFIGURATION_ERROR`, `VALIDATION_ERROR`, `CANCELLED`) are never retried
automatically; an unknown/blank list is empty and therefore retries nothing.
Invalid category names fail configuration (startup) validation.

**Error hygiene.** Before persistence or display, error/reason text is
sanitized (`retry.max-error-length`, default 512, minimum 8):
- ANSI escape sequences and control characters are stripped.
- Stack-trace lines and inline `at ...(...)` frames are dropped.
- Bearer tokens, JSON/`key=value` passwords/tokens/secrets/authorization/
  lease-token/x-worker-token fields and URL userinfo passwords are replaced
  with `[REDACTED]`.
- Whitespace is collapsed and the result is truncated with `...` when longer
  than the maximum length.

Lease tokens are never returned by run/attempt APIs; sanitization is
defense-in-depth for error bodies.

---

## 3. Attempt Diagnostics & Dead-Letter Metadata (V16)

Additive Flyway migration `V16__failure_recovery.sql` adds nullable/defaulted
diagnostics to existing durable tables; no prior migration is edited and no
statuses are rewritten (legacy `FAILED`/`EXHAUSTED` rows are backfilled as dead
letters).

`job_attempt` diagnostics:

| Column | Meaning |
|---|---|
| `failure_category` | Classified category of the failed attempt |
| `retry_decision` | `RETRY`, `NO_RETRY`, `EXHAUSTED`, or `CANCELLED` |
| `retry_delay_seconds` | Persisted delay for a scheduled retry (null otherwise) |
| `next_retry_at` | Persisted absolute next-retry deadline (null otherwise) |
| `lease_expired` | True for a reconciler-recorded `TIMED_OUT` attempt |
| `error_code` | Deterministic code (currently the category name) |

`job_run` dead-letter metadata:

| Column | Meaning |
|---|---|
| `failure_category` | Final failure category for a dead-lettered terminal run |
| `dead_lettered_at` | When the run entered terminal `FAILED`/`EXHAUSTED` |
| `dead_letter_reason` | Sanitized final failure reason (bounded) |

A run is a **dead letter** when `dead_lettered_at IS NOT NULL`, i.e. terminal
`FAILED` (non-retryable failure or exhausted budget) or `EXHAUSTED`. Success,
requeue, cancellation, and manual retry clear the failure/dead-letter metadata
so only terminal dead letters retain it.

`JobRunResponse` exposes `failureCategory`, `deadLettered`, `deadLetteredAt`,
`deadLetterReason` and sanitized `failureReason`. `JobAttemptResponse` exposes
category, decision, delay, next retry time, lease-expired flag and error code.
`JobAttemptSummary` (global list) adds category, decision, lease-expired flag
and error code while still excluding output/error bodies and lease tokens.

---

## 4. Ack Outcomes

The attempt counter (`attempt_count`) is still **incremented at claim time**,
not at completion, reserving the slot so ambiguous outcomes cannot exceed the
retry budget.

| Ack condition | Attempt row | Run outcome |
|---|---|---|
| Lease token/fencing stale or run not RUNNING | None recorded; `acks.rejected` increments | Unchanged |
| Duplicate `(run, attempt_number)` | None (idempotent) | Unchanged |
| Success | `SUCCEEDED`; retry success metric when attempt > 1 | `SUCCEEDED`; failure metadata cleared; ONCE job `COMPLETED` |
| Failure, cancel-requested | `FAILED` with `CANCELLED` decision | `CANCELLED`; failure metadata cleared |
| Failure, non-retryable category | `FAILED`, decision `NO_RETRY` | Terminal `FAILED`, dead-lettered with category/reason; ONCE job `FAILED` |
| Failure, retryable, attempts remain | `FAILED`, decision `RETRY`, delay + next retry persisted | `QUEUED` with `nextAttemptAt`; failure metadata cleared |
| Failure, retryable, `attemptsMade >= maxAttempts` | `FAILED`, decision `EXHAUSTED` | Terminal `EXHAUSTED`, `exhaustedAt` + dead-letter metadata; ONCE job `FAILED` |

Retry/channel semantics are unchanged: stale and duplicate acks record nothing,
cancel wins over an ack, and failed attempts never reuse attempt numbers.

---

## 5. Lease Reconciliation

Runs every 30s (`scheduler.reconciler-ms`), bounded batch of 50
(`scheduler.reconciler-batch-size`), **one short REQUIRES_NEW transaction per
run**, so one poisoned run cannot block recovery of the rest.

For each RUNNING run with `lease_expires_at < now()`:

```
IF cancel_requested
    -> CANCELLED (never requeued; failure metadata cleared)
ELIF attempts >= max_attempts
    -> EXHAUSTED, dead-lettered LEASE_EXPIRED (never auto-revived)
ELSE
    -> classify lease failure as LEASE_EXPIRED
    -> record TIMED_OUT attempt (or mark latest non-terminal attempt TIMED_OUT)
       with decision RETRY, persisted jittered backoff and leaseExpired=true
    -> requeue QUEUED with next_attempt_at (failure metadata cleared)
```

- Requeues use the same `RetryPolicy.schedule` and per-job base delay as the
  normal ack path; exhaustion uses decision `EXHAUSTED`/`LEASE_EXPIRED`.
- A missing attempt row for the reserved slot is still inserted as
  `TIMED_OUT`; an existing `CLAIMED`/`RUNNING` row is updated, preserving
  append-only history and the reserved slot.
- Per-run failures increment `scheduler.recovery.errors` and are retried on the
  next tick without aborting the batch.

---

## 6. Manual Retry, Exhausted Override & Replay

`POST /runs/{id}/retry` continues the same logical run identity and attempt
history. Eligible states are terminal `FAILED`, `EXHAUSTED`, or `CANCELLED`
with the rules below; other states return 409.

| Situation | Rule |
|---|---|
| `FAILED`/`CANCELLED` with `attempts < maxAttempts` | ADMIN or OPERATOR requeues immediately (`nextAttemptAt=now`), clears dead-letter metadata |
| Any terminal run with `attempts >= maxAttempts` | Requires `overrideExhausted=true`; otherwise 409 |
| `EXHAUSTED` without override | 409 (`only ADMIN may retry with overrideExhausted=true`) |
| `overrideExhausted=true` by OPERATOR | 403 (`AccessDeniedException`); enforced server-side |
| `overrideExhausted=true` by ADMIN | Extends `maxAttempts = attempts + 1` (one more slot, never reuses/removes attempt rows), requeues run, clears failure/dead-letter metadata and `cancelRequested` |

The optional `reason` is sanitized, truncated to 300 characters, included in
the audit detail (`run.retry`), and never required. All retries are row-locked
with `findByIdForUpdate` to serialize against claim/ack/reconciler. Metrics
count manual retries and overrides.

`POST /runs/{id}/rerun` creates a brand-new `manual:<uuid>` run carrying the
source run's payload override and never alters the source. Only terminal
(`SUCCEEDED`/`FAILED`/`EXHAUSTED`/`CANCELLED`) sources are allowed (409
otherwise); `Idempotency-Key` semantics are unchanged.

---

## 7. Ambiguous Outcomes & At-Least-Once

The system **cannot distinguish** between these scenarios after a dispatch
timeout:

| Scenario | What Happened | System View |
|---|---|---|
| Worker crashed before starting | No side effects | Ambiguous |
| Worker executed, crashed before ack | Side effects done | Ambiguous |
| Worker executed, ack lost in network | Side effects done | Ambiguous |
| Network partition, worker alive | Side effects may continue | Ambiguous |

The run stays RUNNING; the reconciler records a TIMED_OUT attempt and requeues
when budget remains. This yields **at-least-once** execution. Exactly-once is
NOT guaranteed for arbitrary external side effects.

Idempotency support is unchanged: API executors propagate `Idempotency-Key` to
downstream HTTP, DB queries are read-only, and scripts must handle duplicates.

---

## 8. Cancellation Convergence

| Run State | Cancel Action | Convergence |
|---|---|---|
| QUEUED | `cancelRun()` -> CANCELLED | Immediate, durable |
| RUNNING | `cancelRun()` -> `cancel_requested=true` | Worker checks flag; reconciler converges to CANCELLED |
| SUCCEEDED/FAILED/EXHAUSTED/CANCELLED | 409 Conflict | Already terminal |

Honest semantics: the API returns `sideEffectMayContinue: true` for RUNNING
cancels; the system never claims it stopped an external side effect.

---

## 9. Recovery Scenarios

### 9.1 Scheduler Restart
Cursors and `next_attempt_at` are durable; no in-memory retry state is lost.
Missed cron slots follow the configured misfire policy.

### 9.2 Worker Restart
Workers re-register (upsert by `workerName`) and refresh heartbeat. In-flight
RUNNING leases expire and are recovered by the reconciler as `TIMED_OUT` with
`LEASE_EXPIRED` diagnostics or dead-lettered at budget exhaustion.

### 9.3 Database Outage
Polls fail and increment poll error metrics. After DB recovery, the next tick
resumes; reconciliation errors are contained per run.

### 9.4 Network Partition (Scheduler <-> Worker)
Dispatch timeout is ambiguous; the run remains RUNNING for the reconciler.
If the worker keeps executing, its side effects may complete; diagnostics state
this clearly instead of assuming work stopped.

---

## 10. Metrics for Retry/Recovery Observability

All labels are bounded (category/outcome enums); no run/job/worker identifiers
are used as label values.

| Metric | Type | Description |
|---|---|---|
| `scheduler.failures{category}` | Counter | Failed attempts by bounded failure category |
| `scheduler.retries.scheduled` | Counter | Retries scheduled with persisted backoff |
| `scheduler.retries.succeeded` | Counter | Retried attempts that succeeded |
| `scheduler.retries.exhausted` | Counter | Runs that exhausted their retry budget |
| `scheduler.dead_letters{category,reason}` | Counter | Dead-lettered runs (`reason=non_retryable\|exhausted`) |
| `scheduler.dead_letters.count` | Gauge | Runs currently carrying dead-letter metadata |
| `scheduler.manual.retries` | Counter | Manual retries accepted |
| `scheduler.manual.retry_overrides` | Counter | ADMIN exhausted-budget overrides |
| `scheduler.manual.reruns` | Counter | Terminal runs replayed as new manual runs |
| `scheduler.leases.recovered` | Counter | Expired leases requeued by reconciler |
| `scheduler.attempts{outcome="timed_out"}` | Counter | Reconciler-recorded/updated TIMED_OUT attempts |
| `scheduler.recovery.errors` | Counter | Per-run reconciler failures contained for next tick |
| `scheduler.dispatch.send_failures{classification}` | Counter | Dispatch failures (`unsent`/`ambiguous`) |
| `scheduler.claim.duration.seconds` | Timer | Atomic claim latency |
| `scheduler.queue.oldest_due_age_seconds` | Gauge | Age of oldest due QUEUED run |

---

## 11. Configuration Reference

| Property | Default | Description |
|---|---|---|
| `retry.base-delay-seconds` | 60 | Base delay for exponential backoff |
| `retry.max-delay-seconds` | 3600 | Global cap on backoff (1 hour) |
| `retry.multiplier` | 2.0 | Exponential growth factor for the capped bound (>= 1.0) |
| `retry.jitter-percent` | 100 | Percent of bounded delay randomized (0 = deterministic, 100 = full jitter) |
| `retry.retryable-categories` | `TRANSIENT,TIMEOUT,WORKER_UNAVAILABLE,LEASE_EXPIRED,EXECUTION_ERROR,UNKNOWN` | Categories retried automatically |
| `retry.max-error-length` | 512 | Max sanitized error/reason length persisted or returned |
| `scheduler.reconciler-ms` | 30000 | Reconciler tick interval |
| `scheduler.reconciler-batch-size` | 50 | Max runs reconciled per tick |
| `scheduler.retry-poller-ms` | 5000 | Retry dispatch tick interval |
| `scheduler.retry-batch-size` | 50 | Max runs dispatched per retry tick |
| `worker.heartbeat.timeout-seconds` | 90 | Heartbeat staleness threshold |
| `dispatch.mode` | durable | `legacy` \| `shadow` \| `durable` |

---

## 12. Testing the Retry/Recovery Paths

| Test | Coverage |
|---|---|
| `RetryPolicyTest` | Backoff math, multiplier/jitter (0/50/100%), deterministic schedule, delay bounds, cap, deadline overflow clamping |
| `FailureClassifierTest` | Category rules, retryable config, stack/secret sanitization/redaction, truncation |
| `JobRunServiceTest` | Fenced/duplicate ack, cancel convergence, classification, non-retryable dead letter, retry scheduling, EXHAUSTED/dead letter |
| `LeaseReconcilerTest` | Cancel convergence, TIMED_OUT diagnostics, lease-expired category, EXHAUSTED/dead letter, requeue backoff |
| `RunOpsServiceTest` | Admin override/403, exhausted 409, budget extension `attempts+1`, reason sanitization/audit, terminal-only rerun, filters/sort validation, failure summary aggregation, attempt diagnostics mapping |
| `RunControllerTest` | Retry override forwarding, dead-letter/failure-summary endpoints, bad filter/sort 400s, pagination validation |
| `RunClaimConcurrencyIT` | Multi-scheduler claim races, fencing, overlap enforcement (Docker-gated) |
| `RetryPollerScopeTest` | Claim/dispatch/ack in separate transactions |
| `AuthFlowIT` | Auth matrix (not retry-specific; Docker-gated) |

Run unit tests with `./mvnw test`; PostgreSQL integration tests with
`./mvnw test "-Dci.it=true"` (needs Docker for Testcontainers). In the current
environment Docker/Testcontainers is unavailable, so V16 runtime migration and
concurrency integration tests remain **UNVERIFIED**.

---

*Updated 2026-12-20 (Feature 6). See `invariants.md` for I1-I4 formal guarantees
and `api.md` for endpoint contracts.*
