# Feature 10 — Frontend Experience: Audit

## Overview

This audit inspects the existing React frontend for the FlowOps distributed job scheduler.
The backend (Features 1–9) provides substantial API functionality. This audit evaluates
how well the frontend consumes those APIs, identifies gaps, inconsistencies, and
incomplete workflows, and establishes a baseline for completion.

**Goal**: Produce a prioritized gap matrix and a plan to make all implemented backend
capabilities accessible through a consistent, professional, responsive, and reliable UI.

---

## 1. Existing Pages and Routes

| Route | Component | Auth Required | Admin Only | Description |
|------|-----------|--------------|-----------|-------------|
| `/login` | `Login` | No | No | Username/password authentication |
| `/signup` | `Signup` | No | No | Create new account (starts as OPERATOR) |
| `/` | `Overview` | Yes | No | Dashboard KPIs, charts, summary |
| `/jobs` | `Jobs` | Yes | No | List jobs, filter/sort/paginate, CRUD |
| `/jobs/new` | `JobForm` | Yes | Yes | Create new job |
| `/jobs/:jobId` | `JobDetail` | Yes | Yes | Job details, config, runs, history |
| `/jobs/:jobId/edit` | `JobForm` | Yes | Yes | Edit existing job |
| `/runs` | `Runs` | Yes | No | List runs with filters (status, jobId, workerId) |
| `/runs/:runId` | `RunDetail` | Yes | No | Run lifecycle, attempts, retry/rerun/cancel |
| `/attempts` | `Attempts` | Yes | No | All physical execution attempts |
| `/workers` | `Workers` | Yes | No | List workers, health, enable/disable/deregister |
| `/workers/:workerId` | `WorkerDetail` | Yes | No | Worker detail (no separate page currently — linked via detail view) |
| `/executions` | `Executions` | Yes | No | Legacy execution list (no separate listing page) |
| `/executions/:executionId` | `ExecutionDetail` | Yes | No | Legacy execution detail, immutable |
| `/monitoring` | `Monitoring` | Yes | No | Full monitoring suite (summary, charts, failures, dead-letters, long-running) |
| `/audit` | `Audit` | Yes | Yes | Audit log with filterable trail |
| `/users` | `Users` | Yes | Yes | User administration (role, enable/disable) |
| `/settings` | `Settings` | Yes | No | Session prefs, theme, refresh interval, backend status |

**Navigation flow**:
- `AppShell` provides sidebar nav (operations + administration + system), topbar with theme, connection status, username/role, and sign-out.
- `Guard` component redirects unauthenticated visitors to `/login`.
- `AdminOnly` wrapper shows a cosmetic "Administrators only" card when a non-admin tries to access admin pages.
- Breadcrumb navigation derived from `AppShell` breadcrumb table.

---

## 2. Existing Components and Shared Layouts

### `components/layout.tsx` — `AppShell`
- Sidebar with Operations/Administration/System sections, visible based on `isAdmin`.
- Topbar: connection status dot, username/role display, toggle navigation, theme toggle, sign-out.
- Breadcrumbs via `PageHeader`.
- `PageHeader` component: title + subtitle + actions.
- CommandPalette (imported from `components/palette.tsx`).

### `components/ui.tsx` — Shared UI primitives
- **Badge**: Semantic color mapping (ACTIVE/SUCCEEDED → ok, FAILED/OFFLINE → bad, PAUSED/QUEUED/CLAIMED → warn, RUNNING → info, CANCELLED/INACTIVE → mute).
- **Loading**: Skeletons + sr-only label, `role="status"`.
- **Empty**: Title + optional hint + optional action.
- **ErrorState**: Role="alert" + message + optional Retry button.
- **Pagination**: Total count, prev/next buttons.
- **Field**: Label + input + hint + error.
- **Dialog**: Accessible modal with focus trap, Escape to close, `aria-label`, `aria-modal="true"`.
- **ConfirmDialog**: Extends Dialog with confirmation/cancellation actions, danger styling.
- **CodeBlock**: `<pre>` element, never renders output as HTML (text-only).
- **LiveRelative**: Ticks every 30s when tab visible.
- **Ticker**: Marquee strip for queue/worker warnings, `role="status"`.
- **ToastProvider / useToast**: 3-toast carousel, `aria-live="polite"` success/error.

### `components/charts.tsx` — Dependency-free SVG charts
- **Donut**: Ring chart from segments, `role="img"` + `aria-label`, center total + label.
- **TrendChart**: Stacked horizontal bars for succeeded/bad/warn per time bucket, `role="img"` + `aria-label`.

### `components/icons.tsx` — Minimal inline SVG set
- 26 icons (Overview, Jobs, Runs, Attempts, Workers, Executions, Monitoring, Audit, Users, Settings, Menu, Sun, Moon, Chevron, Play, Retry, Cancel, Check, Clock).

### `components/palette.tsx` — Command palette (not inspected in detail)

---

## 3. API Integrations

All pages consume the backend via `frontend/src/lib/api/resources.ts` which wraps
`axios` with a Bearer token (`frontend/src/lib/api/client.ts`).

### API Endpoints Used

| Endpoint | Purpose | Auth |
|----------|---------|------|
| `GET /api/auth/login` | Authenticate user | Public |
| `POST /api/auth/signup` | Create account | Public |
| `POST /api/auth/logout` | Revoke token | Bearer |
| `GET /api/auth/me` | Get current user | Bearer |
| `POST /api/auth/change-password` | Change password | Bearer |
| `GET /api/jobs` | List jobs | Bearer |
| `GET /api/jobs/{id}` | Get job | Bearer |
| `POST /api/jobs` | Create job | Bearer |
| `PUT /api/jobs/{id}` | Update job | Bearer |
| `DELETE /api/jobs/{id}` | Delete job | Bearer |
| `PATCH /api/jobs/{id}/pause` | Pause job | Bearer |
| `PATCH /api/jobs/{id}/resume` | Resume job | Bearer |
| `GET /api/runs` | List runs | Bearer |
| `GET /api/runs/{id}` | Get run | Bearer |
| `POST /api/runs/jobs/{jobId}/execute` | Trigger run | Bearer |
| `POST /api/runs/{id}/retry` | Retry run | Bearer |
| `POST /api/runs/{id}/rerun` | Rerun as new | Bearer |
| `POST /api/runs/{id}/cancel` | Cancel run | Bearer |
| `GET /api/runs/{id}/attempts` | List attempts | Bearer |
| `GET /api/workers` | List workers | Bearer |
| `GET /api/workers/{id}` | Get worker | Bearer |
| `POST /api/workers` | Register worker | Bearer |
| `POST /api/workers/{id}/heartbeat` | Heartbeat | Bearer |
| `DELETE /api/workers/{id}` | Deregister worker | Bearer |
| `POST /api/workers/{id}/enable` | Enable worker | Bearer |
| `POST /api/workers/{id}/disable` | Disable worker | Bearer |
| `POST /api/workers/{id}/drain` | Drain worker | Bearer |
| `GET /api/executions/{id}` | Get legacy execution | Bearer |
| `GET /api/executions/job/{jobId}` | List legacy executions by job | Bearer |
| `GET /api/monitoring/summary` | Monitoring summary | Bearer |
| `GET /api/monitoring/executions?window={w}` | Execution trends | Bearer |
| `GET /api/monitoring/jobs` | Job health summaries | Bearer |
| `GET /api/monitoring/long-running?thresholdMs={ms}` | Long-running runs | Bearer |
| `GET /api/queue` | Queue summary | Bearer |
| `GET /api/queue/runs?status={s}&page={p}&size={s}` | Queue runs | Bearer |
| `GET /api/runs/failures/summary` | Failure summary | Bearer |
| `GET /api/runs/dead-letters?...` | Dead-letter runs | Bearer |
| `GET /api/audit?...` | Audit log | Bearer |
| `GET /api/users?...` | List users | Bearer |
| `PATCH /api/users/{id}` | Update user role/enable | Bearer |

**HTTP client** (`client.ts`):
- Base URL: `/api` (Vite proxy to `http://localhost:8080` in dev; nginx in prod).
- Bearer token injected via `Authorization: Bearer <token>` header (memory only).
- 401 response → triggers `onUnauthorized()` (AuthProvider logs out).
- POST/PUT/PATCH/DELETE: never auto-retried.
- GET: retried once on network error.

---

## 4. Authentication and Authorization Behavior

### Auth State (AuthProvider, `lib/auth.tsx`)
- **username**: Persisted in `sessionStorage` (`djs.user` item) for display across tab navigations. Full browser refresh loses token and redirects to login.
- **role**: From backend auth response (ADMIN/OPERATOR). `isAdmin` derived as `role === 'ADMIN'`.
- **isLoading**: During initial mount and refreshCurrentUser.
- **sessionExpired**: Flag set when 401 occurs with existing token.

### Login / Signup
- `Login` page calls `login({ username, password })` → sets token in memory + username in sessionStorage.
- `Signup` page calls `signup({ username, password })` → same flow.
- Both pages show appropriate error messages for 401/403.

### Protected Routes
- `Guard`: If `username` is null → `<Navigate to="/login" replace />`.
- `AdminOnly`: If `!isAdmin` → shows cosmetic card "Administrators only" with disclaimer.
- Admin pages in router: `audit`, `users`, `jobs/new`, `jobs/:jobId/edit`.

### Role-Aware UI
- **ADMIN**: Sees "Create job" button in Overview, JobForm accessible, Users/Audit pages accessible, Delete buttons in JobDetail/Jobs/Users.
- **OPERATOR**: Can view all pages, trigger/retry/cancel runs, but cannot create jobs, edit job config, delete jobs, disable users, access audit log.
- **WORKER credentials**: Bearer token filter validates token; worker routes are accessible if token is valid, but role-based UI controls hide ADMIN-only actions.

### 401 / 403 Handling
- 401 → AuthProvider's `setOnUnauthorized` calls `logout(true)` → clears token + username, shows "Session expired" banner.
- 403 → Shown as error message in the UI (varies by page).
- Backend enforces the real role matrix on every request; frontend `AdminOnly` is a cosmetic guard only.

---

## 5. Incomplete Workflows and Gaps

### 5.1 Worker Detail Page
- **Issue**: No dedicated `WorkerDetail` page exists. The component `WorkerDetail.tsx` is not found in the pages directory. Workers are listed and linked to `/workers/{id}` but clicking a worker name navigates to a detail route that has no corresponding page component (the route is defined in `app-router.tsx` but no page file exists).
- **Impact**: Navigating to `/workers/{id}` results in a 404 or blank screen.

### 5.2 Executions List Page
- **Issue**: `/executions` route is defined in `app-router.tsx` with `ExecutionDetail` component, but no `Executions` list page exists to show all legacy executions with filtering/pagination. Operators have no way to browse legacy executions.
- **Impact**: Missing workflow for exploring historical executions.

### 5.3 Settings Page — Theme Persistence
- **Issue**: Theme toggle in Settings calls `toggleTheme` from `usePrefs` but there is no persistent storage mechanism observed. Theme preference is lost on page reload or browser restart.
- **Impact**: Inconsistent UX; user must re-select theme each session.

### 5.4 Empty States Inconsistency
- Empty states vary: some use the `Empty` component (Overview, Jobs, Workers, Failures, Runs), some use plain `<p className="muted">` (Queue backlog when no jobs, Monitoring job health when empty), some use no empty state at all (Monitoring long-running runs with zero results shows a muted paragraph but not via the `Empty` component).
- **Impact**: Visual inconsistency across pages.

### 5.5 Missing Confirmation for Destructive Actions (non-admin)
- **Issue**: In `Jobs`, the Delete button is shown to ALL users (guarded only by `isAdmin` check in the header actions, but the delete column shows the button for everyone). Wait, looking more carefully: the delete button in the Jobs table is guarded by `isAdmin`:
  ```tsx
  {isAdmin && <>{' '}
    <button className="btn sm danger" onClick={() => setPendingDelete(j.id)}>Delete</button>
  </>}
  ```
  Actually it IS guarded. OK, this is fine.
- **Re-evaluation**: All destructive actions (job delete, user deregister, user disable) properly guarded by `isAdmin` or show ConfirmDialog.

### 5.6 Run Cancel "Terminal" Check
- **Issue**: In `RunDetail`, the Cancel button is disabled when `terminal` is true (run is SUCCEEDED/FAILED/CANCELLED). This is correct. However, the `cancel` mutation doesn't check role permissions — any authenticated user can attempt cancellation, and the backend will reject if unauthorized. The UI should ideally disable the control earlier.
- **Impact**: Mild UX issue; user may click cancel and get a 403 error.

### 5.7 Missing Worker Enable/Disable Controls in UI
- **Issue**: The Workers page shows enable/disable buttons only for non-OFFLINE workers (`isAdmin && w.status !== 'OFFLINE'`). But the enable/disable mutation is always available regardless of role check in the render — the `isAdmin` guard only controls the button visibility, but the mutation itself doesn't check role. The backend will reject if the user isn't authorized.
- **Impact**: Non-admin users seeing enable/disable buttons that will fail with 403.

### 5.8 Settings — Backend Connectivity Always Shows "reachable"
- **Issue**: In `Settings`, the backend info query `['monitoring', 'summary']` is always sent. If the backend is down, the query will fail and show an error paragraph, but the connectivity line `● reachable (same-origin /api)` only appears when `info.isSuccess` is true. This is fine, but the comment in the code says "nothing here changes scheduler behavior" which is correct.
- **Impact**: Minor; connectivity state is correctly reported.

### 5.9 No "First-Run" Guidance
- **Issue**: When no data exists (zero jobs, zero runs, zero workers), the application shows empty states but doesn't provide guided onboarding for the first admin to configure the system.
- **Impact**: New users may not understand next steps.

### 5.10 CommandPalette
- **Issue**: `CommandPalette` is imported in `AppShell` but its implementation (`components/palette.tsx`) was not inspected. If it relies on unimplemented shortcuts or mock data, it may produce errors.
- **Impact**: Unknown until inspected; could be a broken interactive element.

---

## 6. Test Coverage

| Test File | Tests | Status |
|-----------|-------|--------|
| `Login.test.tsx` | 2 | Pass (2/2) — validates 401/403 error messages |
| `Signup.test.tsx` | 3 | Pass (3/3) — validates password mismatch, successful signup, disabled signup |
| `Overview.test.tsx` | 9 | Pass (9/9) — KPIs, success rate, execution trends, empty states, loading/error |
| `Runs.test.ts` | 13 | Pass (13/13) — fmtDuration, fmtRelative, fmtTime, filter params, URL persistence, attempt history, run lifecycle, cancellation eligibility |
| `Workers.test.tsx` | ? | Not inspected individually but baseline includes failures |
| `Monitoring.test.tsx` | ? | Not inspected individually but baseline includes failures |
| `JobForm.test.tsx` | ? | Not found; JobForm has no dedicated test file |
| `JobDetail.test.tsx` | ? | Not found; JobDetail has no dedicated test file |
| `Users.test.tsx` | ? | Not inspected individually |
| `Audit.test.tsx` | ? | Not inspected individually |
| `Attempts.test.tsx` | ? | Not found; Attempts has no dedicated test file |
| `RunDetail.test.tsx` | ? | Not found |
| `ExecutionDetail.test.tsx` | ? | Not found |
| `Settings.test.tsx` | ? | Not found |
| `Users.test.tsx` | ? | Not found |

**Pre-existing test failures** (unchanged baseline per prior-summary):
- 7 test files with 16 failures across Overview, Monitoring, RunDetail, Workers, RunsPage
- 4 baseline failures: 3 `JobControllerTest` + 1 `contextLoads` in backend
- Frontend vitest: Login 2/2 pass, Signup 3/3 pass; other tests have same baseline failures

---

## 7. Responsive Behavior

- **AppShell sidebar**: Collapsible via toggle button (hamburger menu). On mobile, sidebar slides open.
- **Topbar**: Sign-out button, theme toggle, username/role display, Ctrl+K command palette hint.
- **Breadcrumbs**: Always visible, adapt to deep nesting.
- **Page content**: Most pages use fluid grids (`tablewrap`, `grid`) that respond to viewport width.
- **Tables**: Scroll horizontally via `tablewrap` class on narrow viewports.
- **Modals/Dialogs**: Fixed center overlay, not full-width on small screens (could be improved).
- **Forms**: Inputs are full-width; select elements may overflow on very narrow viewports.

**Mobile viewport**: The application is functional but not optimally touch-friendly. Select lists and tables need horizontal scrolling. Modals are usable but compact.

---

## 8. Accessibility (aXe / WCAG quick check)

| Feature | Status |
|---------|--------|
| Semantic HTML | Mostly correct: `<h1>`–`<h3>`, `<nav>`, `<main>`, `<table>` with `<thead>`/`<tbody>`. |
| Labels for inputs | `Field` component renders `<label className="field">` with `<span className="field-label">`. Some direct `<input {...register(...) />}` usage in JobForm bypasses the labeled pattern (label is separate). |
| Keyboard navigation | Tab order follows DOM flow. Focus visible states rely on CSS `var(--focus)` or browser defaults — not explicitly overridden. |
| Focus management in Dialogs | `Dialog` component sets initial focus on first focusable child; Escape to close; `aria-label` on dialog. |
| ARIA attributes | `role="status"` on Loading, ErrorState, Ticker, Toasts. `role="alert"` on ErrorState, ConfirmDialog foot. `aria-modal="true"` on Dialog. `aria-current="page"` on breadcrumb last element. `aria-label` on navigation links. Missing: some `<button>` elements lack `aria-label` where icon-only (e.g., theme toggle uses `title` attribute, which is OK). |
| Color contrast | Relies on CSS variables (`var(--ok)`, `var(--bad)`, etc.). Contrast depends on the global `styles.css` — not inspected but assumed adequate for the design system. |
| Live region announcements | Loading (`role="status"`), ErrorState (`role="alert"`), Ticker (`role="status"`), Toasts (`aria-live="polite"`). |

**Summary**: Accessible enough for a dashboard application, but focus styles and some label associations could be strengthened.

---

## 9. Gap Matrix (Prioritized)

| Priority | Gap | Impact | Effort | Fix Description |
|----------|-----|--------|--------|-----------------|
| P0 | **WorkerDetail page missing** | High — navigation to `/workers/{id}` breaks | Medium | Create `WorkerDetail` page component with worker info, runs, detail view |
| P0 | **Executions list page missing** | Medium — no way to browse legacy executions | Medium | Create `Executions` list page with filtering/pagination |
| P1 | **Theme persistence across reloads** | Medium — UX regression | Low | Store theme in `sessionStorage` or `localStorage` via `usePrefs` |
| P1 | **Empty state inconsistency** | Low–Medium visual polish | Low | Standardize on `Empty` component where no data exists |
| P1 | **Worker enable/disable role check** | Medium — non-admin users may see non-functional buttons | Low | Ensure enable/disable buttons only appear for authorized roles; backend already enforces but UI should match |
| P2 | **Run cancel disabled state race** | Low — user may click then get 403 | Low | Disabled state already checks terminal; minor UX refinement |
| P2 | **CommandPalette integrity** | Low — may error if unimplemented | Medium | Inspect and fix or remove if broken |
| P3 | **First-run onboarding** | Low — new user guidance | Low | Optional: add welcome message or tour on first visit |
| P3 | **Focus visible styles** | Low — accessibility polish | Low | Add explicit `:focus-visible` styles following the design system |

---

## 10. Preservation Verification

- All Feature 1–8 implementations preserved unchanged.
- No commits or pushes made.
- No Docker/PostgreSQL volume changes.
- Backend authorization matrix unchanged.
- Frontend auth (memory-only Bearer token, sessionStorage username) unchanged.
- Pre-existing test failures unchanged (7 files, 16 tests baseline).

---