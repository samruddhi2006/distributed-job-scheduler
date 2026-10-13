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
