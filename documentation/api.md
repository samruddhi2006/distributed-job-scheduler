# API Contracts

Base URL scheduler: `http://localhost:8080`. All scheduler APIs require
authentication — `Authorization: Bearer <token>` from `POST /auth/login`, or
HTTP Basic (DB-backed) for scripts. Two roles: `ADMIN` (everything) and
`OPERATOR` (reads + `POST /runs/**`; job/worker mutations, `/users`, `/audit`,
and the exhausted-budget retry override are ADMIN-only — full matrix in
`security.md`). Worker ingress
`POST /worker/executions` requires `X-Worker-Token`. Every response is wrapped in
`ApiResponse{success, message, data, timestamp}` except `POST /worker/executions`,
which returns a raw `WorkerJobExecutionResponse`. Error shape is
`ErrorResponse{success:false, message, errors[], path, timestamp}`.

**`/api` alias:** every route below is also served under a `/api` prefix
(`/api/jobs`, `/api/runs`, …). An `ApiPathAliasFilter` rewrites `/api/...` to
the canonical path before Spring Security runs, so authentication/authorization
are identical; both spellings hit the same handler. The frontend uses the
unprefixed paths.

Timestamps: response `LocalDateTime` fields (including `runAt`, `nextRunAt`,
`lastSlotAt`, `nextAttemptAt`, `deadLetteredAt`, `nextRetryAt`, `createdAt`)
are **naive UTC** ISO-8601 strings
with no offset (`2026-12-14T14:37:43.076085`) — treat them as UTC. Request
instants such as `runAt` must include `Z` or an offset (they bind to `Instant`).

Conventions: `201` on create/trigger (new resource), `200` on idempotent replay
or state change, `400` validation (incl. wrong current password), `401`
missing/invalid credentials, `403` authenticated but not allowed (role, disabled
account, signup turned off), `404` unknown id, `405` wrong HTTP method, `409`
illegal state transition (retry/cancel ineligible, no eligible worker,
duplicate username), `502` worker communication failure. No endpoint returns
`503`: when no worker is eligible the run stays QUEUED and dispatch reports
`false` (retry on the next tick).

## Auth — `/auth`

| Method | Route | Body | Success |
|---|---|---|---|
| POST | `/auth/signup` | `SignupRequest{username(3–64 word chars), password(8–72, letter+digit, ≠username)}` | 201 `AuthSessionResponse` (auto-login). 403 when `app.auth.allow-signup=false`; 409 duplicate username (case-insensitive); the very first account on an empty DB becomes ADMIN |
| POST | `/auth/login` | `LoginRequest{username, password}` | 200 `AuthSessionResponse`; 401 uniform for unknown user/wrong password (timing-equalized); 403 with reason when the account is disabled |
| POST | `/auth/logout` | — (Bearer header) | 200; revokes exactly the presented token (idempotent) |
| GET | `/auth/me` | — | 200 `UserResponse` for the current principal (Basic or Bearer) |
| POST | `/auth/change-password` | `ChangePasswordRequest{currentPassword, newPassword}` | 200; 400 when `currentPassword` is wrong (deliberately not 401 — the frontend reserves 401 for session expiry); new password must differ from the current one; revokes every OTHER session, keeps the caller's |

`AuthSessionResponse{token, expiresAt, user{id, username, role, enabled, createdAt, lastLoginAt}}`.
Tokens are opaque, expire after `app.auth.token-ttl-hours` (default 12), and are
invalid immediately when the account is disabled or its sessions are revoked.
The dashboard keeps the token in memory only (never localStorage) — a browser
refresh requires re-login.

## Users — `/users` (ADMIN)

| Method | Route | Body | Success |
|---|---|---|---|
| GET | `/users?search&page&size` | Case-insensitive username search, stable `id` order (same `page`/`size` rules as `/jobs`) | 200 `PaginatedResponse<UserResponse>` |
| PATCH | `/users/{id}` | `UpdateUserRequest{role?, enabled?}` (at least one) | 200 `UserResponse`. Disabling revokes all sessions immediately; role changes take effect on the next request. 409 when an admin tries to demote or disable their own account (self-lockout guard) |

## Jobs — `/jobs`

| Method | Route | Body | Success |
|---|---|---|---|
| POST | `/jobs` | `CreateJobRequest{name, description?, type, scheduleType?(CRON|INTERVAL|ONCE), scheduleExpression?(cron), intervalValue?(>0), intervalUnit?(SECONDS|MINUTES|HOURS|DAYS), runAt?(ISO-8601 instant), delay?(≥0 seconds), status, maxRetries?(≥0), retryDelaySeconds?(≥0), payload?(≤256KB), timezone?, allowOverlap?, timeoutSeconds?(≥1), misfirePolicy?(SKIP|LATEST_ONLY|RUN_ONCE|CATCH_UP)}` | 201 `JobResponse`. `scheduleType` is inferred when omitted: interval fields → INTERVAL, `runAt`/`delay` → ONCE, expression present → CRON, none → immediate ONCE. `RUN_ONCE` is accepted as an alias for `LATEST_ONLY` and persisted normalized. |
| GET | `/jobs?status&publicStatus&type&scheduleType&search&sort&direction&page&size` | Server-paginated, stable `id` order. Optional internal `status`, normalized `publicStatus`, `type` (API/SCRIPT/DATABASE), `scheduleType` (`CRON`/`INTERVAL`/`ONCE`), case-insensitive name `search`, allow-listed `sort` + `direction`. `page>=0`, `size` 1–100 (default 20). | 200 `PaginatedResponse<JobResponse>` |
| GET | `/jobs/{id}` | — | 200 `JobResponse` (includes `scheduleType`, `scheduleExpression`, `intervalValue`, `intervalUnit`, `runAt`, `timezone`, `lastSlotAt`, `nextRunAt`, `publicStatus`, `payloadVersion`, `lastExecutedAt`, `timeoutSeconds`, `misfirePolicy`) |
| PUT | `/jobs/{id}` | `UpdateJobRequest` (full replacement; null retry fields keep values; payload change bumps `payloadVersion`). Schedule type is immutable per job. CRON requires `scheduleExpression` and rejects interval/runAt fields; INTERVAL requires both `intervalValue` and `intervalUnit` and rejects cron/runAt; ONCE keeps its persisted `runAt` and rejects cron/interval fields. Changing a CRON expression/timezone or an INTERVAL value/unit resets the cursor, recalculates `nextRunAt`, and bumps `scheduleGeneration`. Optional `version` enables optimistic locking: stale → 409. | 200 |
| DELETE | `/jobs/{id}` | — | 200; 409 with "pause it instead" when execution/run history exists (FK has no cascade) |
| PATCH | `/jobs/{id}/pause` | — | 200 (`PAUSED`; scheduler and workers skip non-ACTIVE) |
| PATCH | `/jobs/{id}/resume` | — | 200 (`ACTIVE`, refused with 409 for terminal `COMPLETED`/`FAILED` jobs). Recurring jobs rebase their cursor to now and bump `scheduleGeneration`, so pre-pause missed slots are not replayed. |
| POST | `/jobs/{id}/cancel` | — | 200 `CancelJobResponse{jobId, cancelledQueued, cancelRequestedRunning}`. Pauses the job, durably cancels all `QUEUED` runs, and sets `cancelRequested` on `RUNNING` runs. 409 when the job is already terminal (`COMPLETED`/`FAILED`). |
| POST | `/jobs/schedule/preview` | `SchedulePreviewRequest{scheduleType?, scheduleExpression?, intervalValue?, intervalUnit?, runAt?, delay?, timezone?, count?}` | 200 `SchedulePreviewResponse{valid, message, scheduleType, timezone, nextRuns[]}`. Pure computation (no persistence) using the same evaluator as the scheduler; invalid schedules return `valid=false` with an explanatory `message` (still 200). |
| POST | `/jobs/schedule/validate` | `SchedulePreviewRequest` | 200 `SchedulePreviewResponse`; same validation/preview contract, intended for form validation. Never persists. |
| GET | `/jobs/{id}/schedule` | — | 200 `JobScheduleResponse{jobId, scheduleType, scheduleExpression, intervalValue, intervalUnit, timezone, runAt, status, lastSlotAt, nextRunAt, scheduleGeneration, misfirePolicy, effectiveMisfirePolicy, createdAt}`. `effectiveMisfirePolicy` resolves the job override against the global default. |

**One-time jobs (V13):** `scheduleType=ONCE` requires exactly one of `runAt`
(absolute UTC instant) or `delay` (seconds); supplying both is 400, as is a
`runAt` more than ~1 s in the past. A ONCE job rejects a cron expression and
interval fields; CRON/INTERVAL reject `runAt`/`delay`. The single durable run
(`occurrenceKey=once`) is created in the same transaction as the job with
`nextAttemptAt=runAt`, so it survives restarts. On terminal completion the job
becomes `COMPLETED` (success) or `FAILED` (exhausted). ONCE schedule fields are
immutable after creation; create a new job to reschedule.

**Recurring interval jobs (V14):** `scheduleType=INTERVAL` requires integer
`intervalValue > 0` and `intervalUnit` ∈ `SECONDS|MINUTES|HOURS|DAYS`; the total
must not exceed 10 years (`10 * 365 * 86400` seconds). Fixed-rate recurrence is
elapsed-time based (UTC), anchored on the previous scheduled slot (`lastSlotAt`),
not on execution completion. Occurrence keys use
`interval:<timezone>:<UTC yyyyMMdd'T'HHmmss>`. At creation `lastSlotAt` is set
to now and `nextRunAt` to the next slot; edit/resume rebases the cursor from now.
`GET /jobs` supports `scheduleType=INTERVAL`; `/jobs?scheduleType` continues to
accept `CRON` and `ONCE`.

Cron schedule edits only affect future slots; already-queued runs keep their
occurrence keys and dispatcher rejects mismatched `scheduleGeneration`.
In-flight runs validate `payloadVersion` and reject on mismatch unless the
run carries an explicit per-run payload override. `timeoutSeconds` is enforced
per executor (API honors the job value; script/DB enforce it) and bounds each
execution; the worker renews its lease while running, and scheduler→worker
dispatch waits `timeoutSeconds + 30 s` (floor 60 s), so long executions are not
mistaken for transport failures. `retryDelaySeconds` is the durable-retry base
(capped exponential backoff: `min(retry.max-delay-seconds, base * retry.multiplier^n)`
with configurable `retry.jitter-percent`, default 100% full jitter; global 1 h
cap). Pausing a job stops new slots
and defers its queued durable runs (they wait for resume instead of burning
attempts); invalid timezones are rejected with 400 at create/update time.
Per-job `misfirePolicy` overrides the global `scheduler.misfire-policy` default:
`SKIP` drops missed slots, `LATEST_ONLY` collapses to latest (default; accepted
alias `RUN_ONCE`), and `CATCH_UP` runs each missed slot bounded by
`scheduler.max-catchup-slots` and `scheduler.max-missed-age-seconds` (default
86400). Invalid policy values return 400; terminal-job resume returns 409.

## Runs — `/runs` (durable model)

| Method | Route | Notes |
|---|---|---|
| POST | `/runs/jobs/{jobId}/execute` | Manual trigger. Optional JSON `TriggerJobRequest{payloadOverride?}` (may be empty/absent). Optional `Idempotency-Key` header → 201 new, 200 replay of the original run. 400 (`JOB_NOT_ACTIVE`) if job not ACTIVE. |
| POST | `/runs/{id}/retry` | Same identity, new attempt. Optional JSON `RetryRunRequest{overrideExhausted?, reason?}`. Eligible only for `FAILED`/`EXHAUSTED`/`CANCELLED`: `FAILED`/`CANCELLED` requeue while attempts remain; when no budget remains (or status is `EXHAUSTED`), `overrideExhausted=true` is required and allowed only for **ADMIN**. ADMIN override extends `maxAttempts` by one (never deletes/reuses attempts), requeues, clears dead-letter metadata, and audits the sanitized optional `reason` (max 300 chars). Ineligible state or exhausted without override → 409; non-ADMIN override → 403. |
| POST | `/runs/{id}/rerun` | New `manual:` identity copying the source run's payload override; source untouched. Terminal sources only (`SUCCEEDED`/`FAILED`/`EXHAUSTED`/`CANCELLED`), else 409. Accepts `Idempotency-Key` (201 new, 200 replay). |
| POST | `/runs/{id}/cancel` | `QUEUED` → `CANCELLED` durably. `RUNNING` → `cancelRequested=true`, response `sideEffectMayContinue=true`. Terminal → 409. |
| GET | `/runs/{id}` | `JobRunResponse` with `publicStatus` (`PENDING`/`RUNNING`/`RETRYING`/`COMPLETED`/`FAILED`/`CANCELLED`), sanitized `failureReason` (latest attempt error), `failureCategory`, `deadLettered`, `deadLetteredAt`, `deadLetterReason`, queue/lease fields, and `durationMs` (first start → last end, null without attempts). |
| GET | `/runs/{id}/attempts` | Append-only attempt list with output (64KB-truncated), sanitized errors, and diagnostics: `failureCategory`, `retryDecision` (`RETRY`/`NO_RETRY`/`EXHAUSTED`/`CANCELLED`), `retryDelaySeconds`, `nextRetryAt`, `leaseExpired`, `errorCode`. Never exposes `leaseToken`. |
| GET | `/runs/attempts?status&jobId&workerId&from&to&failureCategory&leaseExpired&page&size` | Global attempt history, server-paginated (same `page`/`size` rules and UTC `from`/`to` semantics as `/runs`). Lean rows without `leaseToken`/output bodies; includes `failureCategory`, `retryDecision`, `leaseExpired`, `errorCode`, `durationMs`; time range filters completion time, in-flight attempts always match. Bad enum/page/size → 400. |
| GET | `/runs/dead-letters?failureCategory&jobId&page&size` | Terminal dead-letter runs (`dead_lettered_at IS NOT NULL`) ordered by `deadLetteredAt desc` + `id desc`; same `page`/`size` rules. Returns `PaginatedResponse<JobRunResponse>`. |
| GET | `/runs/failures/summary` | Bounded failure overview from durable diagnostics: `totalAttemptFailures`, `retriesScheduled`, `noRetryFailures`, `exhaustedFailures`, `leaseExpiredAttempts`, `deadLetteredRuns`, `failedRuns`, `exhaustedRuns`, `retryingRuns`, `failuresByCategory[]`, `deadLettersByCategory[]`, `generatedAt`. No payloads/error bodies or secrets. |
| GET | `/monitoring/summary` | Authenticated sanitized aggregates for the dashboard (job/run counts by status, queue depth, oldest due age, worker counts including `workersDraining`, heartbeat age, uptime, dispatch mode). Raw Actuator/Prometheus stays admin-only and is never called by browsers. |
| GET | `/runs?status&publicStatus&jobId&workerId&from&to&failureCategory&deadLettered&search&sort&direction&page&size` | `publicStatus` filters normalized vocabulary (`PENDING`=never-attempted QUEUED, `RETRYING`=QUEUED after an attempt, `COMPLETED`=SUCCEEDED, `FAILED`=FAILED+EXHAUSTED). `failureCategory` filters the final dead-letter category; `deadLettered=true|false` filters presence of dead-letter metadata. `search` is a case-insensitive substring (max 200 chars, wildcard-escaped) over `occurrenceKey` and job name. `sort` is allow-listed (`createdAt`, `updatedAt`, `nextAttemptAt`, `deadLetteredAt`, `exhaustedAt`, `attemptCount`, `status`, `id`) and `direction` is `asc|desc`; unsupported values return 400. Nullable sort fields sort nulls last; default `createdAt desc` + `id desc` tiebreak. `from`/`to` ISO datetimes with offsets on `createdAt`, normalized to UTC. `page>=0`, `size` 1–100 (default 20). Returns `PaginatedResponse<JobRunResponse>`. |

Failure diagnostics: failed attempts are classified into `FailureCategory`
(`TRANSIENT`, `PERMANENT`, `TIMEOUT`, `WORKER_UNAVAILABLE`, `LEASE_EXPIRED`,
`EXECUTION_ERROR`, `CONFIGURATION_ERROR`, `VALIDATION_ERROR`, `CANCELLED`,
`UNKNOWN`). Retryable categories (config `retry.retryable-categories`) requeue
with persisted backoff (`retryDecision=RETRY`) until budget exhaustion
(`EXHAUSTED` run + dead letter); non-retryable failures become terminal `FAILED`
dead letters (`NO_RETRY`). A dead-lettered run is terminal (`FAILED` or
`EXHAUSTED`). Error/reason text in responses is sanitized (stack frames/ANSI
stripped; tokens/passwords/secrets/URL userinfo redacted) and bounded by
`retry.max-error-length` (default 512).

Retry vs rerun: retry continues the same logical run (same `occurrenceKey`,
`attemptCount` grows and attempt rows are append-only); rerun mints a fresh
`manual:<uuid>` run. Retry is row-locked and state-guarded; rerun supports
`Idempotency-Key` replay. An exhausted-budget override extends `maxAttempts`
rather than mutating attempt history.

Cancellation honesty: the API never claims an external side effect was stopped.
`QUEUED` cancel prevents dispatch (durable stop). `RUNNING` cancel revokes
future lease renewals; worker pre-checks and the reconciler converge the run to
`CANCELLED`, but an already-started HTTP/SQL/script effect may complete — the
attempt row records what actually happened.

## Audit — `/audit`

| Method | Route | Notes |
|---|---|---|
| GET | `/audit?actor&action&resourceType&resourceId&from&to&page&size` | Durable admin audit trail (V8 `audit_events`), newest first, server-paginated (same `page`/`size` and UTC `from`/`to` rules as `/runs`). Filters are exact matches. |

Rows are written in the same transaction as the mutation they describe: a
rolled-back mutation leaves no audit row, and an unrecordable action fails.
Recorded actions: `job.create/update/delete/pause/resume`,
`run.trigger/retry/cancel`, `worker.register/deregister/drain/enable/disable`, and the auth events
`user.signup/login/password_change/role_change/enable/disable` plus
`user.seed`/`user.admin_reset` (actor `system`, boot-time bootstrap). Fields: `actor`
(security principal, or `system` for infrastructure-initiated registrations),
`resourceType` + `resourceId` (job/run/worker), redacted+truncated `detail`,
and `requestId` correlating with the `X-Request-Id` response header (every
response carries one; a safe incoming `X-Request-Id` is propagated, and the
same ID appears in server logs via the log pattern).

## Workers — `/workers`

| Method | Route | Notes |
|---|---|---|
| POST | `/workers` | Register (upsert by `workerName`): deliberate activation sets `enabled=true`, `draining=false`, `liveness=ONLINE`, fresh heartbeat, derived `status=ACTIVE`. 201 on first registration, 200 replay when the worker already exists. `port` must be 1–65535; `workerName`/`host`/`capabilities`/`softwareVersion` size limits apply. Body may include `capabilities` (CSV: `API`, `SCRIPT`, `DATABASE`; validated case-insensitively and normalized uppercase; blank = all), `softwareVersion`, `maxConcurrency`. Metadata is preserved when omitted. |
| GET | `/workers?status&search&page&size` | Server-paginated, stable `id` order, with optional derived `status` (`ACTIVE`/`INACTIVE`/`DRAINING`/`OFFLINE`) and name `search` (`page`/`size` rules as `/jobs`). Each `WorkerResponse` includes `enabled`, `draining`, `liveness`, and `heartbeatAgeSeconds` alongside the legacy derived `status`. | 200 `PaginatedResponse<WorkerResponse>` |
| GET | `/workers/active` | Selectable workers: enabled, not draining, derived `ACTIVE`, and `liveness=ONLINE`. Selection still re-checks freshness, capabilities, and capacity under lock. |
| GET | `/workers/{id}` | Single worker with lifecycle fields, `heartbeatAgeSeconds`, `lastHeartbeat`, `capabilities`, `softwareVersion`, `maxConcurrency`. |
| POST | `/workers/{id}/heartbeat` | External-worker heartbeat (in-process workers call the service directly). Refreshes heartbeat and `liveness=ONLINE`; no-op for disabled or liveness-`OFFLINE` workers; preserves `draining`. |
| POST | `/workers/{id}/drain` | Admin: mark `draining=true` → derived `DRAINING` — stops receiving new leases, finishes in-flight work. Cleared by enable or re-registration. |
| POST | `/workers/{id}/enable` | Admin: set `enabled=true`, clear draining, and convert `OFFLINE` liveness to `UNKNOWN`. A previously disabled/long-offline worker remains `INACTIVE` until a fresh heartbeat proves liveness. |
| POST | `/workers/{id}/disable` | Admin: sticky `OFFLINE` (`enabled=false`, `draining=false`, `liveness=OFFLINE`). Stops new leases; in-flight leases expire via reconciler. Requires enable or re-registration to resume. |
| DELETE | `/workers/{id}` | Admin: deregister (sticky `OFFLINE`). In-flight leases expire via reconciler. |

## Legacy executions — `/executions` (read-only, unchanged)

`GET /executions/{id}` returns one `job_execution` row.
`GET /executions/job/{jobId}?page&size` returns per-job history, server-paginated
newest-first (`page`/`size` rules as `/jobs`). No new rows are written in
`durable` mode; the endpoints stay for history compatibility. Legacy manual-run
triggers are consumed after their first legacy dispatch (`next_attempt_at` is
cleared) so the retry poller never re-fires the same logical run every tick;
the outcome lives in `job_execution`.

## Worker ingress — `/worker/executions`

`POST /worker/executions` with `X-Worker-Token`. Body carries either legacy
`{jobId, executionId}` or durable run context `{jobId, runId, attemptNumber,
leaseToken, fencing, payloadVersion, runPayload?, idempotencyKey, traceId}`.
The worker rejects stale/superseded leases, duplicate deliveries, cancelled
runs, and payload-version mismatches with `success=false` (scheduler treats as
failure → retry path), and propagates `Idempotency-Key` to downstream HTTP APIs
that honor it. Always returns 200 at HTTP level; check `success`.

## OpenAPI status

No springdoc dependency yet: the latest published
`springdoc-openapi-starter-webmvc-ui` (2.8.6) targets Spring Boot 3 and is not
verified against this project's Spring Boot 4 baseline. Adding it risks startup
failure, so this file is the contract source until a Boot-4-compatible release
is validated in CI.
