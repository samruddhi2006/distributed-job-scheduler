# API Contracts

Base URL scheduler: `http://localhost:8080`. All scheduler APIs require
authentication — `Authorization: Bearer <token>` from `POST /auth/login`, or
HTTP Basic (DB-backed) for scripts. Two roles: `ADMIN` (everything) and
`OPERATOR` (reads + `POST /runs/**`; job/worker mutations, `/users`, `/audit`
are ADMIN-only — full matrix in `docs/security.md`). Worker ingress
`POST /worker/executions` requires `X-Worker-Token`. Every response is wrapped in
`ApiResponse{success, message, data, timestamp}` except `POST /worker/executions`,
which returns a raw `WorkerJobExecutionResponse`. Error shape is
`ErrorResponse{success:false, message, errors[], path, timestamp}`.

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
| POST | `/jobs` | `CreateJobRequest{name, description?, type, scheduleExpression(cron), status, maxRetries?(≥0), retryDelaySeconds?(≥0), payload?(≤256KB), timezone?, allowOverlap?, timeoutSeconds?(≥1)}` | 201 `JobResponse` |
| GET | `/jobs?status&type&search&page&size` | Server-paginated, stable `id` order. Optional `status` (`ACTIVE`/`PAUSED`), `type`, and case-insensitive name `search`. `page>=0`, `size` 1–100 (default 20). | 200 `PaginatedResponse<JobResponse>` |
| GET | `/jobs/{id}` | — | 200 `JobResponse` (includes `payloadVersion`, `lastExecutedAt`, `timeoutSeconds`) |
| PUT | `/jobs/{id}` | `UpdateJobRequest` (full replacement; null retry fields keep values; payload change bumps `payloadVersion`). Optional `version` enables optimistic locking: a stale version is rejected with 409 instead of overwriting another operator's edit; concurrent writes without it are still fenced by the row version and surface as 409, never silent loss. | 200 |
| DELETE | `/jobs/{id}` | — | 200; 409 with "pause it instead" when execution/run history exists (FK has no cascade) |
| PATCH | `/jobs/{id}/pause` | — | 200 (`PAUSED`; scheduler and workers skip non-ACTIVE) |
| PATCH | `/jobs/{id}/resume` | — | 200 (`ACTIVE`) |

Cron edits only affect future slots; already-queued runs keep their occurrence
keys. In-flight runs validate `payloadVersion` and reject on mismatch unless the
run carries an explicit per-run payload override. `timeoutSeconds` is enforced
per executor (API honors the job value; script/DB enforce it) and bounds each
execution; the worker renews its lease while running, and scheduler→worker
dispatch waits `timeoutSeconds + 30 s` (floor 60 s), so long executions are not
mistaken for transport failures. `retryDelaySeconds` is the durable-retry base
(full-jitter exponential backoff, global 1 h cap). Pausing a job stops new slots
and defers its queued durable runs (they wait for resume instead of burning
attempts); invalid timezones are rejected with 400 at create/update time.

## Runs — `/runs` (durable model)

| Method | Route | Notes |
|---|---|---|
| POST | `/runs/jobs/{jobId}/execute` | Manual trigger. Optional JSON `TriggerJobRequest{payloadOverride?}` (may be empty/absent). Optional `Idempotency-Key` header → 201 new, 200 replay of the original run. 400 (`JOB_NOT_ACTIVE`) if job not ACTIVE. |
| POST | `/runs/{id}/retry` | Same identity, new attempt. Only `FAILED`/`CANCELLED` with attempts remaining; else 409. |
| POST | `/runs/{id}/rerun` | New `manual:` identity copying the source run's payload override; source untouched. Accepts `Idempotency-Key`. |
| POST | `/runs/{id}/cancel` | `QUEUED` → `CANCELLED` durably. `RUNNING` → `cancelRequested=true`, response `sideEffectMayContinue=true`. Terminal → 409. |
| GET | `/runs/{id}` | `JobRunResponse` with `failureReason` (latest attempt error) and `durationMs` (first start → last end, null without attempts). |
| GET | `/runs/{id}/attempts` | Append-only attempt list with output (64KB-truncated) and errors. |
| GET | `/runs/attempts?status&jobId&workerId&from&to&page&size` | Global attempt history, server-paginated (same `page`/`size` rules and UTC `from`/`to` semantics as `/runs`). Lean rows without `leaseToken`/output bodies; time range filters completion time, in-flight attempts always match. |
| GET | `/monitoring/summary` | Authenticated sanitized aggregates for the dashboard (job/run counts by status, queue depth, oldest due age, worker counts, heartbeat age, uptime, dispatch mode). Raw Actuator/Prometheus stays admin-only and is never called by browsers. |
| GET | `/runs?status&jobId&workerId&from&to&page&size` | `from`/`to` ISO datetimes with offsets on `createdAt`, normalized to UTC (an explicit `+05:30` offset is honored, not treated as wall time). `page>=0`, `size` 1–100 (default 20), sort fixed `createdAt,desc` + `id,desc` tiebreak for stable pages. Returns `PaginatedResponse`. |

Retry vs rerun: retry continues the same logical run (same `occurrenceKey`,
`attemptCount` grows); rerun mints a fresh `manual:<uuid>` run. Both are safe
to repeat under `Idempotency-Key` (retry is state-guarded; rerun dedupes).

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
`run.trigger/retry/cancel`, `worker.register/deregister`, and the auth events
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
| POST | `/workers` | Register (upsert by `workerName` → ACTIVE + fresh heartbeat). 201 on first registration, 200 replay when the worker already exists. `port` must be 1–65535. |
| GET | `/workers?status&search&page&size` | Server-paginated, stable `id` order, with optional `status` and name `search` (`page`/`size` rules as `/jobs`). | 200 `PaginatedResponse<WorkerResponse>` |
| GET | `/workers/active` | ACTIVE workers (selection additionally filters stale heartbeats). |
| GET | `/workers/{id}` | Single worker with `lastHeartbeat`. |
| POST | `/workers/{id}/heartbeat` | External-worker heartbeat (in-process workers call the service directly). |
| DELETE | `/workers/{id}` | Deregister → `OFFLINE`. In-flight leases expire via reconciler. |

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
