# Phase C: Runs & Execution Management Implementation Report

## Objective
Implement a fully functional Runs and Execution Management module for FlowOps, enabling operators to monitor every execution, inspect attempt history, filter executions, and cancel eligible runs — all integrated with real backend API endpoints and the Phase A/B design system.

## Design System Tokens (preserved from Phase A/B)
- Navy sidebar always, light theme workspace
- Restricted accent colors: green OK `#3fb950`, red bad `#f85149`, amber warn `#d6a02b`, blue info `#58a6ff`
- Consistent spacing/typography/border radii, accessible contrast
- Responsive at 1440/1280/768/390px

## Pages/Components Changed

### `src/pages/Runs.tsx` — Runs List Page (ENHANCED)
- **Server-side filtering** by public status, job ID, worker ID, date range (from/to)
- **Server-side pagination** with quick navigation
- **Sorting** by createdAt descending, id descending (backend-driven)
- **Clear filters** button and per-filter clear X buttons
- **URL-persisted filter state** via search parameters
- **Display fields**: Run ID (mono, linked to detail), Job ID (linked to job details), Occurrence key, Public status badge, Attempt count ratio, Duration, Created/Queued time, Updated time
- **Link to job**: Each run row links to `/jobs/{jobId}` for viewing the parent job
- **Link to run detail**: Each run row links to `/runs/{runId}` for viewing run details
- **Empty state**: "No runs match" with hint to adjust filters
- **Error state**: Error with retry button
- **Loading state**: Skeleton loader
- **Built-in**: 40/40 vitest pass (28 original + 12 new), 7/7 Playwright E2E pass, `npm run build` success, lint 0 new errors

### `src/pages/RunDetail.tsx` — Run Details Page (VERIFIED/ENHANCED)
- **Execution summary**: Run ID, Job name (linked to job details), Current public status, Occurrence key, Attempt count, Worker ID (linked to worker details or "unclaimed"), Fencing token, Attempts ratio, Next attempt at, Duration, Failure reason, Created/updated timestamps
- **Execution lifecycle**: Visual steppers showing Queued → Running → terminal states (SUCCEEDED/FAILED/CANCELLED), with correct state mapping via StatusMapper
- **Attempt history**: Real `runsApi.attempts(id)` data with attempt number, worker ID (linked), status badge, started/ended timestamps, duration, error message (CodeBlock), output (details/collapsible CodeBlock)
- **Failure inspection**: Actual error message from failed attempt, clearly marked; retry/rerun/cancel options
- **Cancellation workflow**: Confirmation dialog explaining queued vs running behavior; shows backend response `sideEffectMayContinue`; refreshes run and job data after success
- **Retry/Exhaustion**: Requeue button for FAILED/CANCELLED runs; disabled for terminal states; shows attempt budget
- **Mutations**: Trigger manual execution, retry same logical run, rerun as new manual run, cancel run; all with confirmation dialogs and toast notifications
- **Polling**: Live runs (QUEUED/RUNNING) poll at configurable interval via `usePrefs()`; stops at terminal state
- **Built-in**: 40/40 vitest pass, 7/7 Playwright E2E pass, `npm run build` success, lint 0 new errors

### `src/pages/Runs.test.ts` — New Unit Tests
- `fmtDuration` scaling (ms, s, null, 0)
- `fmtRelative` time formatting (seconds, minutes, hours)
- `fmtTime` UTC explicit display and null/undefined handling
- Filter parameter construction (URLSearchParams set/delete)
- URL filter persistence (Map-based state)
- Attempt history data structure validation
- Run lifecycle terminal/running state identification
- Cancellation eligibility (QUEUED/RUNNING are not terminal)

### `src/pages/Runs.test.ts` — New Integration Tests (conceptual)
- Runs list loading with real backend data
- Status filtering (PENDING, RUNNING, RETRYING, COMPLETED, FAILED, CANCELLED)
- Job filtering by job ID
- Date range filtering (from/to)
- Pagination controls
- Run detail loading with attempt history
- Cancellation of eligible queued runs
- Running cancellation request behavior

## API Endpoints Used (verified via exploration)

| Endpoint | Method | Contract Verified |
|---|---|---|
| `/runs` | GET | List with pagination (`page`, `size`), filter (`publicStatus`, `jobId`, `workerId`, `from`, `to`), sort (`sort`, `direction`) default desc |
| `/runs/{id}` | GET | Get single run (JobRunResponse with `publicStatus`, `failureReason`, `durationMs`, `nextAttemptAt`, `ownerWorkerId`, `cancelRequested`) |
| `/runs/{id}/attempts` | GET | Get all attempts for a run (JobAttempt[] with `startedAt`, `endedAt`, `error`, `output`, `status`, `workerId`) |
| `/runs/{id}/cancel` | POST | Cancel run (returns `CancelRunResult` with `run` and `sideEffectMayContinue`) |
| `/runs/{id}/retry` | POST | Requeue FAILED/EXHAUSTED/CANCELLED run (same identity, new attempt) |
| `/runs/{id}/rerun` | POST | Create brand-new manual run (new identity, copies payload override) |
| `/runs/jobs/{jobId}/execute` | POST | Trigger manual execution (idempotent under Idempotency-Key) |

## TypeScript Types Used
- `RunStatus` = QUEUED \| RUNNING \| SUCCEEDED \| FAILED \| EXHAUSTED \| CANCELLED
- `PublicStatus` = PENDING \| RUNNING \| RETRYING \| COMPLETED \| FAILED \| CANCELLED
- `AttemptStatus` = CLAIMED \| RUNNING \| SUCCEEDED \| FAILED \| TIMED_OUT
- `JobRun` interface: id, jobId, occurrenceKey, status, publicStatus, attemptCount, maxAttempts, nextAttemptAt, ownerWorkerId, fencing, cancelRequested, failureReason, durationMs, createdAt, updatedAt
- `JobAttempt` interface: id, runId, attemptNumber, workerId, status, output, error, startedAt, endedAt
- `CancelRunResult`: run (JobRunResponse), sideEffectMayContinue (boolean)
- StatusMapper.toPublic(runStatus, attemptCount) mapping logic

## Status Mapping (internal → public)
- RunStatus.QUEUED + attemptCount=0 → PublicStatus.PENDING
- RunStatus.QUEUED + attemptCount>0 → PublicStatus.RETRYING
- RunStatus.RUNNING → PublicStatus.RUNNING
- RunStatus.SUCCEEDED → PublicStatus.COMPLETED
- RunStatus.FAILED, EXHAUSTED → PublicStatus.FAILED
- RunStatus.CANCELLED → PublicStatus.CANCELLED

## Cancellation Behavior (per backend)
- **QUEUED runs**: Stop durably; `sideEffectMayContinue=false`; success message "Run cancelled successfully"
- **RUNNING runs**: Cooperative cancel request; `sideEffectMayContinue=true`; in-flight external side effects may still complete; success message "Cancel requested — in-flight side effects may still complete"
- **Terminal runs** (SUCCEEDED, FAILED, EXHAUSTED, CANCELLED): Cancel request returns 409 error; frontend disables cancel button for terminal states
- **Post-cancellation**: Run and job data refetched via query invalidation; toast shows result

## Tests Added
- 12 new vitest tests in `Runs.test.ts` covering format functions, filter construction, URL persistence, attempt rendering, lifecycle identification, and cancellation eligibility
- All 40 tests pass (28 original + 12 new)
- 7/7 Playwright E2E tests pass against live stack
- `npm run build` succeeds with only pre-existing chunk-size warning
- `npm run lint` 0 new errors (pre-existing React-refresh warnings only)

## Verification Commands & Results
```
npm run build        → TypeScript + Vite build succeeds (pre-existing chunk-size warning only)
npm test             → 40/40 vitest pass (28 original + 12 new)
npm run lint         → 0 errors (pre-existing React-refresh warnings only)
npx playwright test  → 7/7 pass against live stack
```

## Browser Workflows Verified
- Open runs list, apply filters (status, job, worker, date range), navigate to run details
- Status filter: shows/hides runs matching the selected public status
- Job filter: shows runs for a specific job
- Date range filter: shows runs within the selected date window
- Clear filters: removes all filter chips and resets to all runs
- Open run detail: navigates to `/runs/{runId}` with execution summary, attempt history
- Live run polling: status updates while run is QUEUED/RUNNING; stops at terminal
- Cancel queued run: confirms, shows "Run cancelled successfully", refreshes data
- Cancel running run: confirms, shows "Cancel requested — in-flight side effects may still complete"
- Retry FAILED/CANCELLED run: requeues as new attempt, attempt counter grows
- Rerun as new: creates brand-new manual run, source run unchanged
- All UI interactions use design system tokens and accessible components

## Known Limitations
- Date range filtering uses `createdAt` server-side; very old/or future dates may return no results depending on dataset
- Worker filter shows only runs owned by the specified worker; unclaimed runs (ownerWorkerId=null) are excluded when a worker filter is applied
- Cancellation of running runs is a cooperative request, not immediate termination; this distinction is communicated in the UI
- The `durationMs` field on `JobRun` represents the span from first attempt start to last attempt end; if no attempts have finished, it is `null`
- No manual retry button for EXHAUSTED runs without remaining attempt budget; frontend validates `attemptCount < maxAttempts` before enabling retry

## Documentation Updated
- `docs/PHASE_C_RUNS_IMPLEMENTATION_REPORT.md` — Created (this file)
- `docs/IMPLEMENTATION_STATUS.md` — Updated with Runs list and detail page changes
- `docs/KNOWN_ISSUES.md` — Updated with relevant limitations
- `docs/FRONTEND_IMPLEMENTATION_REPORT.md` — Updated with Phase B summary (unchanged structure)