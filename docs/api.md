# API Contracts

Base URL scheduler: `http://localhost:8080`. All scheduler APIs require HTTP
Basic `ADMIN` (see `docs/security.md`). Worker ingress `POST /worker/executions`
requires `X-Worker-Token`. Every response is wrapped in
`ApiResponse{success, message, data, timestamp}` except `POST /worker/executions`,
which returns a raw `WorkerJobExecutionResponse`. Error shape is
`ErrorResponse{success:false, message, errors[], path, timestamp}`.

Conventions: `201` on create/trigger (new resource), `200` on idempotent replay
or state change, `400` validation, `401/403` auth, `404` unknown id,
`409` illegal state transition (retry/cancel ineligible, no workers is 503 only
if explicitly mapped — currently `IllegalStateException` → 409), `502` worker
communication failure.

## Jobs — `/jobs`

| Method | Route | Body | Success |
|---|---|---|---|
| POST | `/jobs` | `CreateJobRequest{name, description?, type, scheduleExpression(cron), status, maxRetries?, retryDelaySeconds?, payload?(≤256KB), timezone?, allowOverlap?, timeoutSeconds?}` | 201 `JobResponse` |
| GET | `/jobs` | — | 200 list (unpaged; UI should page client-side until server paging lands) |
| GET | `/jobs/{id}` | — | 200 `JobResponse` (includes `payloadVersion`, `lastExecutedAt`, `timeoutSeconds`) |
| PUT | `/jobs/{id}` | `UpdateJobRequest` (full replacement; null retry fields keep values; payload change bumps `payloadVersion`) | 200 |
| DELETE | `/jobs/{id}` | — | 200 |
| PATCH | `/jobs/{id}/pause` | — | 200 (`PAUSED`; scheduler and workers skip non-ACTIVE) |
| PATCH | `/jobs/{id}/resume` | — | 200 (`ACTIVE`) |

Cron edits only affect future slots; already-queued runs keep their occurrence
keys. In-flight runs validate `payloadVersion` and reject on mismatch unless the
run carries an explicit per-run payload override.

## Runs — `/runs` (durable model)

| Method | Route | Notes |
|---|---|---|
| POST | `/runs/jobs/{jobId}/execute` | Manual trigger. Optional JSON `TriggerJobRequest{payloadOverride?}` (may be empty/absent). Optional `Idempotency-Key` header → 201 new, 200 replay of the original run. 422 (400 code) if job not ACTIVE. |
| POST | `/runs/{id}/retry` | Same identity, new attempt. Only `FAILED`/`CANCELLED` with attempts remaining; else 409. |
| POST | `/runs/{id}/rerun` | New `manual:` identity copying the source run's payload override; source untouched. Accepts `Idempotency-Key`. |
| POST | `/runs/{id}/cancel` | `QUEUED` → `CANCELLED` durably. `RUNNING` → `cancelRequested=true`, response `sideEffectMayContinue=true`. Terminal → 409. |
| GET | `/runs/{id}` | `JobRunResponse` with `failureReason` (latest attempt error) and `durationMs` (first start → last end, null without attempts). |
| GET | `/runs/{id}/attempts` | Append-only attempt list with output (64KB-truncated) and errors. |
| GET | `/runs?status&jobId&workerId&from&to&page&size&sort` | `from`/`to` ISO datetimes on `createdAt`. `page>=0`, `size` 1–100 (default 20), sort `createdAt,desc`. Returns `PaginatedResponse`. |

Retry vs rerun: retry continues the same logical run (same `occurrenceKey`,
`attemptCount` grows); rerun mints a fresh `manual:<uuid>` run. Both are safe
to repeat under `Idempotency-Key` (retry is state-guarded; rerun dedupes).

Cancellation honesty: the API never claims an external side effect was stopped.
`QUEUED` cancel prevents dispatch (durable stop). `RUNNING` cancel revokes
future lease renewals; worker pre-checks and the reconciler converge the run to
`CANCELLED`, but an already-started HTTP/SQL/script effect may complete — the
attempt row records what actually happened.

## Workers — `/workers`

| Method | Route | Notes |
|---|---|---|
| POST | `/workers` | Register (upsert by `workerName` → ACTIVE + fresh heartbeat). 201. |
| GET | `/workers` | All workers. |
| GET | `/workers/active` | ACTIVE workers (selection additionally filters stale heartbeats). |
| GET | `/workers/{id}` | Single worker with `lastHeartbeat`. |
| POST | `/workers/{id}/heartbeat` | External-worker heartbeat (in-process workers call the service directly). |
| DELETE | `/workers/{id}` | Deregister → `OFFLINE`. In-flight leases expire via reconciler. |

## Legacy executions — `/executions` (read-only, unchanged)

`GET /executions/{id}`, `GET /executions/job/{jobId}` return `job_execution`
history. No new rows are written in `durable` mode; the endpoints stay for
history compatibility. Unpaged — avoid polling them for large jobs; use `/runs`.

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
