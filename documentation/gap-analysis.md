# Gap Analysis — Production-Grade Evolution

> Baseline captured 2026-10-17 against commit `259a90e` (branch `master`).
> This document is the Phase 1 deliverable of the master implementation
> program. It records what exists, what is verified, what is missing, and the
> ordered plan. It is updated as phases land.

## 0. How to read this

Status categories (per the program's Definition of Production Readiness):

- **Verified** — implemented and covered by passing tests / live checks.
- **Tested-lite** — implemented, covered only by unit tests (no live/multi-instance test).
- **Partial** — some of the capability exists.
- **Missing** — not implemented.
- **Unsafe** — implemented in a way that is incorrect or risky.
- **Decision** — needs an explicit design decision before code.
- **Deferred** — conscious scope decision, documented, not planned now.

## 1. Baseline evidence

Commands run (Phase 1):

```
git status                        # clean, ahead of origin/master by 3
./mvnw test -Dci.it=false         # 271 run, 0 failures, 0 errors, 14 skipped
                                  # (skips = AuthFlowIT(3) + RunClaimConcurrencyIT(11),
                                  #  gate: @EnabledIfSystemProperty(ci.it=true))
cd frontend && npm run lint       # oxlint, 0 errors (warnings only)
cd frontend && npx vitest run     # 28 passed
cd frontend && npm run build      # tsc -b && vite build OK
npx playwright test               # 7 passed (against rebuilt compose stack)
```

No pre-existing failures. All baselines green.

Schema: Flyway V1–V9 (`validate-on-migrate`, `ddl-auto=validate`).
Runtime: Spring Boot 4.0.7, Java 17, PostgreSQL 16, Testcontainers for ITs.
Dispatch default: `DISPATCH_MODE=durable`.

## 2. Implemented and verified

| Area | Where | Evidence |
|---|---|---|
| Durable claim (job→run row locks, fencing+1, reserved attempt) | `LeaseClaimService` | `LeaseClaimServiceTest`, `RunClaimConcurrencyIT` (gated) |
| Job-overlap enforcement under lock (no check-then-act) | `LeaseClaimService.claimDueRunForJob` | `JobRunServiceTest`, live |
| Lease renewal token-gated | `LeaseClaimService.renewLease`, `LeaseRenewer` | `LeaseRenewerTest` |
| Fenced, duplicate-safe acks | `JobRunService.recordAttemptResult` | `JobRunServiceTest` |
| Persistent retries + full-jitter backoff | `RetryPolicy`, `JobRunService` | `RetryPolicyTest`, `RetryServiceTest` |
| Bounded lease reconciliation (TIMED_OUT rows) | `LeaseReconciler` | `LeaseReconcilerTest` |
| Occurrence uniqueness | `UNIQUE(job_id, occurrence_key)` + `OccurrenceKeyGenerator` | `OccurrenceKeyGeneratorTest` |
| Cron + IANA timezone + DST (wall-clock keys) | `OccurrenceKeyGenerator`, `SchedulingService` | `SchedulingServiceTest`, `CronValidationTest` |
| Misfire collapse (LATEST_ONLY) + catch-up bound | `SchedulingService` | `SchedulingServiceTest` |
| Cooperative cancellation (convergent) | `RunOpsService.cancelRun`, reconciler, worker pre-check | `RunOpsServiceTest` |
| Manual trigger idempotency | `RunOpsService.triggerManual` | `RunOpsServiceTest` |
| Transactional audit | `AuditService`, V8 | `AuditServiceTest` |
| Auth: DB users, roles, Bearer, Basic, revocable tokens | `AuthService`, `TokenService`, `SecurityConfig` | `AuthServiceTest`, `TokenServiceTest`, `AuthFlowIT` |
| Worker registration/heartbeat/health monitor | `WorkerService`, `WorkerHealthMonitor` | `WorkerServiceTest` |
| Executors API/SCRIPT/DATABASE + SSRF policy | `ApiJobExecutor`, `ScriptJobExecutor`, `DatabaseJobExecutor`, `OutboundHttpPolicy` | `ApiJobExecutorTest`, `OutboundHttpPolicyTest`, `ExecutorGuardTest` |
| Bounded-cardinality metrics | `SchedulerMetrics` | `SchedulerMetricsTest` |
| FlowOps console (18 routes) | `frontend/src` | vitest 28, Playwright 7 |
| Legacy dispatch path preserved | `JobDispatchService`, `JobScheduler`, `RetryPoller` | `JobSchedulerTest` |

## 3. Gaps (ordered by risk × value)

### 3.1 Unsafe / incorrect

None found in the durable correctness core during this audit. The claim/lease/
fencing/retry/reconcile path is internally consistent and defensively tested.

### 3.2 Missing — scheduling semantics (Phase 3)

| # | Gap | Status |
|---|---|---|
| S1 | **Misfire policies** | **RESOLVED** — `SKIP`, `LATEST_ONLY`, bounded `CATCH_UP` implemented; threshold default corrected to 60 s. Evidence: `SchedulingServiceTest`. |
| S2 | **One-time / "run at" schedules** | **RESOLVED** (V13) — `schedule_type=ONCE` with `runAt` or `delay`, durable single run, cancel support. Evidence: `JobServiceSchedulingTest`, `OneTimeSchedulingIT`. |
| S3 | **Backfill over a time range** | Not implemented (explicit non-goal for this program). |
| S4 | **`priority` has no dispatch effect** | Open/documented — stored but not used for fairness; program §12.2 warns not to claim it. Not required for correctness. |

### 3.3 Missing — worker lifecycle (Phase 4)

| # | Gap | Status |
|---|---|---|
| W1 | **`DRAINING` state** | **RESOLVED** (V10) — `WorkerStatus.DRAINING`, drain endpoint, selection excludes draining. |
| W2 | **Capabilities advertisement** | **RESOLVED** (V10) — `workers.capabilities`; selection filters compatible executors. |
| W3 | **Worker software version** | **RESOLVED** (V10) — `workers.software_version`. |
| W4 | **Graceful shutdown** | **RESOLVED** — signal-driven drain; worker completes in-flight work. |
| W5 | **Capacity-aware selection** | **RESOLVED** (V10) — `max_concurrency` respected by `WorkerSelectionService`. |

### 3.4 Partial — reliability / operations (Phase 5, 7)

| # | Gap | Notes |
|---|---|---|
| R1 | **Dead-letter / exhausted-run surfacing** | **RESOLVED** (V11) — `RunStatus.EXHAUSTED` is a first-class terminal state; filterable by `status=EXHAUSTED` / `publicStatus=FAILED`; `retry` revives it explicitly. |
| R2 | **Timeout category separation** | Job-level `timeout_seconds` enforced; dispatch wait = job-timeout + 30s. No explicit per-category labels. Mostly satisfied; document. |
| R3 | **Claim/execution latency, retry-exhaustion, lease-expiry metrics** | Counters exist for several; no explicit claim-latency or exhaustion counters. Program §16.1. |

### 3.5 Missing — observability / integration (Phase 7)

| # | Gap | Notes |
|---|---|---|
| O1 | **Distributed tracing (OpenTelemetry)** | Only MDC `traceId` = business key. Program §16.3. |
| O2 | **Durable event outbox / event contracts** | None. Program §14. **Decision**: justified only when an external consumer exists; the program itself says not to add a broker without requirements. Documented, deferred. |
| O3 | **Structured JSON logs** | Pattern is human-readable text with MDC; not JSON. Program §16.2. |

### 3.6 Decision — tenancy / credentials (Phase 6)

| # | Gap | Notes |
|---|---|---|
| T1 | **No multi-tenancy** | Program §13 says "evaluate whether requirements justify". Current model is single-team. **Decision (documented):** do not introduce tenants; keep ADMIN/OPERATOR; document the rationale and the migration path. |
| T2 | **Automation creds reuse a human DB user (Basic)** | Documented; rotation = password change. Program §13.2 prefers scoped service accounts. Deferred with rationale. |
| T3 | **Signup policy** | `ALLOW_SIGNUP` toggle exists (open/disabled). Invitation-based not implemented. Program §13.3. Deferred. |

### 3.7 Documentation (Phase 10)

All previously-missing files now exist: `architecture`, `invariants`, `api`,
`openapi.yaml`, `scheduling`, `worker-protocol`, `retries-and-recovery`,
`observability`, `scaling`, `disaster-recovery`, `testing`,
`production-readiness`, `threat-model`, plus this status set
(`INITIAL_PROJECT_AUDIT`, `DATABASE_DESIGN`, `IMPLEMENTATION_STATUS`,
`KNOWN_ISSUES`, `FINAL_PROJECT_STATUS`).

Remaining doc gap: `architecture.md` is prose/ASCII rather than the Mermaid
diagram set the program names. Tracked, not correctness-blocking.

## 4. Compatibility guardrails (must not regress)

- Keep `DISPATCH_MODE=durable` default; keep `legacy` and `shadow` working.
- Flyway additive only; V1–V9 frozen. New work is V10+.
- `job_execution` legacy table untouched.
- Auth model (Bearer in memory, Basic for scripts, ADMIN/OPERATOR) unchanged
  unless a verified requirement forces a versioned change.
- Existing REST/OpenAPI contracts preserved.
- Do not weaken `RunClaimConcurrencyIT` / `JobRunServiceTest` to pass.

## 5. Implementation plan (executed in phases)

| Phase | Scope | Key deliverables |
|---|---|---|
| P2 Correctness | Harden existing core with extra regression tests | multi-instance claim test run locally via Testcontainers; stale-fencing + duplicate-ack + cancel-vs-complete hardening |
| P3 Scheduling | S1 misfire policies, S4 priority ordering, S2 one-time (document) | `SchedulingService` policies + tests, V10 if needed |
| P4 Worker lifecycle | W1 draining, W2/W3 capabilities+version, W4 graceful shutdown | V10 columns + `WorkerStatus.DRAINING`, selection filters, shutdown hook |
| P5 Reliability | R1 exhausted surfacing, R3 counters | metrics + `/runs` exhausted filter |
| P6 Security | T1/T2/T3 decisions + `docs/threat-model.md` | documented, tested role matrix |
| P7 Observability | O1 decision, O3 optional, alert rules, R3 | `docs/observability.md` |
| P8 FlowOps | Incremental dashboard/run/worker/audit improvements | page updates + tests |
| P9 Scaling | multi-instance + failure-injection tests | measured results |
| P10 Docs | Mermaid diagrams + missing docs + execute.md/README | docs deliverables |
| P11 Acceptance | full suite + report | `docs/production-readiness.md` |

## 6. Explicit non-goals (this program)

- No microservices split; no Redis/Kafka/RabbitMQ/Kubernetes.
- No claim of certification or compliance.
- No fabricated benchmarks or test output.
