# Feature 3 — Complete Scheduling Engine: Implementation Report

## Overview

Feature 3 turns the FlowOps scheduler into a complete scheduling engine without
parallel scheduler processes or changes to the durable run model:

- Three schedule types: `CRON` (6-field Spring cron, IANA timezone aware),
  `ONCE` (single durable run with `runAt`/`delay`), and `INTERVAL` (fixed-rate
  elapsed-time recurrence, new in V14).
- Authoritative cursor mechanics: `lastSlotAt` + `nextRunAt` persisted in UTC,
  with `UNIQUE(job_id, occurrence_key)` as the duplicate-prevention backstop and
  a row lock plus ShedLock for multi-instance safety.
- Correct timezone/DST handling for cron (gap shifts forward, overlap resolves
  to the earlier instant and fires once), interval slots keyed by UTC instant,
  and browser local-time → UTC conversion for `ONCE`.
- Due-job detection by indexed due-candidate query instead of scanning all
  active jobs; bounded batching and structured cycle summary logs.
- Missed-execution handling: `SKIP`, `LATEST_ONLY` (alias `RUN_ONCE`), `CATCH_UP`,
  plus a maximum missed-execution age bound and backlog restart-to-now recovery.
- Schedule update/pause/resume semantics: edits recalculate cursor/next run and
  bump `scheduleGeneration`; terminal jobs cannot be resumed.
- Backend APIs for schedule preview/validation and persisted schedule view, and
  FlowOps UI support for intervals, timezone-aware ONCE, and backend preview.
- Unit tests on both backend and frontend; docs updated. Docker-dependent
  integration/E2E verification remains `UNVERIFIED` in this environment.

The Phase 0 audit is in `docs/FEATURE_3_AUDIT.md`.

---

## Backend changes

### Data model & migration (additive)

- `entity/ScheduleType.java`: added `INTERVAL` alongside `CRON` and `ONCE`.
- `entity/IntervalUnit.java` (new): `SECONDS`, `MINUTES`, `HOURS`, `DAYS`
  with `toSeconds()` and overflow-safe conversion.
- `entity/Job.java`: added `intervalValue`, `intervalUnit`; lifecycle timestamps
  now use `LocalDateTime.now(ZoneOffset.UTC)` hooks.
- `src/main/resources/db/migration/V14__interval_scheduling.sql` (new):
  - adds `interval_value INTEGER`, `interval_unit VARCHAR(16)`;
  - extends `chk_jobs_schedule_type` to `('CRON','INTERVAL','ONCE')`;
  - replaces `chk_jobs_schedule_shape` with per-type shape checks
    (CRON requires expression and null runAt/interval columns; INTERVAL requires
    positive value + valid unit and null expression/runAt; ONCE requires runAt
    and null interval columns; application validation rejects cron expressions
    on ONCE for legacy compatibility);
  - adds `idx_jobs_due_schedule (status, schedule_type, next_run_at)`.

### Scheduling engine

- `scheduler/ScheduleValidator.java` (new): authoritative validation and
  normalization for cron, interval (`1..10 years`), IANA timezones, and misfire
  policies (`RUN_ONCE` → `LATEST_ONLY`; supported `SKIP`, `LATEST_ONLY`,
  `CATCH_UP`; invalid throws `IllegalArgumentException` → HTTP 400).
- `scheduler/OccurrenceKeyGenerator.java`: added `nextIntervalSlot`,
  `intervalKey` (`interval:<zone>:<UTC yyyyMMdd'T'HHmmss>`), `nextSlotFor` for
  CRON/INTERVAL; cron keys remain deterministic per zone wall time.
- `scheduler/ScheduleEvaluator.java`: rewritten to be timezone/cursor aware via
  the injected generator (`lastSlotAt`/`createdAt` cursor, UTC comparisons);
  ONCE jobs are never evaluated by the recurring path.
- `service/SchedulingService.java`: rewritten for CRON + INTERVAL
  materialization. Keeps the row-locked cursor, UNIQUE/conflict handling and
  overlap deferral. Misfire logic applies:
  - `SKIP`, `LATEST_ONLY`/`RUN_ONCE`, `CATCH_UP` (bounded by
    `scheduler.max-catchup-slots`, default 500);
  - absolute age bound `scheduler.max-missed-age-seconds` (default 86400);
  - backlog-too-old and capped-collapsing reset cursor to now;
  - skipped slots counted via `SchedulerMetrics.misfireSlotsSkipped`;
  - 9-arg `@Autowired` constructor with property defaults; legacy 8-arg
    constructor retained for existing tests.
- `repository/JobRepository.java`: added
  `findDueSchedulingCandidates(status, types, nowUtc, pageable)` selecting
  `nextRunAt IS NULL OR nextRunAt <= now`.
- `scheduler/JobScheduler.java`: rewritten to page due candidates (200/page,
  max 5 pages/tick), in durable mode bypass `ScheduleEvaluator.isDue` and rely
  only on `SchedulingService`, keep shadow-mode backlog bound, and emit a
  structured cycle summary log (`due/created/dispatched/deferred/errors`).

### Services & APIs

- `service/JobService.java`:
  - create: schedule-type inference (explicit > interval fields > runAt/delay >
    expression > immediate ONCE), cross-type validation, ONCE durable run in
    the same transaction, recurring initial cursor + `nextRunAt` via
    `rebaseCursor`;
  - update: schedule type immutable; CRON requires expression, INTERVAL
    requires value/unit, ONCE rejects cron/interval; schedule/timezone changes
    rebase cursor, recalculate `nextRunAt` and bump `scheduleGeneration`;
  - resume: rejects terminal `COMPLETED`/`FAILED` (409 via
    `IllegalStateException`), rebases recurring cursors and bumps generation.
- `service/ScheduleService.java` (new): read-only preview/validation using the
  same `OccurrenceKeyGenerator` as the scheduler, plus persisted schedule view
  with resolved `effectiveMisfirePolicy`.
- `controller/ScheduleController.java` (new):
  - `POST /jobs/schedule/preview` (ADMIN) → `SchedulePreviewResponse`;
  - `POST /jobs/schedule/validate` (ADMIN) → same contract;
  - `GET /jobs/{id}/schedule` (ADMIN/OPERATOR) → `JobScheduleResponse`.
  All wrapped in `ApiResponse`; `/api` alias continues to work via
  `ApiPathAliasFilter`.
- DTOs: `CreateJobRequest`/`UpdateJobRequest` add interval fields;
  `JobResponse` adds `intervalValue`, `intervalUnit`, `lastSlotAt`;
  new `SchedulePreviewRequest`, `SchedulePreviewResponse`, `JobScheduleResponse`.
- `src/main/resources/application.yaml`: adds
  `scheduler.max-missed-age-seconds` (`SCHEDULER_MAX_MISSED_AGE_S`, default
  86400) and documents misfire configuration.

---

## Frontend changes (FlowOps)

- `src/lib/api/types.ts`: `ScheduleType` adds `INTERVAL`; added `IntervalUnit`,
  `MisfirePolicy`; `Job`/`CreateJobPayload` add interval fields and
  `lastSlotAt`; new `SchedulePreviewRequest`, `SchedulePreviewResponse`,
  `JobSchedule` types.
- `src/lib/api/resources.ts`: added `jobsApi.getSchedule`,
  `jobsApi.previewSchedule`, `jobsApi.validateSchedule`; documented
  `scheduleType` filter to include `INTERVAL`.
- `src/lib/schedule.ts` (new):
  - `zonedLocalToInstant` with java.time-compatible DST semantics (gap shifts
    forward, overlap selects earlier instant) and input/timezone validation;
  - `fmtTimeInZone` formatting naive-UTC backend timestamps in the job zone;
  - interval validation/formatting/summary helpers and expanded timezone list.
- `src/pages/JobForm.tsx`:
  - INTERVAL configuration (value + unit) with validation and edit support;
  - ONCE local time interpreted in the selected job timezone and converted to
    UTC for submission (replaces browser-local conversion);
  - backend schedule preview via `POST /jobs/schedule/preview` for all types
    (replaces client-only cron preview);
  - expanded timezone list; misfire policy selection including `RUN_ONCE` alias
    and server-default option; preserves existing fields on edit.
- `src/pages/JobDetail.tsx`: overview shows schedule description (cron/interval/
  one-time), job-zone formatted times, last scheduled slot, next run, resolved
  misfire policy, schedule generation (via `GET /jobs/{id}/schedule`), and
  refreshes schedule data after mutations.
- `src/pages/Jobs.tsx`: INTERVAL filter and interval schedule display; next-run
  and one-time times formatted in the job timezone with UTC tooltip.
- Tests: `src/lib/schedule.test.ts` (DST gap/overlap, offsets, formatting,
  interval validation) and schedule API assertions in
  `src/lib/api/resources.test.ts`.

---

## Requirement coverage

| Area | Status | Notes |
|---|---|---|
| Scheduling model | COMPLETE | CRON/INTERVAL/ONCE persisted; cursor + nextRunAt + generation |
| Cron scheduling | COMPLETE | Zone/DST-aware next slot; gate uses UTC cursor in durable mode; calendar-boundary tests |
| One-time scheduling | COMPLETE | Durable single run; timezone-aware browser conversion; terminal status handled |
| Interval scheduling | COMPLETE | V14 schema, engine, validation, API, UI, tests |
| Timezone handling | COMPLETE | IANA validation, cron DST policies, UTC interval keys, job-zone UI display |
| Due-job detection & dispatch | COMPLETE | Due-candidate query + index; bounded pagination; durable mode materializes only, RetryPoller dispatches |
| Missed-execution handling | COMPLETE | SKIP / LATEST_ONLY (RUN_ONCE alias) / CATCH_UP + max-age bound + clean 400 validation |
| Multi-instance safety | COMPLETE (design) | ShedLock + row lock + UNIQUE; concurrency IT runtime remains `UNVERIFIED` (Docker unavailable) |
| Schedule update/pause/resume | COMPLETE | Cursor/nextRunAt recalc, generation bump, terminal resume 409 |
| Backend APIs | COMPLETE | Preview/validate/schedule endpoints + contract tests |
| Frontend scheduling UX | COMPLETE | INTERVAL form/list/detail, tz-aware ONCE, backend preview |
| Tests | COMPLETE (unit) | Backend targeted suites + frontend tests; Docker-backed IT/E2E not executable here |
| Performance / observability | COMPLETE | Due index + page cap + structured cycle logs + skipped-slot metric |
| Documentation | COMPLETE | Report + updated API/OpenAPI/architecture/invariants/scheduling/setup/testing docs |

---

## Verification

Backend (repo root, PowerShell):

```powershell
./mvnw.cmd -q -DskipTests test-compile
./mvnw.cmd test '-Dtest=JobSchedulerTest,ScheduleEvaluatorTest,OccurrenceKeyGeneratorTest,SchedulingServiceTest,JobServiceTest,JobServiceSchedulingTest,ScheduleServiceTest,ScheduleControllerTest'
```

Result: **BUILD SUCCESS**, 87 tests run, 0 failures, 0 errors, 0 skipped across
the 8 suite classes above (includes the previous Feature 2 `JobServiceTest`
allow-listed sort tests). Existing `DueRunDispatcherTest` and
`JobControllerTest` were also exercised in earlier runs; `JobControllerTest`
still has the 3 pre-existing Docker/environment failures listed in
`docs/FEATURE_2_IMPLEMENTATION_REPORT.md` and is not caused by Feature 3.

Frontend (`frontend/`):

- `npm test` → **11 test files, 55 tests passed** (includes new schedule and
  API tests).
- `npm run lint` → exit 0; pre-existing warnings only (no errors).
- `npm run build` (`tsc -b && vite build`) → **success** (chunk-size warning only).

### Not verified at runtime (environment limitation)

- Docker/Testcontainers are unavailable, so `*IT` classes (`OneTimeSchedulingIT`,
  `RunClaimConcurrencyIT`), the Spring `contextLoads` test, and Playwright E2E
  could not run. No Feature 3 integration IT was added because it could not be
  executed; a live concurrency IT for duplicate cron/interval materialization is
  recommended once Docker is available.
- The V14 Flyway migration has been reviewed against entity mappings and unit
  tests compile against the updated entities, but its live PostgreSQL execution
  is `UNVERIFIED` here (see `docs/DATABASE_DESIGN.md`).
- Live HTTP behavior of the new schedule endpoints and the FlowOps schedule UI
  is exercised by slice/controller and unit tests, not by a running stack.

---

## Constraints respected

- No parallel scheduler, no redesign of the FlowOps identity or durable
  run/attempt/claim architecture.
- Existing CRON and ONCE behavior preserved; interval support is additive.
- Backend validation remains authoritative; frontend preview is advisory and
  uses the backend evaluator.
- No Feature 4 or unrelated modules were touched.
- No secrets or fake data introduced; all job/run data persists in PostgreSQL.
