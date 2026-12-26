# Operations Runbook

## Service layout

Same jar, two profiles: `--spring.profiles.active=scheduler` (`:8080`) and
`worker` (`:8081`, `WORKER_NAME/HOST/PORT` env). Both share one PostgreSQL.
Compose reference: `docker-compose.yml` (postgres:16 + scheduler + 2 workers).
`DISPATCH_MODE=legacy|shadow|durable` (default `durable`); see `documentation/cutover.md`.

## Health signals

- `GET /actuator/health` (open), `/actuator/prometheus` (ADMIN).
- `GET /monitoring/summary` (ADMIN): the same queue/worker aggregates in a
  browser-safe envelope â€” this is what the dashboard polls, never Prometheus.
- Key metrics: `scheduler_queue_depth` (QUEUED), `scheduler_queue_oldest_due_age_seconds`
  (longest-waiting queued run â€” alert source for dispatch stalls), RUNNING gauge,
  `scheduler_runs_created/claimed`, `scheduler_attempts{outcome}`, `scheduler_acks_rejected`,
  `scheduler_dispatch_send_failures{classification}`, `scheduler_leases_recovered`, `scheduler_misfire_slots_skipped`.
- Feature 6 failure/recovery metrics (bounded category/decision labels only):
  `scheduler_failures{category}`, `scheduler_retries_scheduled`,
  `scheduler_retries_succeeded`, `scheduler_retries_exhausted`,
  `scheduler_dead_letters{category,reason}`, `scheduler_dead_letters_count` (gauge),
  `scheduler_manual_retries`, `scheduler_manual_retry_overrides`,
  `scheduler_manual_reruns`, `scheduler_recovery_errors`.
- Failure triage without Prometheus: `GET /runs/failures/summary` (counts by
  category, retry decisions, dead letters), `GET /runs/dead-letters`, and
  `GET /runs?deadLettered=true&failureCategory=...`. Run responses include
  sanitized `failureReason`, `failureCategory`, `deadLettered*`; per-run
  attempts include category, retry decision, delay, next retry time,
  `leaseExpired`, and `errorCode` (never `leaseToken`).
- Logs: scheduler poll/dispatch/claim lines; `AUDIT` logger for job/worker/run mutations (redacted); worker logs carry `traceId` (`job-<id>-run-<id>-attempt-<n>`).

## Alert thresholds (starting points, tune per workload)

| Signal | Threshold | Meaning |
|---|---|---|
| `scheduler_queue_depth` growing for >10 min | >100 or oldest `next_attempt_at` age >15 min | dispatcher stalled / no workers |
| `scheduler_attempts{outcome="failed"}` rate spike | >5Ã— 1h baseline for 10 min | systemic executor or downstream failure |
| `scheduler_acks_rejected` rising | >0 sustained | fencing churn â€” two schedulers fighting or clock skew |
| `scheduler_leases_recovered` rising | >10/5 min | worker crashes or superseded leases (renewal covers healthy long executions, so sustained recovery means real failures) |
| `scheduler_dispatch_send_failures{classification="ambiguous"}` | any sustained | network flakiness; reconciler load follows |
| worker `lastHeartbeat` age | >3Ã— timeout (default 90s â†’ 4.5 min) | worker down; monitor marks STALE then OFFLINE liveness, selection avoids it |
| `scheduler_misfire_slots_skipped` jump | >0 after deploy/restart | expected after downtime; investigate if continuous |
| `scheduler_dead_letters{reason="non_retryable"}` rising | >0 sustained for a job | permanent/config/validation failure; automatic retry will not help |
| `scheduler_retries_exhausted` / `scheduler_dead_letters{reason="exhausted"}` rising | above baseline | retry budget spent; inspect failure categories and downstream health |
| `scheduler_recovery_errors` rising | >0 sustained | reconciler cannot recover some rows; check DB logs/constraints immediately |

## Incident procedures

**Stuck leases (RUNNING, lease expired, no progress).** The reconciler requeues
automatically within ~30s + lease 60s. If a run stays RUNNING: check scheduler
logs for reconciler errors, verify ShedLock row churn (`shedlock` table
`lock_until` advancing), confirm DB connectivity. Do NOT manually flip status â€”
use `POST /runs/{id}/cancel`, which converges safely.

**Worker failure.** Stale/INACTIVE and draining/offline workers are skipped
automatically with no fallback; `excludeWorkerId` failover sends retries
elsewhere. Restart/replace the worker; on boot it re-registers (same
`workerName` â†’ deliberate activation ACTIVE + ONLINE). If replacing a disabled
worker, explicit re-registration re-enables it. In-flight runs recover via
lease expiry â€” never assume their side effects stopped; check attempt history
for duplicates on non-idempotent endpoints. Admin controls: `enable`, `disable`,
`drain`, `deregister` under `/workers/{id}`; disable/deregister are sticky
OFFLINE and require enable or re-registration to resume.

**Retry storm (same job failing every poll).** Pause the job
(`PATCH /jobs/{id}/pause`) to stop new slots, inspect
`GET /runs/failures/summary` and `failureReason`/`failureCategory` on
`GET /runs?jobId=â€¦`, fix downstream/payload, then `retry` individual runs or
`resume`. Backoff defaults to full-jitter exponential (base 60s, multiplier 2,
cap 1h; `retry.*`) or deterministic when `retry.jitter-percent=0`.

**Dead-lettered runs (FAILED non-retryable or EXHAUSTED).** These are terminal
and never auto-revived. Inspect `GET /runs/dead-letters?failureCategory=â€¦` and
`GET /runs/{id}/attempts` for category/decision/delay/`errorCode`. Fix the job
configuration, payload, or downstream, then:
- Normal retry (`POST /runs/{id}/retry`) works only when attempts remain
  (`FAILED`/`CANCELLED` with `attemptCount < maxAttempts`).
- Retrying an `EXHAUSTED` run (or a run with no budget left) requires an
  **ADMIN** to send `{"overrideExhausted": true, "reason": "..."}`. The override
  extends `maxAttempts` by one without deleting/reusing attempt rows; the
  sanitized reason is audited. OPERATOR requests for override return 403;
  exhausted retry without override returns 409.
- `POST /runs/{id}/rerun` (terminal sources only) creates a new manual run
  carrying the payload override; use it when you want a clean identity instead
  of extending the exhausted run. Never edit run status directly in the DB.

**Duplicate-execution report.** Collect `runId`s + attempt rows
(`GET /runs/{id}/attempts`): two `SUCCEEDED` rows for one logical run means an
ownership bug â€” capture fencing values and scheduler logs around both claims,
then follow the rollback path in `documentation/cutover.md`. Duplicate *attempts* after a
timeout with a non-idempotent downstream is expected behavior, not a bug â€”
mitigate with downstream idempotency keys (propagated automatically for HTTP).

**Scheduler restart.** Safe by design: `next_attempt_at` and cursors
(`last_slot_at`) are durable. On boot the poller resumes; missed slots collapse
to latest-only (logged + metered). No catch-up flood by default.

## Backup, recovery, migrations

- Back up PostgreSQL before every Flyway version bump (`pg_dump job_scheduler`).
  Latest migration is additive `V16__failure_recovery` (Feature 6 attempt/run
  diagnostics and dead-letter backfill); it does not rewrite statuses.
- Fresh installs migrate V1â†’V16 automatically. Existing pre-Flyway databases:
  `flyway baseline -baselineVersion=1`, then `validate` + `info` (see
  `documentation/operations/migration-runbook.md`). Never set `ddl-auto` back to `update`.
- Rollback of code: redeploy previous image; `job_run` rows from newer code are
  forward-compatible reads (new columns nullable). Downgrade across V5 is safe
  for legacy mode; durable-mode runs created by newer code finish under the old
  reconciler only if its queries tolerate the columns (they select `*` via JPA â€”
  unknown columns are ignored on read; writes omit them). Test rollback in
  staging before relying on it.

