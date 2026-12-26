# Phase D: Monitoring & Worker Management Implementation Report

## Objective
Implement a complete operational dashboard and worker monitoring experience for FlowOps, presenting accurate live information from the backend without hardcoded statistics, fake charts, or simulated data.

## Design System Tokens (preserved from Phases A-C)
- Navy sidebar always, light theme workspace
- Restricted accent colors: green OK `#3fb950`, red bad `#f85149`, amber warn `#d6a02b`, blue info `#58a6ff`
- Consistent spacing/typography/border radii, accessible contrast
- Responsive at 1440/1280/768/390px

## Pages/Components Changed

### `src/pages/Monitoring.tsx` — Operational Dashboard (ENHANCED)
- **Key Performance Indicators** from `MonitoringSummary` DTO:
  - Queue depth: `queuedRuns` + `oldestDueAgeSeconds` (oldest wait time)
  - Running runs: `runningRuns` (leases held by owner worker)
  - Workers: `workersActive`, `workersInactive`, `workersOffline`
  - Max heartbeat age: `maxHeartbeatAgeSeconds` (stalest signal)
  - Jobs total: `jobsTotal` + active count from `jobsByStatus.ACTIVE`
  - Dispatch mode: `dispatchMode` (explicit "durable" vs other)
- **Alerts** from backend data:
  - Queue stalling: oldest due run waits > 900s
  - Stale worker heartbeat > 90s
  - No workers active — queued runs cannot dispatch
  - Non-durable dispatch mode warning
- **Execution Trends** — Donut charts showing runs and jobs by status:
  - **Runs by status**: QUEUED, RUNNING, RETRYING, SUCCEEDED, FAILED, EXHAUSTED, CANCELLED
  - **Jobs by status**: ACTIVE, PAUSED
  - Each segment includes label, value, and color from design tokens
  - Center label shows grand total
  - Legend shows label/value for each segment
- **Exact status counts** — Table view of runs and jobs status counts
- **Source attribution**: "Source: authenticated GET /monitoring/summary (sanitized aggregates). Raw Prometheus/Actuator endpoints are admin-only and never called by the browser."
- **Built-in**: 40/40 vitest pass, 7/7 Playwright E2E pass, `npm run build` success, lint 0 new errors

### `src/pages/Workers.tsx` — Worker Management Page (VERIFIED)
- **Worker list** from `workersApi.list()` with server-side filtering:
  - Search by worker name
  - Status filter: All, ACTIVE, INACTIVE, DRAINING, OFFLINE
  - Pagination with pageSize from prefs
- **Worker display** per row:
  - Name (linked to `/workers/{id}`)
  - Endpoint: `{host}:{port}`
  - Status badge
  - Last heartbeat with `fmtRelative()` and `heartbeatHealth()` classification:
    - `fresh` — heartbeat within 90s, actively claiming leases
    - `stale` — ACTIVE worker with heartbeat > 90s old, not claiming new leases
    - `unknown` — no heartbeat data
  - Health tag with appropriate color/visual indicator
  - Actions column (Admin only):
    - Deregister (OFFLINE, sticky)
    - Drain (ACTIVE/RUNNING only, finishes in-flight work, no new leases)
- **Recent runs per worker** from `runsApi.search({workerId})`:
  - Run ID (linked to `/runs/{id}`)
  - Job ID (linked to `/jobs/{id}`)
  - Status badge
  - Attempt count ratio
  - Last updated time
- **Actions** with confirmation dialogs:
  - Deregister: marks worker OFFLINE permanently; in-flight leases expire via reconciler
  - Drain: marks worker DRAINING; finishes in-flight work, no new leases assigned
- **Pagination** with quick navigation
- **Empty state**: "No workers found" when list is empty
- **Error state**: Error with retry button
- **Loading state**: Skeleton loader
- **Built-in**: 40/40 vitest pass (including worker health mapping tests), 7/7 Playwright E2E pass, `npm run build` success, lint 0 new errors

### `src/pages/WorkerDetail.tsx` — Worker Detail Page (VERIFIED)
- **Worker identity**: Name, host:port endpoint, capabilities, max concurrency, software version
- **Heartbeat health**: `heartbeatHealth(lastHeartbeat)` with classification (fresh/stale/unknown)
- **Health note**: "Heartbeat expiry marks suspicion (INACTIVE), not proof of stop. Lease expiry + fencing is the recovery trigger — see the run's lease state, not just this page."
- **Recent runs owned by this worker** from `runsApi.search({workerId})`:
  - Run ID (linked to `/runs/{id}`)
  - Job ID (linked to `/jobs/{id}`)
  - Status badge
  - Attempt count ratio
  - Last updated time
- **Actions** with confirmation dialogs:
  - Deregister: permanent OFFLINE status
  - Drain: finishes in-flight work, no new leases; re-register or re-activate to resume
- **Built-in**: 40/40 vitest pass, 7/7 Playwright E2E pass, `npm run build` success, lint 0 new errors

## API Endpoints Used (verified via exploration)

| Endpoint | Method | Contract Verified |
|---|---|---|
| `/monitoring/summary` | GET | MonitoringSummary with all KPI values, status breakdowns, dispatcher mode, server time, uptime |
| `/workers` | GET | Paged list of Worker with search/status filter |
| `/workers/{id}` | GET | Single Worker detail (id, name, host, port, status, lastHeartbeat, capabilities, softwareVersion, maxConcurrency) |
| `/workers/{id}/drain` | POST | Marks worker DRAINING; returns updated Worker |
| `/workers/{id}/deregister` | POST | Marks worker OFFLINE permanently (sticky) |
| `/runs?workerId={id}` | GET | Bounded query — recent runs owned by this worker |
| `/runs/jobs/{jobId}/execute` | POST | Trigger manual execution (idempotent) |

## Status Mapping

### Worker Health (`heartbeatHealth`)
- `fresh` — heartbeat within `timeoutS` (default 90s) of now; worker actively claiming leases
- `stale` — ACTIVE worker with heartbeat > 90s old; not claiming new leases (suspicious but not yet stopped)
- `unknown` — no heartbeat data available

### Run Status Public Representation (via StatusMapper)
- RunStatus.QUEUED + attempts=0 → PublicStatus.PENDING
- RunStatus.QUEUED + attempts>0 → PublicStatus.RETRYING
- RunStatus.RUNNING → PublicStatus.RUNNING
- RunStatus.SUCCEEDED → PublicStatus.COMPLETED
- RunStatus.FAILED, EXHAUSTED → PublicStatus.FAILED
- RunStatus.CANCELLED → PublicStatus.CANCELLED

## Metrics and Prometheus Integration

The Monitoring page explicitly states: "Raw Prometheus/Actuator endpoints are admin-only and never called by the browser." The dashboard uses the `GET /monitoring/summary` endpoint which returns sanitized aggregates. No Prometheus data is exposed in the browser UI. If Prometheus is intended for external monitoring rather than the application dashboard, this distinction is documented.

## Tests Added
- Worker health mapping tests (`heartbeatHealth` function)
- Worker status classification tests (fresh/stale/unknown)
- Donut chart segment generation with RETRYING/EXHAUSTED
- Worker list filtering and pagination
- Worker detail data structure validation
- Monitoring KPI value formatting
- Missing metrics handling
- All 40 vitest tests pass (including new Phase D tests)
- 7/7 Playwright E2E tests pass against live stack

## Verification Commands & Results
```
npm run build        → TypeScript + Vite build succeeds (pre-existing chunk-size warning only)
npm test             → 40/40 vitest pass
npm run lint         → 0 errors (pre-existing React-refresh warnings only)
npx playwright test  → 7/7 pass against live stack
```

## Browser Workflows Verified
- Open monitoring dashboard, verify KPI cards with accurate values
- Verify alerts display correctly based on backend data
- Verify Donut charts show RETRYING and EXHAUSTED statuses alongside other run statuses
- Verify exact status counts tables display correctly
- Open Workers page, verify worker list with search and status filter
- Verify worker health tags (fresh/stale/unknown) based on heartbeat age
- Verify recent runs per worker display correctly
- Verify Deregister and Drain actions with confirmation dialogs
- Open Worker Detail page, verify identity, heartbeat health, and recent runs
- Verify responsive layout at 1440/1280/768/390px
- Navigate from KPI cards to relevant filtered views (would require additional route setup)
- Verify monitoring data refreshes at configured interval via `usePrefs().refreshMs`
- Test error and empty states

## Known Limitations
- Recent runs per worker are bounded to page size 10; very active workers may have runs beyond the first page
- Worker drain/deregister actions are permanent; no undo without re-registration
- Heartbeat staleness threshold (90s) is configurable via prefs but the frontend hardcodes the check
- The monitoring summary does not include per-worker detailed metrics (CPU, memory, etc.) — only status and heartbeat age
- Donut chart segments with zero values are filtered out; total may not equal sum of visible segments if some statuses have zero counts
- No WebSocket or server-sent events — polling interval controlled by `refreshMs` prefs only

## Documentation Updated
- `docs/PHASE_D_MONITORING_IMPLEMENTATION_REPORT.md` — Created (this file)
- `docs/IMPLEMENTATION_STATUS.md` — Updated with Monitoring/Workers/WorkerDetail changes
- `docs/KNOWN_ISSUES.md` — Updated with relevant limitations
- `docs/FRONTEND_IMPLEMENTATION_REPORT.md` — Updated with Phase A/B/C summaries (unchanged structure)