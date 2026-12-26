# Feature 6 Implementation Report â€” Retry, Failure and Recovery Management

Date: 2026-12-20
Status: Implemented and locally verified (unit/component/build/lint); PostgreSQL
runtime migration and browser/Docker-gated checks remain **UNVERIFIED** in this
environment. No commit or push was made.

---

## 1. Scope and Constraints

Feature 6 adds failure classification, retry diagnostics, dead-letter metadata,
manual recovery controls, failure APIs/metrics, frontend failure management and
documentation **inside the existing durable run/attempt model**.

Preserved constraints:
- No second retry scheduler, queue, registry or recovery engine; `JobRunService`,
  `LeaseReconciler`, `RetryPoller`, `LeaseClaimService` and `job_run`/
  `job_attempt`/`next_attempt_at` remain the single execution source of truth.
- Applied migrations V1â€“V15 were not edited; `V16__failure_recovery.sql` is
  additive only and does not rewrite statuses or attempt history.
- Fenced/stale/duplicate ack rejection, row locks, append-only attempt history,
  cancel convergence, lease expiry recovery, persisted backoff and the
  `EXHAUSTED` reserved-slot rule are retained.
- Prior Feature 5 and user worktree changes were preserved (including the
  user's rewritten layout); existing backward-compatible constructors/service
  overloads remain.
- API responses never expose `leaseToken`; errors/reasons are sanitized and
  bounded. No secrets/credentials were committed.

See `docs/FEATURE_6_AUDIT.md` for the gap analysis and target design.

---

## 2. Backend Implemented

### 2.1 Failure classification and sanitization
- Added `FailureCategory` (`TRANSIENT`, `PERMANENT`, `TIMEOUT`,
  `WORKER_UNAVAILABLE`, `LEASE_EXPIRED`, `EXECUTION_ERROR`,
  `CONFIGURATION_ERROR`, `VALIDATION_ERROR`, `CANCELLED`, `UNKNOWN`) and
  `RetryDecision` (`RETRY`, `NO_RETRY`, `EXHAUSTED`, `CANCELLED`).
- Added `FailureClassifier`/`FailureClassification`: deterministic message and
  exception-type rules, configurable retryable set
  (`retry.retryable-categories`, default
  `TRANSIENT,TIMEOUT,WORKER_UNAVAILABLE,LEASE_EXPIRED,EXECUTION_ERROR,UNKNOWN`),
  and error sanitization (ANSI/control stripping, stack-frame removal,
  bearer/JSON/key-value/password/token/secret/authorization/lease-token/
  x-worker-token and URL-userinfo redaction, whitespace collapse, truncation to
  `retry.max-error-length`, default 512, minimum 8).
- Unknown/invalid category names fail configuration validation.

### 2.2 Retry policy
- Extended `RetryPolicy` with configurable `multiplier` (default 2.0),
  `jitter-percent` (default 100, clamped 0â€“100), injectable `Clock` and random
  source, saturated exponential arithmetic and a consistent
  `Schedule(delaySeconds, nextAttemptAt)` result.
- Formula: `bound_n = min(maxDelay, base * multiplier^n)`; `delay_n =
  bound_n*(1-j) + U(0, bound_n*j)` where `j = jitterPercent/100`.
  100% = full jitter (`U(0, bound)`); 0% = deterministic capped bound. Previously
  0% jitter returned 0 and has been corrected/tested.
- Per-job `retryDelaySeconds` still overrides only the base; global max cap
  applies to the final bound/delay. Extreme timestamp overflow clamps to
  `LocalDateTime.MAX`. Legacy constructors/`nextDelay`/`nextAttemptAt` intact.

### 2.3 Persistence (V16) and DTOs
`V16__failure_recovery.sql` adds nullable/defaulted columns and indexes:
- `job_attempt`: `failure_category`, `retry_decision`, `retry_delay_seconds`,
  `next_retry_at`, `lease_expired` (NOT NULL default false), `error_code`.
- `job_run`: `failure_category`, `dead_lettered_at`, `dead_letter_reason`.
- Backfills existing terminal `FAILED`/`EXHAUSTED` runs as dead letters
  (`dead_lettered_at = COALESCE(exhausted_at, updated_at, created_at)`,
  category `UNKNOWN`, reason `Legacy terminal failure (pre-V16)`) without
  changing statuses; adds indexes on dead-letter timestamp and failure/decision
  categories.

Entity/DTO/repository updates:
- `JobRun`/`JobAttempt` fields; repository count/grouping queries for failure
  categories, retry decisions, dead letters and lease-expired attempts.
- `JobRunResponse`: `failureCategory`, `deadLettered`, `deadLetteredAt`,
  `deadLetterReason`, sanitized `failureReason`.
- `JobAttemptResponse`: `failureCategory`, `retryDecision`,
  `retryDelaySeconds`, `nextRetryAt`, `leaseExpired`, `errorCode` (never
  `leaseToken`).
- `JobAttemptSummary`: `failureCategory`, `retryDecision`, `leaseExpired`,
  `errorCode` (still omits output/error bodies and token).
- New DTOs: `RetryRunRequest{overrideExhausted?, reason?}`,
  `FailureCategoryCount`, `FailureSummaryResponse`.

### 2.4 Durable ack and reconciler behavior
- `JobRunService.recordAttemptResult`: classifies failures; cancel-requested
  failures converge `CANCELLED`; non-retryable failures persist attempt
  `NO_RETRY` and terminal run `FAILED` with dead-letter metadata (and ONCE job
  `FAILED`); retryable failures with remaining budget persist delay/deadline and
  requeue `RETRY` clearing run failure metadata; reaching `maxAttempts` persists
  `EXHAUSTED` + dead-letter metadata; success clears metadata. Stale/duplicate
  acks still record nothing and increment rejected metrics.
- `LeaseReconciler`: records/marks `TIMED_OUT` attempts with `LEASE_EXPIRED`
  classification, `retryDecision=RETRY|EXHAUSTED`, persisted backoff for
  requeues, `leaseExpired=true`; exhaustion dead-letters as `EXHAUSTED`; requeue
  clears run failure metadata; cancel-requested runs still converge `CANCELLED`;
  per-run failures are contained and counted by `scheduler.recovery.errors`.

### 2.5 Manual recovery and APIs
- `RunOpsService.retryRun(runId, actor, admin, overrideExhausted, reason)`:
  row-locked; only `FAILED`/`EXHAUSTED`/`CANCELLED`; exhausted budget requires
  ADMIN plus `overrideExhausted=true` (OPERATOR override â†’ 403, exhausted without
  override â†’ 409); ADMIN override extends `maxAttempts = attempts + 1` without
  deleting/reusing attempts, clears dead-letter/exhausted/cancel flags and
  requeues now; reason sanitized/truncated to 300 chars and audited (`run.retry`).
- `rerun` restricted to terminal sources only; still creates new `manual:` identity
  and supports idempotency replay.
- Run listing now supports `failureCategory`, `deadLettered`, `search`
  (case-insensitive, wildcard-escaped, max 200 chars over occurrence key + job
  name), allow-listed `sort` (`createdAt`, `updatedAt`, `nextAttemptAt`,
  `deadLetteredAt`, `exhaustedAt`, `attemptCount`, `status`, `id`) and `direction`;
  unsupported values return 400. Attempt listing adds `failureCategory` and
  `leaseExpired` filters.
- `RunController` adds optional retry body, `GET /runs/dead-letters`,
  `GET /runs/failures/summary`, and forwards the new filters/sorts. Admin
  determination uses the authenticated authorities; the server is the
  enforcement point.
- Metrics (`SchedulerMetrics`): bounded labels only â€”
  `scheduler.failures{category}`, `scheduler.retries.scheduled`,
  `scheduler.retries.succeeded`, `scheduler.retries.exhausted`,
  `scheduler.dead_letters{category,reason}`, `scheduler.dead_letters.count`
  gauge, `scheduler.manual.retries`, `scheduler.manual.retry_overrides`,
  `scheduler.manual.reruns`, `scheduler.recovery.errors`.

### 2.6 Configuration (`application.yaml`)
Under `retry:`: `base-delay-seconds` (60), `max-delay-seconds` (3600),
`multiplier` (2.0), `jitter-percent` (100), `retryable-categories`
(default set above), `max-error-length` (512), with corresponding env vars.

---

## 3. Frontend Implemented

- `types.ts`: failure category/retry decision enums, enriched run/attempt
  fields, `RetryRunPayload`, `FailureCategoryCount`, `FailureSummary`.
- `resources.ts`: run filters (`failureCategory`, `deadLettered`, `leaseExpired`
  for attempts, `search`, `sort`, `direction`), `DeadLetterFilters`,
  `runsApi.retry(id, payload?)`, `runsApi.deadLetters`, `runsApi.failureSummary`;
  query-param forwarding.
- New `pages/Failures.tsx` route `/failures`: failure/dead-letter KPI tiles,
  category breakdowns, dead-letter table with category/job filters and
  pagination, error/loading/empty states.
- `pages/Runs.tsx`: failure category + dead-letter filters, search, allow-listed
  sort/direction controls, failure column and dead-letter chip.
- `pages/Attempts.tsx`: failure category/lease-expired filters and diagnostic
  columns (category, retry decision, lease expired, error code).
- `pages/RunDetail.tsx`: `EXHAUSTED` timeline handling, dead-letter banner and
  metadata, attempt diagnostics (category, decision, lease-expired, retry delay,
  next retry, error code), ADMIN-only exhausted override dialog with optional
  reason and 403 handling, rerun restricted to terminal states.
- `components/layout.tsx`: added Failures nav entry/icon (`FailuresIcon`) and
  breadcrumb; fixed broken nav rendering that treated an icon React element as a
  component (`const Icon = n.icon` â†’ render `{n.icon}`), preserving user layout
  work otherwise.
- `components/ui.tsx`: tone mappings and **Dialog focus fix** â€” mount-only
  focus/keydown effect with an `onCloseRef` updated in a separate effect, so
  typing in inline-`onClose` dialogs no longer refocuses the close button and
  loses input focus. Also fixes React lint ref warning.
- `styles.css`: `.navicon svg`, `.chip.bad/.ok/.info`.
- `app-router.tsx`: registered `/failures`.

---

## 4. Tests Added / Updated

Backend:
- New `FailureClassifierTest` (8 tests): classification rules, exception types,
  retryable config, sanitization/redaction, truncation.
- Expanded `RetryPolicyTest` (8 tests total): configurable
  multiplier/jitter deterministic, 0%/50%/100% split, cap, extreme deadline
  overflow clamp, legacy 60â†’120â†’240â†’3600 behavior.
- Updated/expanded `JobRunServiceTest` (17): non-retryable dead letter, retry
  scheduling, exhausted dead letter, cancel convergence, fenced/duplicate acks.
- Updated `LeaseReconcilerTest` (6): diagnostics, exhausted dead letter, requeue
  backoff, cancel convergence, per-run failure containment.
- Expanded `RunOpsServiceTest` (24): operational override/403/409 rules, budget
  extension preserving attempt numbers, reason sanitization/audit, terminal-only
  rerun, run/attempt filters and sort validation, failure summary aggregation,
  attempt diagnostic mapping.
- Expanded `RunControllerTest` (15) and `SchedulerMetricsTest` (3): controller
  forwarding, new endpoints, 400 validation, metric tags/gauges.

Frontend:
- New `Failures.test.tsx`, `RunDetail.test.tsx`, `RunsPage.test.tsx`,
  `Attempts.test.tsx`; expanded `resources.test.ts`.
- Includes Dialog input focus retention/override dialog coverage and admin vs
  non-admin retry/override UI gating.

---

## 5. Documentation Updated

- `README.md`: Feature 6 status, V16/migration notes, verification status/pages.
- `documentation/api.md`: roles exception, run/attempt filters/sorts, retry override
  contract, dead-letter/summary endpoints, diagnostics/sanitization.
- `documentation/api.md (current contract source; no OpenAPI artifact)`: new schemas/enums/DTOs (`FailureCategory`,
  `RetryDecision`, `RetryRunRequest`, `JobAttemptSummary`,
  `FailureSummaryResponse`) and updated run/retry/rerun/attempts/dead-letters/
  failures-summary paths. Parsed locally as YAML: 37 paths / 26 schemas.
- `documentation/architecture.md`: Feature 6 architecture section and failure-mode row.
- `documentation/invariants.md`: updated retry/state model and added classification/dead-
  letter/manual-recovery invariants.
- `documentation/operations/operations-runbook.md` and `docs/observability.md`: new metrics/labels, alerts,
  dead-letter triage/override/rerun procedures, V16 migration notes.
- `documentation/retries-and-recovery.md`: full formula/classification/diagnostics/ack/
  reconciler/manual recovery/recovery scenarios/metrics/config/testing rewrite.
- `documentation/security.md`: ADMIN-only override exception, audit/sanitization/bounded
  metric constraints.
- `docs/DEVELOPMENT_SETUP.md`, `docs/TESTING_GUIDE.md`, `docs/testing.md`: V16,
  retry config, current frontend test inventory/coverage and local verification
  evidence with explicit UNVERIFIED Docker/Playwright items.
- Created `docs/FEATURE_6_IMPLEMENTATION_REPORT.md` (this file).

---

## 6. Verification Evidence (2026-12-20 local environment)

| Check | Command | Result |
|---|---|---|
| Backend targeted Feature 6 suites | `.\mvnw.cmd -q test "-Dtest=RetryPolicyTest,FailureClassifierTest,JobRunServiceTest,LeaseReconcilerTest,RunOpsServiceTest,RunControllerTest,SchedulerMetricsTest"` | **PASS** â€” 81 tests, 0 failures/errors (RunController 15, RunOps 24, JobRun 17, FailureClassifier 8, RetryPolicy 8, LeaseReconciler 6, SchedulerMetrics 3) |
| Backend full default suite (earlier this feature) | `.\mvnw.cmd -q test` | 397 tests, **19 skipped** (Docker-gated), 3 failures + 1 error â€” only pre-existing unrelated `JobControllerTest` (3) and `DistributedJobSchedulerApplicationTests.contextLoads` (1) |
| Frontend tests | `npm test -- --run` (in `frontend`) | **PASS** â€” 16 files / 71 tests |
| Frontend production build | `npm run build` (in `frontend`) | **PASS** â€” `tsc -b && vite build`; Vite chunk-size warning only |
| Frontend lint | `npm run lint` (in `frontend`) | exit 0 â€” warnings only (pre-existing React refresh/exhaustive-deps/compiler warnings; the new `Dialog` ref warning was fixed and no longer appears; no errors) |
| OpenAPI YAML parse | `python -c "import yaml; ..."` | **PASS** â€” 37 paths, 26 schemas |

### UNVERIFIED (environment blockers)
- Docker/Testcontainers unavailable: Flyway V16 runtime application/backfill and
  PostgreSQL schema/constraint validation are **UNVERIFIED**.
- PostgreSQL-backed `*IT` concurrency/recovery suites (e.g.
  `RunClaimConcurrencyIT`, `AuthFlowIT`, `OneTimeSchedulingIT`) were not run and
  remain **UNVERIFIED**; existing IT fixtures were updated for V16 lifecycle
  fields but execution requires Docker.
- Playwright/browser E2E and live Compose startup with `V16` are **UNVERIFIED**
  (no Docker/browser services).
- Pre-existing unrelated failures noted above were not introduced or fixed by
  Feature 6.

---

## 7. Files (Feature 6 Focus)

New backend files:
- `src/main/java/com/samruddhi/scheduler/entity/FailureCategory.java`
- `src/main/java/com/samruddhi/scheduler/entity/RetryDecision.java`
- `src/main/java/com/samruddhi/scheduler/service/FailureClassifier.java`
- `src/main/java/com/samruddhi/scheduler/service/FailureClassification.java`
- `src/main/java/com/samruddhi/scheduler/dto/RetryRunRequest.java`
- `src/main/java/com/samruddhi/scheduler/dto/FailureCategoryCount.java`
- `src/main/java/com/samruddhi/scheduler/dto/FailureSummaryResponse.java`
- `src/main/resources/db/migration/V16__failure_recovery.sql`
- `src/test/java/com/samruddhi/scheduler/service/FailureClassifierTest.java`

Modified backend files:
- `entity/JobRun.java`, `entity/JobAttempt.java`
- `service/RetryPolicy.java`, `service/JobRunService.java`,
  `scheduler/LeaseReconciler.java`, `service/RunOpsService.java`
- `controller/RunController.java`
- `dto/JobRunResponse.java`, `dto/JobAttemptResponse.java`,
  `dto/JobAttemptSummary.java`
- `repository/JobRunRepository.java`, `repository/JobAttemptRepository.java`
- `metrics/SchedulerMetrics.java`, `src/main/resources/application.yaml`
- Tests: `RetryPolicyTest`, `JobRunServiceTest`, `LeaseReconcilerTest`,
  `RunOpsServiceTest`, `RunControllerTest`, `SchedulerMetricsTest`.

New frontend files:
- `frontend/src/pages/Failures.tsx`
- `frontend/src/pages/Failures.test.tsx`,
  `frontend/src/pages/RunDetail.test.tsx`,
  `frontend/src/pages/RunsPage.test.tsx`,
  `frontend/src/pages/Attempts.test.tsx`

Modified frontend files:
- `frontend/src/lib/api/types.ts`, `frontend/src/lib/api/resources.ts`
- `frontend/src/pages/Runs.tsx`, `RunDetail.tsx`, `Attempts.tsx`
- `frontend/src/components/layout.tsx`, `components/ui.tsx`,
  `frontend/src/app-router.tsx`, `frontend/src/styles.css`
- `frontend/src/lib/api/resources.test.ts`

Docs updated/created:
- `README.md`, `documentation/api.md`, `documentation/api.md (current contract source; no OpenAPI artifact)`, `documentation/architecture.md`,
  `documentation/invariants.md`, `documentation/operations/operations-runbook.md`, `docs/observability.md`,
  `documentation/security.md`, `documentation/retries-and-recovery.md`,
  `docs/DEVELOPMENT_SETUP.md`, `docs/TESTING_GUIDE.md`, `docs/testing.md`,
  `docs/FEATURE_6_IMPLEMENTATION_REPORT.md` (this report; `FEATURE_6_AUDIT.md`
  existed as the audit record).

No Feature 7 work was started. Worktree contains pre-existing Feature 1â€“5 and
user changes; nothing was committed or pushed.

