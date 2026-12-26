# Job Scheduling Algorithm

## Scheduling Policies

### CRON Scheduling
- Uses 6-field Spring cron expression (e.g., `0 */5 * * * *` for every 5 minutes)
- Timezone-aware via IANA timezone (e.g., `America/New_York`)
- DST-aware slot computation
- Next slot calculated using `next execution time in specified timezone`

### INTERVAL Scheduling
- Fixed-rate recurring job based on elapsed UTC duration
- Configuration: `intervalValue` + `intervalUnit` (SECONDS/MINUTES/HOURS/DAYS)
- Total must not exceed 10 years
- Slots advance by elapsed UTC duration from previous slot, NOT from execution completion
- Occurrence keys: `interval:<zone>:<utc timestamp>`
- Due-candidate query uses `next_run_at` cursor + age bounds

### ONCE Scheduling
- One-time/delayed job: supply exactly one of `runAt` (absolute ISO-8601 UTC) or `delay` (seconds)
- Single run persisted in same transaction as job with `occurrenceKey=once`
- Survives restarts (durable in DB)
- Supplying both, past `runAt`, or cross-type fields rejected with 400
- ONCE job cannot be rescheduled; create a new job instead

## Misfire Policies

| Policy | Behavior |
|---|---|
| **LATEST_ONLY** (default) | Collapse missed slots → run only the latest missed slot. Unaffected by 60s threshold. |
| **SKIP** | Drop missed slots entirely, resume at the next future one |
| **CATCH_UP** | Run every missed slot, bounded by `max-catchup-slots` (default 500) and `max-missed-age-seconds` (default 86400s = 24h) |
| **RUN_ONCE** | Normalized to `LATEST_ONLY` before persist (API alias) |

## Due-Candidate Selection

The scheduler queries for due runs using:

```sql
SELECT * FROM job_run 
WHERE status = 'QUEUED' 
  AND next_attempt_at <= NOW()
ORDER BY next_attempt_at, job.priority DESC, id
LIMIT 50
```

### Priority Ordering
- Primary: `next_attempt_at` (earliest first)
- Secondary: `job.priority` (higher first) - stored but advisory, breaks ties among same-instant due runs
- Tertiary: `id` (lower first, deterministic)

## Occurrence Key Generation

- **CRON**: `cron:<timezone>:<wall-clock-slot>` - wall-clock slot based on cron evaluation
- **INTERVAL**: `interval:<timezone>:<utc-timestamp>` - based on elapsed UTC duration from start
- **ONCE**: `once` - single durable run created in job transaction

## Schedule Validation and Preview

### Schedule Preview
- `POST /jobs/schedule/preview` - validates schedule and preview next fire times (ADMIN; no persistence)
- Returns: `valid`, `message`, `scheduleType`, `timezone`, `nextRuns` array (naive UTC timestamps)

### Schedule Validation
- `POST /jobs/schedule/validate` - same contract as preview, used for admin validation
- Infers `scheduleType` when omitted: interval fields → INTERVAL, runAt/delay → ONCE, expression → CRON, none → immediate ONCE

## Max-Missed-Age Seconds

- Configuration: `SCHEDULER_MAX_MISSED_AGE_S` (default 86400 = 24h)
- Slots older than this many seconds are never materialized (backlog bound for CATCH_UP)
- A fully stale backlog resets the cursor instead of trying to catch up all at once
- 0 disables the bound entirely

## Retry Backoff Policy

Full-jitter exponential backoff computed as:

```
delay = min(maxDelay, base * multiplier^n)
final = bound * (1 - jitter) + U(0, bound * jitter)
```

Where:
- `base` = `retry.base-delay-seconds` (default 60s)
- `multiplier` = `retry.multiplier` (default 2.0)
- `jitter-percent` = `retry.jitter-percent` (default 100 = full jitter)
- `maxDelay` = `retry.max-delay-seconds` (default 3600s = 1h)
- `n` = attempt number (1-indexed)

Example sequence (100% jitter, base 60s, multiplier 2):
- Attempt 1: min(3600, 60*2^1) = 120s → with full jitter: U(0, 120s)
- Attempt 2: min(3600, 60*2^2) = 240s → with full jitter: U(0, 240s)
- Attempt 3: min(3600, 60*2^3) = 480s → with full jitter: U(0, 480s)
- Attempt 4: min(3600, 60*2^4) = 960s → with full jitter: U(0, 960s)
- Attempt 5+: capped at 3600s (1h) with full jitter: U(0, 3600s)

Persistence: `next_attempt_at` stores the computed retry eligibility time, survives restarts.

## Scheduler Concurrency

- **Dispatch concurrency**: `SCHEDULER_DISPATCH_CONCURRENCY` (default 4) - bounded concurrent dispatches
- **Dispatch queue capacity**: `SCHEDULER_DISPATCH_QUEUE_CAPACITY` (default 100) - max queued runs
- **Shutdown timeout**: `SCHEDULER_DISPATCH_SHUTDOWN_S` (default 10s) - graceful shutdown window
- **Poll interval**: `SCHEDULER_POLL_MS` (default 10000ms = 10s)
- **Retry poll interval**: `SCHEDULER_RETRY_POLLER_MS` (default 5000ms = 5s)

## Schedule Generation and Cursor Recalculation

- `schedule_generation` bumped on recurring schedule/timezone edits and resume
- `last_slot_at` tracks the UTC instant of last scheduled slot materialized as a run
- `next_run_at` = next fire time (naive UTC); recurring jobs only
- Cursor recalculation prevents backlog floods on restart
- Misplaced age bounds (`max-missed-age-seconds`) prevent unbounded catch-up