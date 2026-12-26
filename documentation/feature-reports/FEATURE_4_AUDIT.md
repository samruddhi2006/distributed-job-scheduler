# Feature 4 Audit - Distributed Worker Management

Date: 2026-12-19
Scope: worker identity/registration, heartbeats, liveness/health, capabilities,
capacity/concurrency, selection, durable claim safety, graceful shutdown,
worker APIs/UI, tests and docs.

The audit reviewed the worker entity/repository/service/controller/health
monitor/client/heartbeat, durable dispatcher and claim service, monitoring and
metrics, migrations V1-V14, configuration/Compose, frontend worker pages/API
types, and all worker-related tests.

## Requirement Classification

| Area | Status | Evidence / Gap |
|---|---|---|
| Stable identity | COMPLETE | `workers.id` plus unique `worker_name`; registration upserts by `workerName`. |
| Idempotent registration | PARTIAL | Sequential upsert returns 201 first / 200 replay. Metadata omitted on re-registration is preserved. Concurrent duplicate inserts rely on the unique constraint and can surface as a DB error. |
| Registration validation | PARTIAL | Host/port/name validated by Bean Validation. Capabilities accept arbitrary strings; only executor names are meaningful. |
| Heartbeat configuration | PARTIAL | `worker.heartbeat.interval-ms` and `timeout-seconds` exist. No `offline-timeout` transition exists. |
| Liveness vs admin status | BROKEN | One `WorkerStatus` mixes acceptance (`DRAINING`), admin disable (`OFFLINE`) and liveness (`INACTIVE`). Stale workers only become `INACTIVE`; there is no offline liveness stage and no separated admin enable/disable. |
| Health monitor | PARTIAL | `WorkerHealthMonitor` is ShedLocked and only transitions `ACTIVE -> INACTIVE` when heartbeat exceeds timeout. It does not mark longer-dead workers offline, does not persist freshness on `DRAINING`, and has no tests. |
| Capabilities | PARTIAL | Comma-separated list, NULL/blank means all types (documented compatibility policy), matching is case-insensitive. No validation, normalization, or tests for unsupported values. |
| Capacity/concurrency | BROKEN | `maxConcurrency` is checked by counting RUNNING runs during selection, but selection falls back to saturated workers. The claim does not re-check capacity, so concurrent claims can exceed it. |
| Worker selection | BROKEN | `WorkerSelectionService` falls back to stale and saturated workers to avoid stalls, directly violating health/capacity safety. |
| Atomic assignment | PARTIAL | Claim locks job then run with fencing/token, but does not lock/re-validate the worker row or enforce capacity at claim time. |
| Graceful shutdown/drain | PARTIAL | `WorkerHeartbeat` drains in `@PreDestroy`, server shutdown is graceful, reconciler recovers leases. No explicit admin enable/resume endpoint; resume requires re-registration. |
| Worker APIs | PARTIAL | Register/list/get/active/heartbeat/drain/deregister exist. No enable/disable; response omits separated liveness/admin state and heartbeat age. Admin-only mutation security already present. |
| Monitoring | PARTIAL | Summary reports ACTIVE/INACTIVE/OFFLINE counts and max heartbeat age; no DRAINING count and status conflates liveness/admin. |
| Frontend management | PARTIAL | `Workers.tsx` and `WorkerDetail.tsx` list/search/filter, show status/heartbeat, drain/deregister (admin). No separated liveness/admin controls or enable/disable actions. |
| Tests | PARTIAL | Unit tests cover basic worker service heartbeat, selection, controller registration, execution lease renewal. Missing health monitor tests, offline transition tests, capacity/claim enforcement tests, invalid capability tests, enable/disable tests, no-fallback selection tests. ITs cover auth matrix and some claim races; Docker unavailable to execute them here. |
| Docs | PARTIAL | `docs/worker-protocol.md`, `api.md`, `openapi.yaml` describe old soft-fallback selection and status lifecycle. Need update for V15 and new APIs. |

## Baseline Verification

- Feature 3 verification was recorded before this audit: backend targeted 87
  tests passed; frontend 55 tests/build passed; Docker/Testcontainers/Playwright
  unavailable, so integration/E2E remain UNVERIFIED.
- No Docker daemon in this environment; any PostgreSQL migration or
  Testcontainers result for Feature 4 must be marked UNVERIFIED.

## Target Design (Additive, V15)

1. Add `enabled` (admin intent), `draining` (acceptance intent), and `liveness`
   (`ONLINE`, `STALE`, `OFFLINE`, `UNKNOWN`) to `workers`. Keep the existing
   `status` column as a derived compatibility summary:
   - disabled -> `OFFLINE`
   - draining -> `DRAINING`
   - enabled, not draining, ONLINE liveness -> `ACTIVE`
   - enabled, not draining, any other liveness -> `INACTIVE`
2. Registration deliberately re-enables (existing sticky-deregister policy),
   sets `ONLINE`, refreshes metadata, and validates/normalizes capabilities.
3. Heartbeat updates liveness to `ONLINE` unless disabled/offline; disabled
   workers stay `OFFLINE` (sticky until admin enable or deliberate re-register).
4. Health monitor:
   - heartbeat older than `worker.heartbeat.timeout-seconds` -> `STALE`
   - older than `worker.heartbeat.offline-timeout-seconds` -> `OFFLINE`
   - never mutates disabled workers; `refreshStatus()` keeps `DRAINING`.
5. Selection removes all fallback. Only ACTIVE + fresh heartbeat + capability +
   free capacity workers are selectable; otherwise throw and leave run QUEUED.
6. Claim locks the worker row and re-validates acceptance, capability and
   capacity before claiming, serializing concurrent capacity checks in PostgreSQL.
7. Add admin `POST /workers/{id}/enable` and `/disable`; enable clears draining
   and waits for a fresh heartbeat if previously disabled; disable is sticky.
8. Frontend shows status, separated liveness, heartbeat health, capacity, and
   enable/disable/drain/deregister actions; list/detail update accordingly.
9. Add unit tests for all transitions, selection safety, claim capacity and
   capability enforcement, controller endpoints, and frontend API params.

## Verification Notes

- Backend unit tests, frontend tests/lint/build can be executed locally.
- Flyway V15, concurrency ITs and browser E2E require Docker; report them as
  UNVERIFIED rather than passing.
