# Feature 2 — Complete Job Management System: Phase 0 Audit

Scope: the 14 Feature 2 job-management requirements, audited against the **existing** backend and frontend code on `develop`. No code was changed in this phase. Classifications: `COMPLETE`, `PARTIAL`, `BROKEN`, `MISSING`, `UNVERIFIED`.

Environment note: Docker/Testcontainers are unavailable in the audit environment, so live HTTP/DB/E2E behaviour is `UNVERIFIED` at runtime; classifications below are based on source contracts.

---

## 1. Create job — COMPLETE

- Backend: `POST /jobs` → `JobController.createJob` (201), `JobService.createJob` builds `Job`, validates cron (`CronExpression`), timezone (`ZoneId`), resolves `scheduleType` (CRON/ONCE), rejects `runAt`/`delay` on CRON, rejects past `runAt` (>1s skew) and negative `delay`, persists ONCE single run in the same transaction. `CreateJobRequest` has bean-validation on name/type/status/maxRetries/etc.
- Frontend: `frontend/src/pages/JobForm.tsx` (`mode="new"`) — Zod + react-hook-form, fields for type, schedule type, cron with live `CronPreview`, ONCE delay/at, timezone, retries, timeout, payload, misfire policy, overlap. Route `/jobs/new` is `AdminOnly`.
- Evidence: `JobController.java:31-51`, `JobService.java:159-230`, `JobForm.tsx:15-52,121-149,161-283`, `app-router.tsx:56`.

## 2. View jobs — COMPLETE

- Backend: `GET /jobs` → server-paginated `PaginatedResponse<JobResponse>` (page/size caps: size 1..100).
- Frontend: `frontend/src/pages/Jobs.tsx` table (name, schedule type, status/publicStatus, schedule, TZ, next run, last run, actions), empty/loading/error states, `Pagination`. `jobsApi.list` wired.
- Evidence: `JobController.java:73-97`, `JobService.java:48-86`, `Jobs.tsx:29-38,111-176`, `resources.ts:41-42`.

## 3. Search jobs — COMPLETE

- Backend: `search` param → case-insensitive `LIKE` on `name` with `%`/`_` escaped (`needle.replace("%", "\\%")`), trimmed, null-safe.
- Frontend: debounced (350 ms) search input `q` → `debounced` → `search`; active-filter chip + Clear.
- Evidence: `JobService.java:54,60-61`, `Jobs.tsx:16-17,24-27,82,101-109`.

## 4. Filter jobs — PARTIAL (live bug)

Backend supports `status`, `type` (JobType: API/SCRIPT/DATABASE), `scheduleType` (CRON/ONCE), `publicStatus` (normalized via `StatusMapper.jobStatusesFor`).
Frontend `Jobs.tsx` exposes `status` (JobStatus) and `publicStatus`, **and a "Schedule type" select whose state is named `type` with values `CRON`/`ONCE`**. That value is sent as query param **`type`**, which Spring binds to `JobType` (API/SCRIPT/DATABASE). Sending `CRON`/`ONCE` for `type` is an enum conversion failure → **HTTP 400** (or, depending on handling, a failed list query).

- Root cause: `Jobs.tsx:20,96-100,125-138` uses `type` for the schedule type; `resources.ts:32-39` (`JobFilters`) has `type` but no `scheduleType`; backend expects `scheduleType` for CRON/ONCE (`JobController.java:76,79`, `JobService.java:49-50,58-59`).
- Also missing in UI: JobType filter (API/SCRIPT/DATABASE), even though backend supports it.
- Evidence: `resources.ts:32-50`, `Jobs.tsx:18-20,30-37`, `JobController.java:73-83`.

## 5. Sort jobs — PARTIAL (backend only)

- Backend: allow-listed `sort` (`id,name,status,type,scheduleType,createdAt,updatedAt,nextRunAt,lastExecutedAt`, unknown → `id`) and `direction` (ASC default), tie-broken by `id`.
- Frontend: **no sort controls**; `JobFilters`/`Jobs.tsx` never send `sort`/`direction`.
- Evidence: `JobService.java:72-80`, `JobController.java:82-83`, `resources.ts:32-50`, `Jobs.tsx` (no sort UI).

## 6. View job details — COMPLETE

- Backend: `GET /jobs/{id}` → `JobResponse` (404 if missing).
- Frontend: `frontend/src/pages/JobDetail.tsx` — Overview (schedule, TZ, retries, overlap, timeout, payload version, last executed, created/updated, next run), Configuration (description, payload), Runs tab, Execution history tab; badges, loading/error.
- Evidence: `JobController.java:99-114`, `JobService.java:87-97`, `JobDetail.tsx:22-31,56-151`, route `app-router.tsx:57`.

## 7. Edit job — COMPLETE (schedule shape intentionally immutable)

- Backend: `PUT /jobs/{id}` → `JobService.updateJob`: timezone/cron validation, ONCE cannot get a cron expression (create new job), optimistic lock on `version` → 409 (`ConflictException`), payload change bumps `payloadVersion`, all fields updated, audit.
- Frontend: `JobForm.tsx` edit mode loads `jobsApi.get`, prefills, sends `version: existing.data.version` so stale edits get a 409; route `/jobs/:jobId/edit` `AdminOnly`; job-detail Edit link.
- Note: `UpdateJobRequest` intentionally has no `scheduleType`/`runAt`/`delay`; schedule type select is disabled in edit. This matches the backend "schedule shape immutable after creation" rule.
- Evidence: `JobController.java:53-69`, `JobService.java:314-382`, `JobForm.tsx:66-70,107-119,195-200`, `app-router.tsx:58`.

## 8. Pause job — COMPLETE

- Backend: `PATCH /jobs/{id}/pause` → sets `PAUSED`, audit.
- Frontend: pause mutation in `JobDetail.tsx:33-40` (header button) and in `Jobs.tsx:53-61` (list action). Disabled/mutates based on status.
- Evidence: `JobController.java:132-147`, `JobService.java:121-135`, `resources.ts:47`.

## 9. Resume job — COMPLETE

- Backend: `PATCH /jobs/{id}/resume` → sets `ACTIVE`, audit.
- Frontend: resume mutation in `JobDetail.tsx:33-40` and `Jobs.tsx:53-61`.
- Evidence: `JobController.java:149-164`, `JobService.java:137-151`, `resources.ts:48`.

## 10. Manual trigger — COMPLETE

- Backend: `POST /runs/jobs/{jobId}/execute` → `RunOpsService.triggerManual`: requires job `ACTIVE` (else `IllegalArgumentException`), optional `payloadOverride`, idempotent via `Idempotency-Key` header (returns existing run with 200 vs 201), creates QUEUED run with unique `manual:<uuid>` occurrence key, audit. Repeat race handled via `DataIntegrityViolationException`.
- Frontend: `runsApi.trigger` (`resources.ts:56-61`); `JobDetail.tsx:46-50,67-68` "Trigger now" button (generates `ui-<timestamp>` idempotency key) navigates to the created run.
- Evidence: `RunController.java:37-58`, `RunOpsService.java:56-98`, `OccurrenceKeyGenerator.java:84-85`, `JobDetail.tsx:46-50`.

## 11. Cancel job / run — COMPLETE

- Backend: `POST /jobs/{id}/cancel` → pauses job, durably `CANCELLED` all QUEUED runs, sets `cancelRequested` on RUNNING runs, audit; terminal COMPLETED/FAILED jobs rejected with `IllegalStateException` → **409** (Feature 1 fix in controller). `POST /runs/{id}/cancel` for run-level cancel with `sideEffectMayContinue` honesty flag.
- Frontend: `jobsApi.cancel` (`resources.ts:49`) returns `CancelJobResult`; `Jobs.tsx:63-70,160-167` Cancel button (hidden for COMPLETED/FAILED) with toast counts; run cancel via `runsApi.cancel` (used in run UI). Backend 409 surfaces as toast via `toApiError`.
- Evidence: `JobController.java:170-195`, `JobService.java:279-312`, `RunController.java:94-107`, `RunOpsService.java:117+`, `types.ts:179-188`.

## 12. Delete job — COMPLETE (detail) / PARTIAL (list dead code)

- Backend: `DELETE /jobs/{id}` → `JobService.deleteJob` blocks delete with 409 (`IllegalStateException`) when `JobExecution` or `JobRun` history exists; otherwise deletes + audit.
- Frontend: `JobDetail.tsx:41-45,69-71,144-150` — Delete button + `ConfirmDialog` wired and working (navigates to `/jobs` on success, toast on 409). `Jobs.tsx:22,40-51,178-186` defines `del`/`pendingDelete`/`ConfirmDialog` **but there is no Delete button in the list actions** to set `pendingDelete` (dead code; delete only reachable from detail). Backend `conflict` exposed via error toast.
- Evidence: `JobController.java:116-130`, `JobService.java:99-119`, `JobDetail.tsx:41-45,69-71,144-150`, `Jobs.tsx:22,40-51,141-171,178-186`.

## 13. View execution status — COMPLETE

- Backend: `GET /runs` (server-paginated, filters `status`, `publicStatus`, `jobId`, `workerId`, `from`, `to`), `GET /runs/{id}`, `GET /runs/{id}/attempts`, `GET /runs/attempts`, plus legacy `GET /executions/job/{id}`. `PublicStatus` normalization in `StatusMapper.toPublic`.
- Frontend: `JobDetail.tsx` Runs tab (live `JobRun` rows with status badge, attempts x/y) + Execution history tab (paginated legacy executions); `Runs.tsx` page reads `jobId` from search params (deep link `/runs?jobId=<id>` from Jobs list and `RunDetail` page). `JobRun.publicStatus` surfaced via `Badge`.
- Evidence: `RunController.java:109-163`, `JobDetail.tsx:107-143`, `Jobs.tsx:170`, `Runs.tsx:12-42`.

## 14. Refresh persistence — COMPLETE (data) / note (auth token)

- All job/run/attempt data is persisted in PostgreSQL via JPA repositories (no in-memory stores or timers for durable state). `jobsApi`/`runsApi` refetch on mount via React Query; deep-linked URLs (`/jobs/:jobId`, `/runs/:runId`, `/runs?jobId=`) survive a browser refresh.
- Note: the auth session token is held in memory only (`client.ts:10`), so a hard refresh logs the user out and requires re-login (by design; not a Feature 2 job-data issue). The persisted job list/detail are re-fetched after login.
- Evidence: `Job.java`, `JobRepository.java`, `JobRunRepository.java`, `client.ts:6-11`, `resources.ts`.

---

## Summary table

| # | Requirement | Status | Key gap / note |
|---|---|---|---|
| 1 | Create job | COMPLETE | — |
| 2 | View jobs | COMPLETE | — |
| 3 | Search jobs | COMPLETE | — |
| 4 | Filter jobs | **PARTIAL/BROKEN** | Jobs "Schedule type" sends `type=CRON\|ONCE` (backend `type` is JobType → 400); should send `scheduleType`; JobType filter missing in UI |
| 5 | Sort jobs | **PARTIAL** | Backend supports `sort`+`direction`; no frontend sort controls or params |
| 6 | View details | COMPLETE | — |
| 7 | Edit job | COMPLETE | Schedule shape immutable by design |
| 8 | Pause | COMPLETE | — |
| 9 | Resume | COMPLETE | — |
| 10 | Manual trigger | COMPLETE | — |
| 11 | Cancel job/run | COMPLETE | — |
| 12 | Delete job | COMPLETE (detail) / PARTIAL (list) | List delete mutation + dialog are dead code; no Delete button in list actions |
| 13 | View execution status | COMPLETE | — |
| 14 | Refresh persistence | COMPLETE | Data persists; auth token in-memory (by design) |

## Feature 2 work required (minimal, no redesign)

1. **Fix filter contract (Requirement 4)**: add `scheduleType`/`sort` to `JobFilters` and `jobsApi.list`; in `Jobs.tsx` send the schedule select as `scheduleType`, and add a separate `type` (API/SCRIPT/DATABASE) filter.
2. **Add sort UI (Requirement 5)**: expose allow-listed sort field + direction on `Jobs.tsx` and pass `sort`/`direction` to `jobsApi.list`.
3. **Fix list delete (Requirement 12)**: add a Delete action (permission-gated, hidden/disabled where terminal/history rules apply; rely on backend 409 handling) or remove dead code — prefer wiring the existing confirm dialog.
4. **Tests**: add frontend unit tests for Jobs filter/sort/delete and JobForm/JobDetail (currently no job-management UI tests). Add/extend backend tests for list `scheduleType` filter and sort allow-list (existing `JobControllerTest`/`JobServiceTest` — verify coverage).
5. **Verification**: run frontend `npm test`/`lint`/`build` and backend `./mvnw test` (note Docker/Testcontainers unavailable → integration/E2E remain `UNVERIFIED`, must be reported honestly).
