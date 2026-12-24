# Operations Runbook

## Service layout

Same jar, two profiles: `--spring.profiles.active=scheduler` (`:8080`) and
`worker` (`:8081`, `WORKER_NAME/HOST/PORT` env). Both share one PostgreSQL.
Compose reference: `docker-compose.yml` (postgres:16 + scheduler + 2 workers).
`DISPATCH_MODE=legacy|shadow|durable` (default `durable`); see `docs/cutover.md`.

## Health signals

- `GET /actuator/health` (open), `/actuator/prometheus` (ADMIN).
- `GET /monitoring/summary` (ADMIN): the same queue/worker aggregates in a
  browser-safe envelope — this is what the dashboard polls, never Prometheus.
- Key metrics: `scheduler_queue_depth` (QUEUED), `scheduler_queue_oldest_due_age_seconds`
  (longest-waiting queued run — alert source for dispatch stalls), RUNNING gauge,
  `scheduler_runs_created/claimed`, `scheduler_attempts{outcome}`, `scheduler_acks_rejected`,
  `scheduler_dispatch_send_failures{classification}`, `scheduler_leases_recovered`, `scheduler_misfire_slots_skipped`.
- Logs: scheduler poll/dispatch/claim lines; `AUDIT` logger for job/worker/run mutations (redacted); worker logs carry `traceId` (`job-<id>-run-<id>-attempt-<n>`).

## Alert thresholds (starting points, tune per workload)

| Signal | Threshold | Meaning |
|---|---|---|
| `scheduler_queue_depth` growing for >10 min | >100 or oldest `next_attempt_at` age >15 min | dispatcher stalled / no workers |
| `scheduler_attempts{outcome="failed"}` rate spike | >5× 1h baseline for 10 min | systemic executor or downstream failure |
| `scheduler_acks_rejected` rising | >0 sustained | fencing churn — two schedulers fighting or clock skew |
| `scheduler_leases_recovered` rising | >10/5 min | worker crashes or superseded leases (renewal covers healthy long executions, so sustained recovery means real failures) |
| `scheduler_dispatch_send_failures{classification="ambiguous"}` | any sustained | network flakiness; reconciler load follows |
| worker `lastHeartbeat` age | >3× timeout (default 90s → 4.5 min) | worker down; monitor marks INACTIVE, selection avoids it |
| `scheduler_misfire_slots_skipped` jump | >0 after deploy/restart | expected after downtime; investigate if continuous |

## Incident procedures

**Stuck leases (RUNNING, lease expired, no progress).** The reconciler requeues
automatically within ~30s + lease 60s. If a run stays RUNNING: check scheduler
logs for reconciler errors, verify ShedLock row churn (`shedlock` table
`lock_until` advancing), confirm DB connectivity. Do NOT manually flip status —
use `POST /runs/{id}/cancel`, which converges safely.

**Worker failure.** INACTIVE workers are skipped automatically; `excludeWorkerId`
failover sends retries elsewhere. Restart/replace the worker; on boot it
re-registers (same `workerName` → upsert ACTIVE). In-flight runs recover via
lease expiry — never assume their side effects stopped; check attempt history
for duplicates on non-idempotent endpoints.

**Retry storm (same job failing every poll).** Pause the job
(`PATCH /jobs/{id}/pause`) to stop new slots, inspect `failureReason` on
`GET /runs?jobId=…`, fix downstream/payload, then `retry` individual runs or
`resume`. Backoff is full-jitter capped at 1h (`retry.base/max-delay-seconds`).

**Duplicate-execution report.** Collect `runId`s + attempt rows
(`GET /runs/{id}/attempts`): two `SUCCEEDED` rows for one logical run means an
ownership bug — capture fencing values and scheduler logs around both claims,
then follow the rollback path in `docs/cutover.md`. Duplicate *attempts* after a
timeout with a non-idempotent downstream is expected behavior, not a bug —
mitigate with downstream idempotency keys (propagated automatically for HTTP).

**Scheduler restart.** Safe by design: `next_attempt_at` and cursors
(`last_slot_at`) are durable. On boot the poller resumes; missed slots collapse
to latest-only (logged + metered). No catch-up flood by default.

## Backup, recovery, migrations

- Back up PostgreSQL before every Flyway version bump (`pg_dump job_scheduler`).
- Fresh installs migrate V1→V5 automatically. Existing pre-Flyway databases:
  `flyway baseline -baselineVersion=1`, then `validate` + `info` (see
  `docs/migration-runbook.md`). Never set `ddl-auto` back to `update`.
- Rollback of code: redeploy previous image; `job_run` rows from newer code are
  forward-compatible reads (new columns nullable). Downgrade across V5 is safe
  for legacy mode; durable-mode runs created by newer code finish under the old
  reconciler only if its queries tolerate the columns (they select `*` via JPA —
  unknown columns are ignored on read; writes omit them). Test rollback in
  staging before relying on it.
