# Feature 3 — Complete Scheduling Engine: Phase 0 Audit

Scope: audit the existing FlowOps scheduler before changing anything. End-to-end flow verified in source:

`Job (config) → ScheduleEvaluator / OccurrenceKeyGenerator → SchedulingService.ensureDueRun (cursor + UNIQUE occurrence) → JobRun (QUEUED) → RetryPoller → DueRunDispatcher (claim/fence) → Worker`.

Classifications: `COMPLETE`, `PARTIAL`, `BROKEN`, `MISSING`, `UNVERIFIED`. Runtime integration/E2E behaviour is `UNVERIFIED` in this environment (Docker/Testcontainers unavailable; existing `*IT` are gated on `-Dci.it=true`).

---

## Existing components inspected

| Component | Path | Role |
|---|---|---|
| Job entity | `entity/Job.java` | schedule type, cron, runAt, timezone, lastSlotAt, nextRunAt, scheduleGeneration, misfirePolicy |
| ScheduleType | `entity/ScheduleType.java` | `CRON`, `ONCE` |
| OccurrenceKeyGenerator | `scheduler/OccurrenceKeyGenerator.java` | cron next-slot (zone wall-clock), deterministic keys, zone parsing |
| ScheduleEvaluator | `scheduler/ScheduleEvaluator.java` | legacy/durable gate `isDue(job)` |
| SchedulingService | `service/SchedulingService.java` | due-slot materialization with misfire policies, row lock, cursor advance |
| JobScheduler | `scheduler/JobScheduler.java` | `@Scheduled` poll, profile `scheduler`, ShedLock, mode dispatch |
| RetryPoller | `scheduler/RetryPoller.java` | due QUEUED dispatch poller |
| DueRunDispatcher | `scheduler/DueRunDispatcher.java` | claim → dispatch → fenced ack |
| JobRunService | `service/JobRunService.java` | `getOrCreateRun`, attempt results, retry scheduling, ONCE terminal |
| LeaseClaimService | `service/LeaseClaimService.java` | row-locked claim/fencing/release |
| JobRunRepository | `repository/JobRunRepository.java` | due queries, locks |
| JobService | `service/JobService.java` | create/update/pause/resume/cancel, schedule validation |
| JobController | `controller/JobController.java` | `/jobs` CRUD + pause/resume/cancel |
| RunController/RunOpsService | `controller/RunController.java` | manual trigger `/runs/jobs/{jobId}/execute` |
| Migrations | `V1–V13` | `job_run`, `jobs` schedule cols, indexes, misfire policy, V13 ONCE |
| ShedLock | `config/ShedLockConfig.java`, `V3__shedlock.sql` | `jobPoll`, `retryPoll` locks |
| Frontend | `lib/cron.ts`, `pages/JobForm.tsx`, `Jobs.tsx`, `JobDetail.tsx`, `lib/api/resources.ts`, `types.ts` | cron/once config, preview, filters, detail |

---

## Requirement-by-requirement findings

### Phase 1 — Scheduling model — PARTIAL
- Exists: `scheduleType` (`CRON`/`ONCE`), `scheduleExpression`, `runAt` (UTC), `timezone`, `lastSlotAt`, `nextRunAt`, `status` (enabled = ACTIVE), `createdAt`/`updatedAt`, `misfirePolicy`.
- **Missing: `INTERVAL` schedule type and interval value/unit columns.** `ScheduleType` has only two values; V13 `chk_jobs_schedule_type` / `chk_jobs_schedule_shape` allow only CRON/ONCE.
- `nextRunAt` is not populated at creation for CRON; only written by `SchedulingService` on poll.

### Phase 2 — Cron scheduling — PARTIAL
- COMPLETE: Spring `CronExpression` (6-field Spring cron, **seconds supported**, e.g. `0 */5 * * * *`); validation in `JobService.validateCron` and parser; next slot in `OccurrenceKeyGenerator.nextSlot`; wall-clock zone math; DST gap shifts forward (`ZonedDateTime.ofLocal`), overlap keeps earlier offset and wall-clock key makes it fire once; persisted cursor (`last_slot_at`) and `next_run_at`; duplicate prevention via `UNIQUE(job_id, occurrence_key)` + PESSIMISTIC_WRITE lock.
- **BROKEN gate:** `JobScheduler.processJob` calls `ScheduleEvaluator.isDue(job)` before `ensureDueRun` in **all** modes. `ScheduleEvaluator.isDue` uses `LocalDateTime.now()` (server-local), compares cron wall clock in server zone, and uses `lastExecutedAt`/`createdAt` (not `lastSlotAt`/`nextRunAt`). For non-UTC job timezones this can skip valid slots or fire at the wrong wall time. Durable path must not be gated by server-local evaluation.
- **MISSING recalc on update:** `JobService.updateJob` updates `scheduleExpression` but never recalculates `nextRunAt` or resets `lastSlotAt` / bumps `scheduleGeneration`. Stale `nextRunAt` can suppress a newly due schedule.

### Phase 3 — One-time scheduling — COMPLETE (with timezone UX gap)
- `JobService.createJob` resolves ONCE `runAt` (UTC Instant; rejects past/ambiguous; delay >= 0; max 1s skew), persists `run_at` and a single `JobRun` (`occurrenceKey="once"`, `nextAttemptAt=runAt`, QUEUED) in the same transaction. `RetryPoller` picks it up when due; `DueRunDispatcher` claims/fences; completion marks ONCE job `COMPLETED`/`FAILED` (no re-fire). Restart-safe (DB-backed). Duplicate prevention via single run + unique key.
- **GAP (frontend):** `JobForm` converts the datetime-local input using `new Date(runAtLocal).toISOString()` — browser-local, ignoring the selected job timezone. Warning text claims "treats this as UTC", which is incorrect. Phase 5 requires interpreting local time in the job timezone and converting to UTC.

### Phase 4 — Interval scheduling — MISSING
- No `INTERVAL` type, no interval value/unit fields/DTOs, no next-slot calculation, no UI. Must be added additively and documented (fixed-rate anchored on previous scheduled occurrence, not completion).

### Phase 5 — Timezone handling — PARTIAL
- COMPLETE: IANA `timezone` stored on jobs (V2/V6), `ZoneId` parsing, cron next-slot computed in the job zone, DST gap/overlap policy implemented and unit-tested (`OccurrenceKeyGeneratorTest`). `OccurrenceKeyGenerator.zoneOf` falls back to UTC for invalid values (creation rejects invalid zones).
- GAPS: ONCE local-time → UTC uses browser zone (see Phase 3); `ScheduleEvaluator.isDue` uses server-local; UI displays schedule times in UTC rather than the job timezone (`fmtTime` always UTC).

### Phase 6 — Due-job detection & dispatch — PARTIAL
- COMPLETE: bounded paging (`200`/page, max 5 pages/tick), `PESSIMISTIC_WRITE` job-row lock in `ensureDueRun`, transactional cursor advance + run creation, `JobRun`/`JobAttempt` model (occurrence ≠ attempt), dispatch via `RetryPoller` → `DueRunDispatcher` (claim/fence), status checks (non-ACTIVE deferred in dispatcher).
- GAPS: `JobScheduler` loads **all** ACTIVE jobs each tick via `findByStatus` instead of selecting due candidates by `next_run_at` (the V4 index `idx_jobs_next_run` exists but is unused); no due-candidate repository query; logs are verbose per tick (`"Scheduler started..."`, active count) without structured cycle summary (due found/created/skipped/errors).

### Phase 7 — Missed-execution handling — MOSTLY COMPLETE
- `SchedulingService` implements `SKIP`, `LATEST_ONLY`, `CATCH_UP` with `misfire_threshold_seconds` and bounded `max_catchup_slots` (500); per-job `misfirePolicy` overrides global `scheduler.misfire-policy` (default `LATEST_ONLY`). Cursor advances even when skipping; skipped count logged + metric. Default is safe.
- GAPS vs Feature 3 wording: requirement names the single-catch-up policy `RUN_ONCE`; existing name is `LATEST_ONLY` (same semantics). Add `RUN_ONCE` as accepted alias (backward-compatible) and align docs/UI. Add **maximum missed-execution age** bound (currently only count cap) to prevent very old slots materializing under CATCH_UP. Misfire policy values are not validated in Java DTO/service (relies on DB CHECK → 409/500 instead of clean 400).

### Phase 8 — Multiple scheduler instances — COMPLETE (verification limited)
- ShedLock `jobPoll` (`lockAtMostFor=50s`, `lockAtLeastFor=5s`) and `retryPoll`; ShedLock is **not** the only guard: `ensureDueRun` takes `PESSIMISTIC_WRITE` on the job row, advances the cursor, and `job_run` has `UNIQUE(job_id, occurrence_key)`; claims take row locks + fencing. Lock provider uses DB time; V3 table exists.
- Verification: unit tests cover lock-contention skip on `ensureDueRun`; `RunClaimConcurrencyIT` exists but requires Docker (`-Dci.it=true`) and was not executed here → concurrency integration is `UNVERIFIED` at runtime. No dedicated scheduler-duplicate concurrency IT for cron slots yet (can add one, gated same way).

### Phase 9 — Schedule update, pause, resume — PARTIAL
- Pause: `pauseJob` sets `PAUSED`; scheduler only selects `ACTIVE`; dispatcher defers non-ACTIVE queued runs. Correct.
- Resume: `resumeJob` sets `ACTIVE` unconditionally (even COMPLETED/FAILED). Does not recalculate `nextRunAt`/cursor. Missed-pause behavior is implicit.
- Update: validates cron/timezone, ONCE shape immutable, optimistic version, payload version bump. **Does not recalc `nextRunAt`/cursor/scheduleGeneration** when cron or timezone changes; does not support interval fields.

### Phase 10 — Backend APIs — PARTIAL
- Existing: CRUD `/jobs` including schedule config + `nextRunAt`/`lastExecutedAt`/status in `JobResponse`; create/update validation; auth/admin gating.
- MISSING: schedule preview endpoint, cron validation endpoint (currently only implicit via create/update), explicit schedule info endpoint (can be added as `/jobs/{id}/schedule`).

### Phase 11 — Frontend scheduling experience — PARTIAL
- Existing: JobForm supports CRON (with `CronPreview` using `cron-parser` in the selected timezone, `validateCron`), ONCE (delay or datetime-local), timezone select (limited list), inline Zod errors, loading/error/toast states; edit loads existing values; JobDetail shows schedule expression/timezone/next/last run; Jobs shows schedule type/next/last.
- GAPS: no INTERVAL config/display; ONCE local-time conversion ignores job timezone; edit does not support interval; edit disables schedule type (intended); timezone list small (missing Asia/Tokyo etc.); schedule preview is client-only (no backend preview endpoint used); JobDetail does not show interval or "previous scheduled occurrence" (`lastSlotAt`) explicitly.

### Phase 12—15 — Testing/performance/docs/verification — PARTIAL
- Existing scheduler unit tests: `ScheduleEvaluatorTest`, `OccurrenceKeyGeneratorTest` (DST gap/overlap/zone), `SchedulingServiceTest` (misfire, overlap, lock contention), `JobSchedulerTest`, `DueRunDispatcherTest`, `JobServiceSchedulingTest`; frontend `cron.test.ts`.
- Missing: interval tests, more cron calendar tests (leap year/month boundaries/weekly/monthly), due-detection query tests, schedule-recalc tests, preview API tests, interval/timezone frontend tests. Integration/concurrency ITs require Docker (unavailable here → `UNVERIFIED`). Performance gap: due-candidate query/index usage. Docs not yet updated for Feature 3.

---

## Summary

| Area | Status | Action |
|---|---|---|
| Scheduling model | PARTIAL | Add INTERVAL columns/enum/DTOs; persist `nextRunAt` at creation |
| Cron | PARTIAL | Fix server-local gate; recalc on schedule/timezone update; add calendar tests |
| One-time | COMPLETE + UX gap | Frontend timezone-aware local→UTC conversion |
| Interval | **MISSING** | Full additive implementation (DB, engine, API, UI, tests) |
| Timezone/DST | PARTIAL | Backend policies already unit-tested; fix gate + ONCE conversion + display in job zone |
| Due detection/dispatch | PARTIAL | Add due-candidate query using `next_run_at`; cycle logging/metrics |
| Missed executions | MOSTLY | Add `RUN_ONCE` alias, max missed-age bound, clean validation 400 |
| Multi-instance | COMPLETE | Keep ShedLock + DB row lock + UNIQUE; add gated concurrency IT; runtime unverified |
| Update/pause/resume | PARTIAL | Recalculate cursor/nextRunAt on update/resume; reject terminal resume; support interval edits |
| APIs | PARTIAL | Add `/jobs/schedule/preview`, `/jobs/{id}/schedule`; validation |
| Frontend | PARTIAL | Add INTERVAL UI, tz-aware ONCE, backend preview, detail/display updates |
| Tests | PARTIAL | Add interval/cron calendar/recalc/preview/zone tests; ITs gated (Docker unavailable) |
| Performance | PARTIAL | Due query + index; bounded batching already present; structured logs |
| Docs | MISSING | `FEATURE_3_IMPLEMENTATION_REPORT.md` + update architecture/API/testing/setup docs |
