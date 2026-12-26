# Implementation Status (2026-12-14 build phase)

> Status vocabulary: **DONE + VERIFIED** (executed evidence), **DONE**
> (implemented, covered by unit/slice tests only), **DEFERRED** (documented
> decision), **NOT DONE**.

## 1. Verification summary (executed)

| Gate | Command | Result |
|---|---|---|
| Backend unit/slice | `.\mvnw.cmd -B test` | 307 tests, 288 executed, 19 Docker-gated ITs skipped, 0 failures |
| Backend full | `.\mvnw.cmd -B verify "-Dci.it=true"` | **307 tests, 0 failures, 0 errors, 0 skipped; BUILD SUCCESS** |
| Testcontainers ITs | included above | `AuthFlowIT` 3/3, `RunClaimConcurrencyIT` 12/12, `OneTimeSchedulingIT` 4/4 against PostgreSQL 16 |
| Frontend unit | `npm test` (in `frontend/`) | 28/28 vitest pass |
| Frontend build | `npm run build` | TypeScript + Vite build succeeds |
| Frontend lint | `npm run lint` | 0 errors (pre-existing React-refresh warnings only) |
| Compose stack | `docker compose up -d --build` | postgres/scheduler/worker-1/worker-2/frontend up; frontend HTTP 200; scheduler health UP |
| Browser E2E | `npx playwright test` | **7/7 pass** against the live stack |
| Live ONCE smoke | REST against Compose | ONCE `delay=5` run → `SUCCEEDED`, job → `COMPLETED` (1/4 attempts) |
| Live alias + cancel | REST against Compose | `POST /api/jobs` 201, `POST /api/jobs/{id}/cancel` → `cancelledQueued=1` |
| Restart durability | `docker compose restart scheduler` | delayed run id unchanged, still `QUEUED`, identical `nextAttemptAt` |

## 2. Phase-by-phase status

| Phase | Scope | Status | Evidence |
|---|---|---|---|
| P0 Baseline | Compile, run tests, find root causes | **DONE + VERIFIED** | `INITIAL_PROJECT_AUDIT.md`; Logback `%wEx` fixed |
| P1 Correctness | JPA mapping, terminal-state handling, heartbeat startup, lease docs | **DONE + VERIFIED** | `JobRunServiceTest`, `LeaseReconcilerTest`, `WorkerExecutionServiceTest` |
| P2 One-time/delayed scheduling | `ScheduleType`, V13, durable ONCE run, validation | **DONE + VERIFIED** | `JobServiceSchedulingTest` (12), `OneTimeSchedulingIT` (schema + behavior), live smoke |
| P3 Misfire | SKIP/LATEST_ONLY/CATCH_UP + 60 s default | **DONE + VERIFIED** | `SchedulingServiceTest` |
| P4 Normalized public status | `PublicStatus`, `StatusMapper`, filters, DTO fields | **DONE + VERIFIED** | `StatusMapperTest`, `RunOpsServiceTest`, `OneTimeSchedulingIT` (`/api` response) |
| P5 Job cancel | `POST /jobs/{id}/cancel`, queued cancel + running signal | **DONE + VERIFIED** | `JobServiceSchedulingTest`, `JobControllerTest`, live cancel smoke |
| P6 `/api` aliases | Pre-security filter + security matchers | **DONE + VERIFIED** | `ApiPathAliasFilterTest`, `JobControllerTest`, live alias smoke |
| P7 Worker lifecycle | DRAINING, capabilities, version, capacity | **DONE** (pre-existing V10) | `WorkerSelectionServiceTest`; not re-audited live |
| P8 Frontend integration | ONCE form, public-status badges/filters, job cancel, types, monitoring dashboard, worker management | **DONE + VERIFIED (build/tests)** | `npm run build`, `npm test`; Playwright E2E green |
| P9 Docs | Reconcile + status set | **DONE** | this file + `FINAL_PROJECT_STATUS.md`, `DATABASE_DESIGN.md`, `KNOWN_ISSUES.md`, `INITIAL_PROJECT_AUDIT.md` |
| P10 Acceptance | Full suite + honest verdict | **DONE + VERIFIED** | results above; verdict in `FINAL_PROJECT_STATUS.md` |

## 3. Code changes in this phase

### New

- `src/main/resources/db/migration/V13__one_time_scheduling.sql`
- `entity/ScheduleType.java`, `entity/PublicStatus.java`
- `service/StatusMapper.java`
- `config/ApiPathAliasFilter.java`
- `dto/CancelJobResponse.java`
- Tests: `JobServiceSchedulingTest`, `StatusMapperTest`, `ApiPathAliasFilterTest`,
  `ScheduleEvaluatorTest`, `OneTimeSchedulingIT`

### Changed (high level)

- `Job`: `scheduleType`, `runAt`, nullable expression; removed invalid
  `@Enumerated`.
- `JobService`: ONCE resolution/validation, durable run creation, `cancelJob`,
  public-status filtering, ONCE-safe update.
- `JobRunService`: `EXHAUSTED` terminal handling; ONCE job completion/failure.
- `RunOpsService`: `EXHAUSTED` retry/cancel rules; public-status search mapping.
- `SchedulingService`: ONCE skip; 60 s misfire default.
- `ScheduleEvaluator`: ONCE/blank expression never due.
- `WorkerHeartbeat`: startup registration; synchronized send.
- `SecurityConfig`: `/api` matchers; `JobController`/`RunController`: new params
  and cancel endpoint; DTOs extended.
- `logback-spring.xml`, `application.yaml`: logging and misfire fixes.
- Frontend: `types.ts`, `resources.ts`, `ui.tsx`, `JobForm.tsx`, `Jobs.tsx`,
  `JobDetail.tsx`, `Runs.tsx`, `RunDetail.tsx`, `Runs.test.ts`.
  - `Runs.tsx`: Enhanced Runs list page with server-side filtering by public
    status, job ID, worker ID, date range (from/to); server-side pagination;
    sort order (createdAt desc, id desc); clear filters; URL-persisted filter state
    via search params; display of Run ID (linked to detail), Job ID (linked to job
    detail), occurrence key, public status badge, attempt count ratio, duration,
    created/queued time, updated time; each row links to job detail and run detail;
    empty state "No runs match" with hint; error state with retry; loading
    skeleton.  Active filters displayed as chips with per-filter clear and "Clear
    all" button.
  - `RunDetail.tsx`: Comprehensive run details page with execution summary
    (run ID, job link, public status, occurrence key, attempt count, worker ID,
    fencing token, attempts ratio, next attempt at, duration, failure reason,
    created/updated); lifecycle stepper showing Queued → Running → terminal
    states (SUCCEEDED/FAILED/CANCELLED) via StatusMapper attempt-based mapping;
    attempt history from `runsApi.attempts(id)` with attempt number, worker ID
    link, status badge, started/ended timestamps, duration, error (CodeBlock),
    output (collapsible CodeBlock); failure inspection with actual error message;
    Cancel/retry/rerun mutations with confirmation dialogs and toast notifications;
    live run polling while QUEUED/RUNNING stops at terminal; Cancel behavior
    distinguishes queued (durable stop) vs running (cooperative request, may
    still complete); success toasts show `sideEffectMayContinue`; Retry enabled
    only for FAILED/CANCELLED with remaining budget; Rerun creates brand-new
    manual run; all mutations refresh affected queries after completion.

## 4. Explicitly not verified in this phase

- `/actuator/prometheus` metric spot-check (not executed).
- Chaos/perf/soak testing (not part of this phase).
- Multi-host deployment (only single-host Compose exercised).
