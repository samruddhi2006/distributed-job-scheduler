# Failure Recovery Runbook

## Worker restart / crash

Workers self-register on boot (upsert by `workerName` — same row, no duplicates,
verified live via container restart).
In-flight legacy attempts: the scheduler thread survives a worker death, so its
synchronous retry loop runs to exhaustion and records FAILED (code-verified;
mid-flight kill timing not staged live).
Durable in-flight runs recover via lease expiry (60 s) → reconciler requeues →
`TIMED_OUT` attempt recorded, never silently dropped.
Verify: `GET /workers` (ACTIVE + fresh `lastHeartbeat`), then recent attempts.

## Scheduler restart

Stateless resume: cron cursor (`last_slot_at`) and retry schedule
(`next_attempt_at`) are durable. Missed slots collapse latest-only (logged +
metered). No catch-up flood. Verify polling resumes in logs
(`Scheduler started... (dispatch.mode=...)` every 15 s).

## Database connectivity loss

Scheduler/worker fail fast on startup without DB (Flyway/Hibernate init).
Transient blips surface as Hikari validation warnings, then self-heal.
Never reset the volume to "fix" connectivity — check `docker logs postgres`,
disk space, and credentials first. Back up with
`docker exec <pg> pg_dump -U postgres job_scheduler > backup.sql` before any
Flyway upgrade.

## Retry-storm triage

1. `PATCH /jobs/{id}/pause` to stop new slots.
2. `GET /runs?jobId=…` → `failureReason` identifies systemic vs transient cause.
3. Fix downstream/payload, then `POST /runs/{id}/retry` (same identity) or
   `/{id}/rerun` (new identity). Backoff is full-jitter, capped at 1 h.

## Duplicate-execution report drill

1. Collect run + attempt rows (`GET /runs/{id}/attempts`).
2. Two `SUCCEEDED` rows for one logical run = ownership bug: capture fencing
   values, scheduler/worker logs around both claims, and freeze deploys.
3. Duplicate *attempts* after timeouts on non-idempotent endpoints = expected
   at-least-once behavior: mitigate with downstream idempotency keys
   (propagated automatically for HTTP executors), not with code hotfixes.

## Cancel semantics reminder

`QUEUED` cancel stops durably. `RUNNING` cancel is cooperative
(`cancelRequested`): renewals revoked, worker/reconciler converge to CANCELLED,
but in-flight side effects may complete — the response says so explicitly.
