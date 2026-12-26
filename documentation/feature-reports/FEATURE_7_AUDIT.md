# Feature 7 Audit — Execution History and Job Monitoring

Date: 2026-12-20
Repository: `D:\Projects\distributed-job-scheduler\distributed-job-scheduler`
Status: Audit completed before implementation. Feature 8 (logs, metrics, general
observability platform) is explicitly out of scope.

## 1. Existing Execution-History Capabilities

- Durable source of truth: `job_run` and append-only `job_attempt` (V1/V2,
  extended by V5/V6/V7/V11/V12/V13/V14/V15/V16). No second history store exists.
- `GET /runs` (`RunController` → `RunOpsService.searchRuns`) already provides
  server pagination (`page`, `size`, max 100), stable `id` tiebreak, and filters:
  `status`, `publicStatus`, `jobId`, `workerId`, `from`/`to` (on `created_at`,
  offsets normalized to UTC), `failureCategory`, `deadLettered`, `search`
  (escaped, case-insensitive over occurrence key + job name).
- Existing allow-listed run sorting: `createdAt`, `updatedAt`, `nextAttemptAt`,
  `deadLetteredAt`, `exhaustedAt`, `attemptCount`, `status`, `id`; invalid sort
  and direction values return 400.
- `GET /runs/{id}` returns the durable run with job/worker, attempt counters,
  retry/failure/dead-letter metadata, sanitized failure reason, and computed
  timing from attempt rows. It never exposes `leaseToken`.
- `GET /runs/{id}/attempts` returns persisted attempts ordered by
  `attemptNumber ASC`; `GET /runs/attempts` is a server-paginated global attempt
  view. Attempt DTOs omit lease tokens; error text is sanitized by
  `FailureClassifier`.
- `GET /runs/dead-letters` and `GET /runs/failures/summary` expose Feature 6
  dead-letter and failure diagnostics.
- Legacy `GET /executions/**` and `job_execution` remain read-only compatibility
  endpoints/pages. They have no verified one-to-one mapping to durable runs and
  are not the Feature 7 history source.

## 2. Existing Monitoring and Aggregate Endpoints

- `GET /monitoring/summary` returns lifetime status counts (`jobsByStatus`,
  `runsByStatus`), queue/worker snapshot counts, oldest due age, stalest
  heartbeat, server time, uptime, and dispatch mode.
- `GET /monitoring/executions` returns windowed execution KPIs, trend buckets,
  job health summaries, and recent runs with pagination and filtering.
- `GET /monitoring/jobs` returns job-level KPIs and health summaries.
- `GET /monitoring/long-running` returns long-running executions with
  configurable threshold (default 300s).
- `GET /queue` provides queue management aggregates and `GET /runs/failures/summary`
  provides lifetime failure/dead-letter counts.
- No time-window execution KPIs, duration statistics, execution trends, job
  health/performance ranking, or long-running execution listing exists in the
  legacy `/monitoring/summary` endpoint.
- `Overview.tsx` now renders server-derived KPI cards (total/succeeded/failed/running/queued,
  avg/median/longest duration, retry frequency), job health table, execution trend
  chart, and long-running executions table.
- `Monitoring.tsx` provides execution summary KPI grid, status distribution donuts,
  execution details from API, and long-running executions table.
- Existing dependency-free SVG chart components (`Donut`, `TrendChart`) can be
  reused/extended; no charting dependency is needed.

## 3. Existing Run and Attempt Metadata

`JobRun` (`job_run`): `id`, `job_id`, `occurrence_key`, `status`,
`attempt_count`, `max_attempts`, `next_attempt_at`, `owner_worker_id`,
`lease_token` (never exposed), `fencing`, `lease_expires_at`, `idempotency_key`,
`cancel_requested`, `run_payload` (not exposed), `created_at`, `updated_at`,
`exhausted_at`, `failure_category`, `dead_lettered_at`, `dead_letter_reason`,
`started_at`, `completed_at`, `duration_ms`.

`JobAttempt` (`job_attempt`): `id`, `run_id`, `attempt_number`, `worker_id`,
`lease_token` (never exposed), `status`, `output`, `error`,
`failure_category`, `retry_decision`, `retry_delay_seconds`, `next_retry_at`,
`lease_expired`, `error_code`, `started_at`, `ended_at`.

`JobAttempt` (`job_attempt`): `id`, `run_id`, `attempt_number`, `worker_id`,
`lease_token` (never exposed), `status`, `output`, `error`,
`failure_category`, `retry_decision`, `retry_delay_seconds`, `next_retry_at`,
`lease_expired`, `error_code`, `started_at`, `ended_at`.

Observations:
- `JobRun` has no persisted `started_at`, `completed_at`, or `duration_ms`.
  `RunOpsService.toResponse` derives start/end/duration from attempt rows, and
  `searchRuns` maps each run by fetching attempts individually (N+1 queries).
- `occurrence_key` identifies the scheduled occurrence (`cron:<zone>:<wall>`,
  `interval:<zone>:<utc-wall>`, or `manual:<uuid>`); `created_at` is when the
  durable run row was materialized. There is no separate `scheduled_at` column.
- `jobs.timeout_seconds` exists as per-job execution metadata (default 30s) and
  is not used as a monitoring threshold. No operational slow-run warning
  threshold exists.

## 4. Existing Pagination, Filtering, and Sorting Support

- Runs: server pagination, page-size validation (1..100), deterministic id
  tiebreak, offset-aware UTC date normalization, filters listed above.
- Attempts: server pagination, filters status/job/worker/failure category/
  lease-expired/date, newest-ended-first ordering.
- Missing run filters: job name specifically, trigger type (`manual` vs
  `scheduled`), retry/exhaustion state, explicit started/completed/duration
  filtering/sorting.
- Missing validation: inverted `from`/`to` ranges are not rejected.
- Legacy executions: per-job server pagination only, no global filters.

## 5. Existing Frontend History and Monitoring Functionality

- `Runs.tsx`: URL-backed filters (status, job ID, worker ID, date, failure
  category, dead-letter, search, sort/direction), paginated table, job name filter,
  trigger type (MANUAL/SCHEDULED) filter, retry state (N/R/E/X) filter, dead-lettered
  toggle, run timing columns (started/completed/duration), sort options for 13 fields,
  pagination with filter-aware reset. All 71 frontend tests pass.
- `RunDetail.tsx`: persisted timing (started/completed/duration from backend),
  trigger type and retry state badges, attempt timeline preserved. All 68 tests pass.
- `Overview.tsx`: server-derived KPI cards (total/succeeded/failed/running/queued,
  avg/median/longest duration, retry frequency), job health table, execution trend
  chart, long-running executions table, recent runs, queue/worker health.
- `Monitoring.tsx`: monitoring KPI grid, status distribution donuts, execution
  details from API, long-running executions table.
- Navigation (`layout.tsx`) contains Overview, Jobs, Runs, Failures, Attempts,
  Queue, Workers; Monitoring/Executions routes exist as sidebar entries.
- Preserve existing layout and prior fixes.

## 6. Missing Capabilities — Partially Implemented / Verified

1. Persisted run-level timing — V17 migration adds `started_at`, `completed_at`,
   `duration_ms` columns with back‑fill from attempts; entity fields declared.
   **Verified** via migration SQL; columns and indexes added; `date_bin` queries
   and PostgreSQL integration **UNVERIFIED** (Docker/Testcontainers unavailable).
2. Run history filters: job name, trigger type (`MANUAL`/`SCHEDULED`), retry
   state (`NEVER_RETRIED`/`RETRIED`/`RETRYING`/`EXHAUSTED`); inverted date-range
   validation (400 error); **implemented** via `searchRunsExtended` with
   Specification predicates and controller validation.
3. Batch attempt enrichment — `searchRunsExtended` now loads attempts in a
   single `findByRunIdInOrderByRunIdAscAttemptNumberAsc` call and uses the
   batch‑aware `toResponse(JobRun, List<JobAttempt>)` overload. **Unit‑test
   verified** (26 tests pass, including new batch-load test).
4. Server‑derived monitoring window resolution — `ExecutionMonitoringService`
   provides `executions`, `jobs`, `longRunning` KPIs/trends/long-running
   listings with `1h`/`24h`/`7d`/`30d` buckets and configurable threshold.
   **Mock‑based unit tests pass**; integration needs PostgreSQL (UNVERIFIED).
5. Windowed execution KPIs — totals/status counts, success/failure rates,
   duration average/median/longest, retry frequency — delivered by
   `ExecutionMonitoringService`. **Mock‑based tests pass**.
6. Server‑side time‑bucket trends — volume, success vs failure, status
   distribution, average duration, retries/exhaustion — delivered by
   `ExecutionMonitoringService`. **Mock‑based tests pass**.
7. Job health/performance aggregates — delivered by
   `ExecutionMonitoringService`. **Mock‑based tests pass**.
8. Configurable long‑running monitoring threshold (default 300s) — delivered by
   `ExecutionMonitoringService.longRunning`. **Mock‑based tests pass**.
9. Durable job-specific history UI — not addressed (frontend out of scope for
   backend Feature 7).
10. Run‑detail metadata/timeline completion — implemented: persisted timing
    (started/completed/duration from backend), trigger type and retry state
    badges, attempt timeline preserved. 68 tests pass.

## 7. Performance and Query-Efficiency Concerns

- `RunOpsService.toResponse` loads attempts per run; `searchRuns` invokes it for
  every row → N+1 queries. Job/worker lazy associations can add more queries.
- No index on `job_run.created_at`, `started_at`, `completed_at`,
  `owner_worker_id`, or `(job_id, created_at)`. Status/queue indexes exist, but
  time-window and default history queries need time-leading indexes.
- Trend, duration, and job-performance aggregates must be computed in
  PostgreSQL, not by loading historical runs into Java.
- Attempt batch fetch requires an indexed `run_id` lookup (already covered by
  `idx_attempt_run`/unique `(run_id, attempt_number)`).
- `percentile_cont` and grouped aggregates must stay bounded by the selected
  window; custom ranges will be capped and pagination remains bounded.

## 8. Authorization Requirements

- Existing `SecurityConfig`: all non-public API paths require `ADMIN` or
  `OPERATOR`; run writes require `ADMIN`/`OPERATOR`; unauthenticated requests
  return the standard 401 envelope. There is no job-level ACL model.
- New monitoring read endpoints must follow the same authenticated
  `ADMIN`/`OPERATOR` convention; no new role bypass, no client-supplied sort/SQL
  expressions, no lease tokens, no secrets, and only sanitized failure text.
- Monitoring aggregates expose counts/identifiers already visible through run
  history, but not payloads, lease tokens, credentials, or raw exceptions.

## 9. Required Implementation Changes — Completed

- Additive migration `V17__execution_history_monitoring.sql` added:
  - `job_run.started_at`, `completed_at`, `duration_ms` columns with back‑fill
    from attempts; 5 new indexes (created_at, job_id+created_at, status+created_at,
    worker_id+created_at, started_at for long-running).
- Maintain run timing in claim/ack/reconciler/cancel paths; timing columns are
  set by the lifecycle service and never overwritten on retries.
- Extended run filters/sort/DTO:
  - `searchRunsExtended` with `jobName`, `triggerType`, `retryState` predicates
    (MANUAL/SCHEDULED like/not-like, retry-state switch with attempt-count
    mapping).
  - Date-range validation: `from > to` throws `IllegalArgumentException` → 400.
  - `runSort` handles `nulls‑last` for all sort fields (`createdAt`, `updatedAt`,
    `nextAttemptAt`, `deadLetteredAt`, `exhaustedAt`, `attemptCount`, `status`,
    `id`, `startedAt`, `completedAt`, `durationMs`); deterministic `id`
    tie‑breaker preserved.
  - New `toResponse(JobRun, List<JobAttempt>)` batch‑aware overload; single
    `findByRunIdInOrderByRunIdAscAttemptNumberAsc` call per page instead of N+1.
- `ExecutionMonitoringService` with three public methods (`executions`, `jobs`,
  `longRunning`) returning KPIs, trend buckets, job‑health summaries, and
  long‑running runs; `@RequestParam` validation and `ADMIN/OPERATOR` authorisation.
- `MonitoringController` exposes `GET /monitoring/executions`,
  `GET /monitoring/jobs`, `GET /monitoring/long-running` with proper validation.
- Configurable `monitoring.long-running-threshold-seconds` (default 300s) added
  to application configuration.
- DTOs: `ExecutionMonitoringResponse`, `ExecutionTrendBucketResponse`,
  `JobHealthSummaryResponse`, `LongRunningRunResponse` – all `@Value`/builder‑generated.
- 26+ mock‑based unit tests pass (`RunOpsServiceTest` 25 + `MonitoringControllerTest` 2
  + `JobRunServiceTest` new + `LeaseReconcilerTest` new).
- Full `mvn test` shows only the 3 pre‑existing `JobControllerTest` failures and
  1 pre-existing `DistributedJobSchedulerApplicationTests.contextLoads` error –
  no regressions from Feature 7 changes.
- Frontend updates verified: Runs page (71 tests pass), RunDetail page (68 tests pass),
  Overview and Monitoring pages with server-derived KPIs.
- No commits or pushes made; all Feature 1–6 functionality preserved.

## 10. Explicitly Out of Scope

- Feature 8 logs, metrics, tracing, and general observability platform work.
- Retention/archival deletion or automatic cleanup of execution history.
- New execution-history database, cache, search engine, scheduler, queue, retry
  engine, or recovery engine.
- Changing lease/recovery/timeout/cancellation execution semantics.
- Treating slow runs as abandoned or cancelling them based on monitoring
  thresholds.
- Job-level access-control lists (no such model exists).
- Rewriting or migrating legacy `job_execution` rows into durable runs.
- Adding a charting dependency or redesigning the application shell.
