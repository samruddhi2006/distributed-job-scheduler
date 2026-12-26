# Feature 6 Audit — Retry, Failure and Recovery Management

Date: 2026-12-20
Scope: failure classification, retry policy/backoff, attempt diagnostics,
dead-letter metadata, manual retry/replay controls, failure APIs/summary,
frontend failure visibility, metrics, tests and documentation.

The audit reviewed `RetryPolicy`, `JobRunService`, `RunOpsService`,
`LeaseReconciler`, `LeaseClaimService`, `RetryPoller`, `DueRunDispatcher`,
`RunController`, `SchedulerMetrics`, `JobRun`/`JobAttempt`/lifecycle enums,
`JobRunRepository`/`JobAttemptRepository`, migrations V1–V15,
`application.yaml`, and the frontend runs/attempts/detail/router/nav code.
The existing durable run/attempt/claim/lease model remains the single
execution source of truth. No second retry scheduler, queue, registry or
recovery engine is introduced.

## Requirement Classification

| Area | Status | Evidence / Gap |
|---|---|---|
| Retry policy and backoff | PARTIAL | `RetryPolicy` persists full-jitter exponential backoff (`U(0, bound)`, base 60s, cap 3600s, per-job base override) and `JobRunService` persists it in `job_run.next_attempt_at`. Missing configurable multiplier, jitter percentage, injectable clock/random for deterministic tests, a delay+timestamp schedule object, and explicit saturation for extreme bounds. |
| Failure classification | MISSING | The ack path treats every failure as `UNKNOWN`/retryable and stores only raw `job_attempt.error` (`JobRunService.recordAttemptResult`). There is no `FailureCategory` enum, deterministic classifier, configurable retryable-category set, or sanitization/truncation of error text. |
| Attempt diagnostics | MISSING | `job_attempt` has no failure category, retry decision, retry delay, next retry timestamp, lease-expired marker or error code. `JobAttemptResponse` exposes only status/error/output/timestamps. |
| Run dead-letter metadata | MISSING | `job_run` has `exhausted_at` but no final failure category, dead-letter timestamp or dead-letter reason. Non-retryable terminal failures are not distinguished from retried failures, and there is no dead-letter filter/summary. |
| Retry/backoff/exhaustion on ack | COMPLETE (baseline) | `JobRunService.recordAttemptResult` reserves attempt slots at claim time, requeues with persisted full-jitter backoff, and sets `EXHAUSTED` + `exhausted_at` when `attemptCount >= maxAttempts`. It needs classification so non-retryable failures become terminal `FAILED` dead letters instead of automatic retries. |
| Lease-expiry recovery | COMPLETE (baseline) / PARTIAL | `LeaseReconciler` records `TIMED_OUT` attempts (including orphan slots), converges cancel-requested runs to `CANCELLED`, requeues with backoff, and sets `EXHAUSTED` at the budget. Missing `LEASE_EXPIRED` diagnostics on the attempt/run, dead-letter metadata at exhaustion, and a recovery-error metric. |
| Stale owner / fencing rejection | COMPLETE | `recordAttemptResult` validates lease token and fencing before inserting; `releaseUnsentClaim` and `renewLease` validate ownership; stale/duplicate/terminal acks record nothing and increment `scheduler.acks.rejected`. |
| Manual retry and exhausted override | PARTIAL | `RunOpsService.retryRun` locks the run row and permits `FAILED`/`EXHAUSTED`/`CANCELLED` while `attemptCount < maxAttempts`; exhausted runs are always rejected. Missing ADMIN-only exhausted override, attempt-budget extension preserving attempt numbers, optional operator reason, audit detail and metrics. |
| Replay/rerun control | PARTIAL | `RunOpsService.rerun` creates a fresh `manual:` identity copying the payload override, but accepts sources in any state (including live runs) and has no replay audit/metric. |
| Failure APIs | MISSING | `/runs` has no `failureCategory`, `deadLettered`, `search` or sort controls; no `/runs/dead-letters` listing; no `/runs/failures/summary`; responses omit failure/dead-letter/retry diagnostics. |
| Observability | PARTIAL | Existing counters cover attempts, stale acks, exhaustion and lease recovery. Missing bounded failure-by-category, retry-scheduled/success, dead-letter and manual-recovery metrics; no dead-letter gauge. |
| Frontend failure management | MISSING / PARTIAL | Runs and Attempts list basic statuses; RunDetail shows raw attempt error and timeline but not failure category/retry decision/lease-expired/dead-letter state; run detail disables retry for `EXHAUSTED`; no Failures overview/dead-letter view or admin override flow. |
| Authorization and sensitive data | PARTIAL | Route matrix allows ADMIN/OPERATOR on `/runs/**`. Failure diagnostics must never expose lease tokens, stack traces, secrets or sensitive payloads; raw errors are currently persisted/returned without sanitization. |
| Tests | PARTIAL | Existing unit tests cover backoff bounds, fenced acks, exhaustion and reconciler recovery. Missing classifier/sanitization tests, deterministic backoff/saturation tests, non-retryable terminal/dead-letter tests, lease-expiry diagnostics tests, admin override/reason/replay guard tests, failure API controller tests and meaningful frontend component tests. |
| Documentation | PARTIAL | Retry docs cover full-jitter backoff and reconciliation, but not failure categories, dead-letter metadata, manual override policy, new APIs/metrics/config or the remaining at-least-once limitations. |

## Target Design (Within the Existing Architecture)

1. **Failure classification**: add `FailureCategory` (`TRANSIENT`, `PERMANENT`,
   `TIMEOUT`, `WORKER_UNAVAILABLE`, `LEASE_EXPIRED`, `EXECUTION_ERROR`,
   `CONFIGURATION_ERROR`, `VALIDATION_ERROR`, `CANCELLED`, `UNKNOWN`) and a
   `FailureClassifier` with deterministic message/exception rules, configurable
   retryable categories (`retry.retryable-categories`) and sanitized/truncated
   error text (`retry.max-error-length`) that strips stack traces and redacts
   token/password/secret patterns.
2. **Retry policy**: extend `RetryPolicy` with configurable multiplier and
   jitter percentage (100% preserves full jitter), injectable `Clock` and random
   source, saturated arithmetic, and a `Schedule(delay, nextAttemptAt)` result.
   Existing constructors and methods remain backward compatible.
3. **Persistence**: add additive `V16` columns only — per-attempt diagnostics
   (`failure_category`, `retry_decision`, `retry_delay_seconds`, `next_retry_at`,
   `lease_expired`, `error_code`) and run dead-letter metadata
   (`failure_category`, `dead_lettered_at`, `dead_letter_reason`). Backfill
   existing terminal failures as legacy dead letters without changing statuses.
4. **Ack/recovery behavior**: classify failures in `JobRunService` and
   `LeaseReconciler`; retry retryable failures only; mark non-retryable failures
   terminal `FAILED` and dead-lettered; mark budget exhaustion `EXHAUSTED` and
   dead-lettered; clear dead-letter metadata on requeue/success/cancel; keep
   attempt history append-only and preserve fenced/cancel semantics.
5. **Manual recovery**: allow ADMIN-only exhausted retry by extending
   `maxAttempts` by one (never reusing attempt numbers), accept optional reason,
   audit the override, and restrict rerun/replay to terminal states.
6. **APIs/UI**: add run filters (`failureCategory`, `deadLettered`, `search`,
   allow-listed sort/direction), `/runs/dead-letters`, `/runs/failures/summary`,
   enriched run/attempt responses, a Failures overview page, richer attempt
   timeline diagnostics and authorization-gated admin override in the UI.
7. **Metrics**: bounded-cardinality counters for failures by category, retry
   scheduling/success, dead letters, lease expiry/recovery errors and manual
   retry/replay, plus a dead-letter count gauge. No run/job/worker identifiers in
   labels.
8. **Testing/docs**: add classifier/backoff/policy, ack/reconciler, run-ops,
   controller and frontend component tests; update API/OpenAPI/architecture/
   invariants/retry/operations/testing/setup docs and report PostgreSQL/Playwright
   coverage as UNVERIFIED where the environment cannot run it.

## Baseline / Verification Constraints

- Existing durable retry, fenced ack, cancel convergence, row locking and
  reconciler behavior is preserved; only additive migration `V16` is allowed
  (applied V1–V15 must not be edited).
- Docker/Testcontainers and Playwright are unavailable in this environment, so
  Flyway/PostgreSQL recovery/concurrency integration tests and browser E2E remain
  **UNVERIFIED**. Pre-existing full-suite failures (`JobControllerTest` and
  `DistributedJobSchedulerApplicationTests.contextLoads`) are unrelated.
