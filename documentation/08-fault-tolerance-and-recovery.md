# Fault Tolerance and Recovery

## Core Fault Tolerance Guarantees

The Distributed Job Scheduler provides at-least-once execution semantics for external effects. Exactly-once is impossible for arbitrary HTTP calls, SQL scripts, or database operations; downstream idempotency is required.

### Failure Categories and Retry Decisions

The `FailureClassifier` maps failed ack errors/exceptions to a bounded `FailureCategory` and decides retryability from `retry.retryable-categories` configuration:

| Category | Description | Retryable by Default |
|---|---|---|
| TRANSIENT | Intermittent failure, likely to succeed on retry | Yes |
| PERMANENT | Configuration/syntax error, will not succeed on retry | No |
| TIMEOUT | Downstream timeout (HTTP/SQL) | Yes |
| WORKER_UNAVAILABLE | Worker offline, draining, or no capacity | Yes |
| LEASE_EXPIRED | Lease expired, reconciler will requeue | Yes |
| EXECUTION_ERROR | Job execution error (varies) | Configurable |
| CONFIGURATION_ERROR | Invalid job config, bad payload | No |
| VALIDATION_ERROR | Input validation failed | No |
| CANCELLED | Cooperative cancellation requested | No |
| UNKNOWN | Uncategorized failure | Yes |

### Retry Policy

`RetryPolicy` computes `min(maxDelay, base * multiplier^n)` with configurable jitter:

- `base` = `retry.base-delay-seconds` (default 60s)
- `multiplier` = `retry.multiplier` (default 2.0)
- `jitter-percent` = `retry.jitter-percent` (default 100 = full jitter, 0 = deterministic)
- `maxDelay` = `retry.max-delay-seconds` (default 3600s = 1h)
- Formula: `delay = min(max, base * multiplier^n)` then `final = bound * (1 - j) + U(0, bound * j)`

Example (100% jitter, base 60s, multiplier 2):
- Attempt 1: min(3600, 60*2^1) = 120s → U(0, 120s)
- Attempt 2: min(3600, 60*2^2) = 240s → U(0, 240s)
- Attempt 3: min(3600, 60*2^3) = 480s → U(0, 480s)
- Attempt 4: min(3600, 60*2^4) = 960s → U(0, 960s)
- Attempt 5+: capped at 3600s (1h) with full jitter

### Persistence of Retry Diagnostics (Feature 6)

Attempt rows now store category/decision/delay/next retry diagnostics:

| Field | Purpose |
|---|---|
| `failureCategory` | Classified failure category |
| `retryDecision` | RETRY, NO_RETRY, EXHAUSTED, or CANCELLED |
| `retryDelaySeconds` | Computed backoff delay |
| `nextRetryAt` | When the retry should next be attempted |
| `leaseExpired` | Whether lease expired during this attempt |
| `errorCode` | Bounded error code (never full stack trace) |

Terminal run statuses based on retry budget:

| Status | Condition |
|---|---|
| `FAILED` | Retry budget exhausted (`attempt_count >= maxAttempts`) and not dead-lettered |
| `EXHAUSTED` | All attempts consumed, dead-lettered as terminal |
| `CANCELLED` | `cancel_requested=true` converged by operator or reconciler |

### Dead-Letter Metadata

Terminal `FAILED`/`EXHAUSTED` runs store dead-letter metadata:

- `deadLettered` = true when terminal FAILED/EXHAUSTED with dead-letter metadata
- `deadLetteredAt` = timestamp when dead-lettered
- `deadLetterReason` = sanitized bounded dead-letter reason (max 300 chars, audited)

Dead-lettered runs are **never** auto-revived. Operators must manually intervene.

### Lease Reconciler (Feature 5/6 Boundary)

The `LeaseReconciler` runs every 30s (`SCHEDULER_RECONCILER_MS`) and provides:

1. **Expired lease detection**: Finds RUNNING runs where `lease_expires_at < now()`
2. **Per-run REQUIRES_NEW TX**: Each run processed in its own transaction
3. **TIMED_OUT attempts**: Records attempt with `status='TIMED_OUT'` and `failureCategory=LEASE_EXPIRED`
4. **Requeue with backoff**: Updates run to QUEUED with `next_attempt_at = full_jitter(attempt_count)`
5. **Exhaustion handling**: If `attempt_count >= max_attempts`, marks run EXHAUSTED with `exhausted_at=now()`
6. **Cancel convergence**: If `cancel_requested=true` on RUNNING run, converges to CANCELLED

**Important**: FAILED runs are NEVER revived automatically. EXHAUSTED runs are NEVER revived automatically.

### Manual Retry and Rerun

#### Normal Retry (`POST /runs/{id}/retry`)
- Works when `FAILED`/`CANCELLED` and `attemptCount < maxAttempts`
- Creates new attempt, requeues run with backoff
- **ADMIN-only override**: When `attemptCount >= maxAttempts` or run is `EXHAUSTED`, ADMIN must send `{"overrideExhausted": true, "reason": "..."}`
- Override extends `maxAttempts` by one without deleting/reusing attempt rows
- Sanitized reason is audited
- OPERATOR requests for exhausted override return 403
- Exhausted retry without override returns 409

#### Rerun (`POST /runs/{id}/rerun`)
- Terminal sources only (source untouched)
- Creates a new manual run carrying the payload override
- Use when wanting a clean identity instead of extending the exhausted run
- Source run remains unchanged (terminal status preserved)

#### Cancel Run (`POST /runs/{id}/cancel`)
- QUEUED stops durably
- RUNNING sets `cancel_requested=true` (side effects may continue)
- Terminal returns 409 Conflict
- Cooperative: worker checks `cancel_requested` before/after each step

### Scheduler Restart Safety

- `next_attempt_at` and cursors (`last_slot_at`) are durable across restarts
- On boot, the poller resumes from where it left off
- Missed slots collapse to latest-only (LATEST_ONLY misfire policy by default)
- No catch-up flood by default
- Retry backoff (`next_attempt_at`) persists in DB, survives restarts
- Dispatch queue capacity bounded (`SCHEDULER_DISPATCH_QUEUE_CAPACITY` = 100)

### Worker Failure Detection

1. **Heartbeat timeout**: `WORKER_HEARTBEAT_TIMEOUT_S` (default 90s) = 3 × `WORKER_HEARTBEAT_MS` (default 30s)
2. **Stale detection**: After timeout, worker liveness becomes STALE
3. **Offline detection**: After `WORKER_OFFLINE_TIMEOUT_S` (default 300s), liveness becomes OFFLINE
4. **Selection avoidance**: Scheduler skips INACTIVE/DRAINING/OFFLINE workers automatically
5. **No automatic failover**: If no suitable worker available, run remains QUEUED until suitable worker appears

### Dashboard Failure Overview

The Failures overview page provides:

- Bounded counts by category, retry decisions, dead letters
- `/runs/dead-letters` endpoint for terminal dead-letter runs
- `/runs/failures/summary` for failure/dead-letter overview
- Per-run attempt diagnostics: category, retry decision, delay, next retry time, `leaseExpired`, `errorCode`
- Run filters: `failureCategory`, `deadLettered`, `search`, allow-listed `sort`/`direction`
- Enriched run/attempt DTOs

### Failure Metrics (Prometheus)

| Metric | Description |
|---|---|
| `scheduler_failures{category="..."}` | Failure counts by category |
| `scheduler_retries_scheduled` | Retries scheduled (gauge/incrementing) |
| `scheduler_retries_succeeded` | Retries that succeeded |
| `scheduler_retries_exhausted` | Retries exhausted (run became EXHAUSTED/FAILED) |
| `scheduler_dead_letters{category="..."}` | Dead-letter counts by category |
| `scheduler_dead_letters_count` | Total dead-lettered runs (gauge) |
| `scheduler_manual_retries` | Manual retries triggered via API |
| `scheduler_manual_retry_overrides` | ADMIN-only exhausted-budget retry overrides |
| `scheduler_manual_reruns` | Manual reruns triggered via API |
| `scheduler_recovery_errors` | Reconciler errors (cannot recover some rows) |

### Operational Procedures

#### Stuck Leases (RUNNING, lease expired, no progress)
1. Check scheduler logs for reconciler errors
2. Verify ShedLock row churn (`shedlock` table `lock_until` advancing)
3. Confirm DB connectivity
4. **Do NOT manually flip status** — use `POST /runs/{id}/cancel`, which converges safely
5. If necessary, ADMIN can override with exhausted retry (`overrideExhausted=true`)

#### Worker Failure
1. Stale/INACTIVE and draining/offline workers are skipped automatically
2. `excludeWorkerId` failover sends retries elsewhere
3. Restart/replace the worker; on boot it re-registeres (same `workerName` → deliberate activation ACTIVE + ONLINE)
4. If replacing a disabled worker, explicit re-registration re-enables it
5. In-flight runs recover via lease expiry — never assume side effects stopped
6. Check attempt history for duplicates on non-idempotent endpoints

#### Retry Storm (Same job failing every poll)
1. Pause the job (`PATCH /jobs/{id}/pause`) to stop new slots
2. Inspect `GET /runs/failures/summary` and `failureReason`/`failureCategory` on `GET /runs?jobId=...`
3. Fix downstream/payload root cause
4. `retry` individual runs or `resume` the job
5. Backoff defaults: full-jitter exponential (base 60s, multiplier 2, cap 1h) or deterministic when `retry.jitter-percent=0`

#### Dead-Lettered Runs (FAILED non-retryable or EXHAUSTED)
1. These are terminal and never auto-revived
2. Inspect `GET /runs/dead-letters?failureCategory=...` and `GET /runs/{id}/attempts`
3. Fix job configuration, payload, or downstream
4. Normal retry (`POST /runs/{id}/retry`) works only when attempts remain (`FAILED`/`CANCELLED` with `attemptCount < maxAttempts`)
5. Retrying an EXHAUSTED run requires ADMIN with `{"overrideExhausted": true, "reason": "..."}`
6. `POST /runs/{id}/rerun` (terminal sources only) creates a new manual run carrying the payload override
7. Never edit run status directly in the DB

#### Database Outage
1. Health check fails (`/actuator/health` → DOWN)
2. Scheduler pauses polling (no new dispatches during outage)
3. Liveness/readiness checks separate; kubernetes probes available
4. No scheduling during outage; recovers when DB connectivity restored
5. On recovery, poller resumes; missed slots collapse to latest-only

#### Clock Skew
- NTP required; lease 60s > typical clock skew
- Lease expiry anomalies possible with significant skew
- Documented assumption: system clocks synchronized within acceptable tolerance