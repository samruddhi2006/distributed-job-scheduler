# API and Communication

## Public API Contract

The Distributed Job Scheduler provides a comprehensive REST API for job management, worker control, and monitoring. All responses (except `POST /worker/executions`) are wrapped in an `ApiResponse` envelope.

### Base URL
`http://localhost:8080` (scheduler profile) or `http://localhost:3000` (frontend proxy)

### Authentication

| Method | Scheme | Description |
|---|---|---|
| **Bearer Token** | `Authorization: Bearer <token>` | Opaque session token from `/auth/login`; hash-at-rest, TTL 12h, revocable |
| **HTTP Basic** | `Authorization: Basic <base64>` | DB-backed (app_users) for scripts/back-compat |
| **Worker Token** | `X-Worker-Token` header | Registration token for worker ingress (`POST /worker/executions`) |

### API Response Format

```json
{
  "success": true,
  "message": "Job fetched successfully",
  "data": { ... },
  "timestamp": "2026-12-20T12:16:27.123Z"
}
```

Error responses include `success: false` with `errors` array, `path`, and `timestamp`.

## API Endpoints

### Authentication

| Endpoint | Method | Description |
|---|---|---|
| `/auth/signup` | POST | Self-service signup (OPERATOR; first account on empty DB becomes ADMIN) |
| `/auth/login` | POST | Exchange credentials for opaque session token |
| `/auth/logout` | POST | Revoke presented token (idempotent) |
| `/auth/me` | GET | Current principal (works for Basic and Bearer) |
| `/auth/change-password` | POST | Change own password; revokes every other session |

### Jobs

| Endpoint | Method | Description |
|---|---|---|
| `/jobs` | GET | List jobs (server-paginated, stable id order, optional filters) |
| `/jobs` | POST | Create job |
| `/jobs/{id}` | GET | Get job by ID |
| `/jobs/{id}` | PUT | Full replacement update |
| `/jobs/{id}` | DELETE | Delete job (pauses if terminal history exists) |
| `/jobs/{id}/pause` | PACE | Pause the job |
| `/jobs/{id}/resume` | PATCH | Resume the job |
| `/jobs/{id}/cancel` | POST | Pause job, durably cancel QUEUED runs, signal RUNNING runs |
| `/jobs/{id}/schedule` | GET | Persisted scheduling state for a job |
| `/jobs/schedule/preview` | POST | Validate schedule and preview next fire times (ADMIN; no persistence) |
| `/jobs/schedule/validate` | POST | Validate a schedule (ADMIN; same contract as preview) |

### Runs

| Endpoint | Method | Description |
|---|---|---|
| `/runs` | GET | Search runs (allow-listed sort; default createdAt desc + id desc) |
| `/runs/dead-letters` | GET | Terminal dead-letter runs ordered by deadLetteredAt desc + id desc |
| `/runs/failures/summary` | GET | Bounded failure/dead-letter overview |
| `/runs/jobs/{jobId}/execute` | POST | Manual trigger; Idempotency-Key replay returns original (200) |
| `/runs/{id}/retry` | POST | Same identity, new attempt; exhausted-budget override is ADMIN-only |
| `/runs/{id}/rerun` | POST | New manual run copying source payload override; terminal sources only |
| `/runs/{id}/cancel` | POST | QUEUED stops durably; RUNNING sets cancelRequested (side effects may continue) |
| `/runs/{id}` | GET | Get run by ID |
| `/runs/attempts` | GET | Global attempt history (server-paginated; lean rows) |
| `/runs/{id}/attempts` | GET | Append-only attempt history for one run (unpaged; bounded by maxAttempts) |

### Workers

| Endpoint | Method | Description |
|---|---|---|
| `/workers` | GET | List workers (server-paginated, stable id order, optional filters) |
| `/workers/active` | GET | Get active workers |
| `/workers/{id}` | GET | Get worker by ID |
| `/workers/{id}` | DELETE | Deregister â†’ OFFLINE (sticky; heartbeats never revive) |
| `/workers/{id}/heartbeat` | POST | Heartbeat recorded |
| `/workers/{id}/drain` | POST | Admin marks worker draining â€” stops receiving new leases |
| `/workers/{id}/enable` | POST | Admin enables worker |
| `/workers/{id}/disable` | POST | Admin disables worker |

### Monitoring and Audit

| Endpoint | Method | Description |
|---|---|---|
| `/monitoring/summary` | GET | Sanitized aggregates for the dashboard (any authenticated role) |
| `/audit` | GET | Durable admin audit trail (newest first, server-paginated; exact-match filters) |

## Worker Ingress

| Endpoint | Method | Security | Description |
|---|---|---|---|
| `/worker/executions` | POST | `workerToken` only | Scheduler â†’ worker only; never called by browsers. Raw `WorkerJobExecutionResponse`; check `success` field |

## Idempotency

- `POST /runs/jobs/{jobId}/execute` accepts `Idempotency-Key` header
- Key replay returns original run (HTTP 200) if already created
- Prevents duplicate manual triggers
- Key stored and checked within same transaction
- `UNIQUE (idempotency_key) WHERE idempotency_key IS NOT NULL` in database

## API Aliases

The `/api` prefix alias is available for every endpoint via the nginx/Vite proxy:

- `/api/jobs` â†” `/jobs`
- `/api/runs` â†” `/runs`
- `/api/workers` â†” `/workers`
- And all sub-endpoints

This avoids CORS issues and allows the frontend (running on `:5173`) to communicate with the backend (`:8080`) without CORS preflight overhead.

## Security

- **Role-based access**: ADMIN and OPERATOR roles
- **ADMIN-only endpoints**: `/auth/change-password` (own password), `/users` management, exhausted-budget retry override (`overrideExhausted=true`), `/runs/{id}/retry` on exhausted runs
- **OPERATOR-limited**: Reads and `POST /runs/**` allow OPERATOR; mutations ADMIN-only
- **Auth throttling**: 429 after sustained failures (`AuthThrottleFilter`)
- **Constant-time worker token comparison**: Prevents timing attacks (`WorkerTokenFilter`)
- **SSRF protection**: Resolution-based egress, metadata blocks, allowlist (`OutboundHttpPolicy`)
- **Script executor disabled by default**: Not a sandbox; documented

## API Versioning

Current version: `1.0.0` (defined in `openapi.yaml`). All responses wrapped in `ApiResponse` envelope except `POST /worker/executions` (raw `WorkerJobExecutionResponse`, HTTP 200). No breaking changes planned until V2.0.

## OpenAPI Specification

The machine-readable API contract lives in `documentation/api.md (current contract source; no OpenAPI artifact)`. It defines:

- All endpoints, methods, parameters, and request/response schemas
- Security schemes (bearerAuth, basicAuth, workerToken)
- Component schemas (ApiResponse, ErrorResponse, JobResponse, JobRunResponse, etc.)
- Error response format (ErrorResponse with success, message, path, timestamp)

Generated from controller contract tests and kept in sync with code annotations.
