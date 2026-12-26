# Phase 3 Validation Record â€” Reliability Hardening, Contracts, Observability

Date: 2026-10-14. Baseline: `master@c29a903` + Phase-2 uncommitted work, 87/87 green.
Result: `mvn verify -Dci.it=true` â†’ **130/130, 0 failures** (incl. 5 Testcontainers ITs).

## Reliability findings and fixes

1. **Retry selection now bounded + deterministic.** `dueRetries` loaded the full
   unbounded QUEUED-due list and truncated in memory with no ordering (starvation
   risk under backlog). Now a DB-level page (`nextAttemptAt ASC, id ASC`) capped
   at the poller batch size. Proven by `dueRetriesAreOldestFirstAndBounded` on
   real PostgreSQL. `findByStatusAndNextAttemptAtBefore` signature changed
   accordingly; no other callers existed.
2. **Paused jobs no longer burn attempts (durable).** `DueRunDispatcher` skipped
   the ACTIVE check, so queued runs of paused jobs were claimed, worker-rejected
   as failures, and retried to terminal FAILED. Now deferred (QUEUED preserved
   for resume). Tested. Legacy path intentionally unchanged (frozen).
3. **Dead code removed** (verified zero callers incl. tests): `markCancelled`
   (superseded by `cancelRun`), `getActiveWorkerEntities`, unused native query
   `findDueRunsForUpdate`.
4. **Heartbeat can no longer resurrect deregistered workers.** `updateHeartbeat`
   returned OFFLINE workers to ACTIVE. Now OFFLINE is sticky; INACTIVE still
   recovers. Tested.
5. **Reconciler per-run containment.** One poisoned run aborted the whole batch
   until the next tick; each run is now contained and the rest still recover.
   Tested.
6. **Multi-scheduler safety re-verified by construction + IT:** occurrence UNIQUE
   + race-safe creation (8-way IT), row-locked claims with exactly-one-winner IT,
   ShedLock-serialized pollers, fencing/token/terminal/duplicate guards in
   `recordAttemptResult` (8 new unit tests), reconciler cancel-convergence and
   orphan-row tests. Delivery remains at-least-once for effects, exclusive for
   claims (documented in `documentation/invariants.md`).
7. **Not fixed (documented limits):** lease renewal unwired â€” jobs should finish
   within the 60 s lease; `renewLease`/`ownsLease` kept as designed API.
   Reconciler requeues immediately (no backoff), bounded by `maxAttempts`.

## API contract fixes

- `DELETE /jobs/{id}` with history now returns **409** ("pause it instead") instead
  of an FK-driven 500/409-generic. Tested.
- Invalid `timezone` rejected with **400** at create/update (was silently coerced
  to UTC). Tested.
- `GET /runs` sort pinned to `createdAt,desc + id,desc` for stable pages (matches
  `documentation/api.md`).
- `toResponse` made read-only transactional (lazy-association safety).
- Cancel audit now logs the pre-transition state.
- New `@WebMvcTest` suites (15 tests) pin auth (401), validation (400), 404/409
  mappings, pagination bounds, and idempotent-trigger 201/200 â€” through the real
  `SecurityConfig` (explicit `@Import`; Boot 4 slices do not auto-detect shared
  `@TestConfiguration`, and `@WebMvcTest` needs `@EnableWebSecurity` infrastructure
  â€” both learned empirically).
- OpenAPI: latest springdoc is 2.8.6 (Boot 3 only, verified via Maven Central);
  no Boot-4-compatible release exists â†’ deferred again, `documentation/api.md` remains the
  contract and was updated (delete guard, skip-inactive, sort note).

## Observability and config

- New `scheduler.queue.oldest_due_age_seconds` gauge (indexed scalar) for dispatch-
  stall alerts; metric-cardinality test guards against `jobId/runId/workerId` labels.
- `health.show-details: always` â†’ `when-authorized` (details no longer public).
- Prometheus/metrics endpoints remain ADMIN-only (verified in `SecurityConfig`).
- No CORS/rate-limit/token-rotation changes (no frontend; documented limits).

## Database review (read-only)

- V1â€“V5 untouched; no new migration needed (all changes fit existing schema).
- EXPLAIN on due-retry/count/min queries: seq scans at current tiny scale, correct
  planner behavior; `idx_run_status_next`, `idx_jobs_next_run`, partial idempotency
  indexes present for growth. No index changes.
- Legacy `job_execution` rows untouched.

## CI/deployment

- `.github/workflows/ci.yml` unit step replaced an already-stale hardcoded test
  list with plain `mvn -B test` (self-skipping ITs stay skipped; `-Dci.it=true`
  step runs them). Not observed remotely â€” no remote access; local `verify`
  is the evidence.
- Live Docker stack was NOT rebuilt/redeployed in Phase 3 (stable demo env);
  all behavior verified via unit + Testcontainers PG tests instead.
- `docs/runbooks/*`, `documentation/cutover.md` (cutover lessons already present),
  `documentation/operations/operations-runbook.md` (queue-age metric), `documentation/invariants.md` (delivery +
  multi-scheduler + renewal limits), `documentation/api.md` updated.

## Remaining risks â†’ next phase

- Lease renewal unwired (long-job duplicates); per-worker credentials/token
  rotation; OpenAPI pending upstream; `GET /jobs`, `/workers`, legacy
  `/executions/**` unpaged (documented; durable `/runs` is the paged path).
- Recommended next: staging soak of durable mode per `documentation/cutover.md`,
  then frontend (API-first, contracts now pinned by tests).

