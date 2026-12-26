# Feature 4 â€” Distributed Worker Management Implementation Report

Date: 2026-12-19

## Scope Delivered

Feature 4 only, preserving the existing durable run/attempt/claim model,
scheduler architecture, auth/authz, retries, recovery, and flow execution.

### Durable lifecycle model (V15)

- Added additive migration `V15__worker_management.sql` with:
  - `workers.enabled BOOLEAN NOT NULL DEFAULT TRUE`
  - `workers.draining BOOLEAN NOT NULL DEFAULT FALSE`
  - `workers.liveness VARCHAR` CHECK `ONLINE|STALE|OFFLINE|UNKNOWN`
  - backfill from legacy status without changing observable availability:
    - `ACTIVE` â†’ enabled, not draining, `ONLINE`
    - `INACTIVE` â†’ enabled, not draining, `UNKNOWN`
    - `DRAINING` â†’ enabled, draining, `UNKNOWN`
    - `OFFLINE` â†’ disabled, not draining, `OFFLINE`
  - selectable-worker index on `(enabled, draining, liveness, status)`
- Added `WorkerLiveness` enum.
- `Worker.status` remains exposed for compatibility and is derived by
  `Worker.refreshStatus()`:
  - disabled â†’ `OFFLINE`
  - draining â†’ `DRAINING`
  - enabled, not draining, `ONLINE` â†’ `ACTIVE`
  - otherwise â†’ `INACTIVE`

### Registration, heartbeat, health monitor

- `POST /workers` upsert remains by `workerName` and is a deliberate
  activation: sets `enabled=true`, `draining=false`, `liveness=ONLINE`, fresh
  heartbeat, derived `ACTIVE`.
- Request validation added for name/host/capabilities/softwareVersion size;
  port stays 1â€“65535.
- Capabilities are blank/null = all, otherwise trimmed, uppercased, validated
  against `API|SCRIPT|DATABASE`, deduplicated, normalized CSV.
- Omitted optional metadata is preserved; supplied metadata refreshes.
- Concurrent duplicate first registrations remain bounded by the existing
  unique `workerName` constraint (not changed into idempotent conflict
  handling in this feature).
- Heartbeat refreshes `lastHeartbeat`, sets `liveness=ONLINE`, derives status,
  preserves draining, and is a no-op for disabled or `liveness=OFFLINE`
  workers.
- `WorkerHealthMonitor` is ShedLock-guarded and transactional:
  - older than `worker.heartbeat.timeout-seconds` (default 90) â†’ `STALE`
  - older than `worker.heartbeat.offline-timeout-seconds` (default 300) â†’
    `OFFLINE` liveness
  - only worsens liveness, skips disabled workers, preserves draining status
  - validates offline timeout >= stale timeout
- `application.yaml` and `docker-compose.yml` expose heartbeat interval,
  stale timeout, offline timeout, and worker concurrency/capabilities env vars.

### Selection and atomic claim

- `WorkerSelectionService` now applies hard filters with **no fallback**:
  enabled, not draining, derived `ACTIVE`, `liveness=ONLINE`, fresh persisted
  heartbeat, capability compatibility, exclusion, and capacity
  (`running < maxConcurrency`, null = unlimited).
- Empty pool throws `IllegalStateException`; the dispatcher leaves the run
  `QUEUED` rather than dispatching to a stale, draining, disabled,
  incompatible, or saturated worker.
- `LeaseClaimService.claimDueRunForJob` locks the job row, locks the worker row
  with `findByIdForUpdate`, re-validates assignability and capacity, then
  locks the run and performs the existing fenced claim. Serializing capacity
  checks through the worker row prevents concurrent over-capacity claims.

### APIs and monitoring

- Added admin endpoints:
  - `POST /workers/{id}/enable` â€” enables, clears draining, converts `OFFLINE`
    liveness to `UNKNOWN`; the worker stays `INACTIVE` until a fresh heartbeat
  - `POST /workers/{id}/disable` â€” sticky `OFFLINE`
- Existing drain/deregister now use the separated lifecycle fields and audit
  actions (`worker.drain`, `worker.enable`, `worker.disable`,
  `worker.deregister`).
- `WorkerResponse` adds `enabled`, `draining`, `liveness`,
  `heartbeatAgeSeconds`.
- `MonitoringSummaryResponse` and `/monitoring/summary` add
  `workersDraining`.

### Frontend (FlowOps)

- Updated worker API types and resources with lifecycle fields and
  enable/disable calls.
- Workers list/detail now display persisted liveness, heartbeat age, capacity,
  enabled/draining lifecycle, and admin Enable / Drain / Disable / Deregister
  actions (destructive actions confirmed).
- Overview worker total and health breakdown include `workersDraining`.

### Tests added/updated

- Rewrote `WorkerServiceTest` for registration validation/normalization,
  metadata preservation, heartbeat no-op/drain semantics, and
  enable/disable/drain/deregister lifecycle.
- Rewrote `WorkerSelectionServiceTest` for no-fallback stale/missing-heartbeat/
  saturated/capability/round-robin behavior.
- Added `WorkerHealthMonitorTest` for stale/offline transitions, disabled skip,
  draining preservation, fresh skip, and invalid timeout config.
- Updated `LeaseClaimServiceTest` for the worker-lock dependency and added
  capacity/capability/disabled/draining/stale rejection cases.
- Updated `WorkerControllerTest` for enable/disable/drain endpoints.
- Updated `RunClaimConcurrencyIT` worker fixtures with lifecycle fields.
- Added frontend resources tests for worker lifecycle endpoints and
  `Workers.test.tsx` for liveness/heartbeat/capacity rendering and enable action.

### Verification

Executed locally on Windows PowerShell:

- Backend targeted suite:
  `.\mvnw.cmd -q test "-Dtest=WorkerServiceTest,WorkerSelectionServiceTest,WorkerHealthMonitorTest,LeaseClaimServiceTest,WorkerControllerTest,WorkerExecutionServiceTest,DueRunDispatcherTest,MonitoringControllerTest,SchedulerMetricsTest"`
  â€” **PASS**.
- Frontend `npm test` â€” **12 files / 58 tests PASS**.
- Frontend `npm run lint` â€” exit 0, pre-existing warnings only.
- Frontend `npm run build` â€” **PASS**.

Unverified (environment limitations):

- Docker/Testcontainers unavailable: V15 Flyway runtime migration,
  `RunClaimConcurrencyIT`, `AuthFlowIT`, and live worker/capacity concurrency
  behavior are **UNVERIFIED**.
- Playwright unavailable: browser E2E is **UNVERIFIED**.
- Full Maven `test`/`verify` was not run in this pass; prior known pre-existing
  failures include `JobControllerTest` cases and
  `DistributedJobSchedulerApplicationTests.contextLoads`.

## Documentation Updated

- `docs/worker-protocol.md` â€” registration, heartbeat, claim locking,
  separated lifecycle, health monitor, hard selection, graceful shutdown.
- `documentation/api.md` and `documentation/api.md (current contract source; no OpenAPI artifact)` â€” worker lifecycle fields, enable and
  disable endpoints, monitoring `workersDraining`, audit actions.
- `documentation/invariants.md` â€” V15 lifecycle invariants and no-fallback selection.
- `documentation/architecture.md` and `docs/DATABASE_DESIGN.md` â€” V15 schema, monitor,
  selection, claim and controller descriptions.
- `docs/testing.md` â€” Feature 4 test coverage and unverified Docker/E2E scope.
- `documentation/operations/operations-runbook.md` â€” liveness/disable operation guidance.
- `README.md` â€” current status mentions V15 worker management.
- `docs/FEATURE_4_AUDIT.md` â€” pre-implementation audit.

## Remaining Hardening / Follow-ups

- Run Docker/Flyway/Testcontainers ITs and Playwright E2E in an environment
  with Docker/browsers before claiming live migration or concurrency proof.
- Consider explicit conflict/idempotent handling for concurrent duplicate
  worker registration if required by deployment semantics.
- Full Maven suite has pre-existing unrelated failures; run targeted suites in
  CI or fix separately.

