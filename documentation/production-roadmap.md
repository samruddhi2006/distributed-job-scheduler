# Production Roadmap

> Phased delivery plan derived from gap-analysis.md and production-readiness-assessment.md.
> Each phase has explicit acceptance criteria. Phases execute sequentially; later phases
> depend on earlier ones passing.

---

## Phase 0: Discovery & Baseline âœ… COMPLETE

**Delivered:**
- Full repository audit (architecture, entities, services, migrations, tests, frontend)
- Baseline test runs: unit tests (271 pass), PG concurrency ITs (198 pass), frontend lint/test/build (all green)
- Production-readiness-assessment.md created
- Architecture diagrams updated (Mermaid)
- Invariants extended

**Evidence:** This document + assessment + architecture.md + invariants.md

---

## Phase 1: Critical Correctness & Security (Week 1)

**Goal:** Fix any confirmed defects in core invariants; harden security defaults.

| Task | Owner | Acceptance Criteria |
|---|---|---|
| Verify no illegal state transitions exist | Backend | All state transitions validated in service layer; 409 on invalid |
| Verify duplicate run creation impossible | Backend | `RunClaimConcurrencyIT` proves UNIQUE + claim serialization |
| Verify fencing bypass impossible | Backend | Stale token/fencing rejected in `recordAttemptResult` + worker |
| Verify transaction boundaries correct | Backend | No long-running HTTP in TX; claim/dispatch/ack separate TXs |
| Verify authz on every sensitive endpoint | Security | `AuthFlowIT` covers full role matrix |
| Enable `REQUIRE_STRONG_SECRETS=true` in prod compose | DevOps | Startup fails if shipped defaults detected |
| Document TLS requirement for prod | Docs | `documentation/security.md` + `execute.md` updated |

**Exit Criteria:** All critical invariants have targeted regression tests; no known authN/authZ bypass.

---

## Phase 2: Durable Scheduling & Execution Lifecycle (Week 1â€“2)

**Goal:** Complete scheduling semantics; ensure restart/crash survival.

| Task | Owner | Acceptance Criteria |
|---|---|---|
| Implement misfire policies (SKIP, LATEST_ONLY, CATCH_UP_N) | Backend | `SchedulingService` + `MisfirePolicy` enum + tests |
| Add one-time "run at" schedule type | Backend | `ONCE` JobType or trigger with `run_at` timestamp |
| Wire `priority` into dispatch ordering | Backend | `dueRetries` already sorts by priority DESC â€” verify + document |
| Verify restart survival (cursors, next_attempt_at) | Backend | Kill scheduler mid-tick â†’ restart â†’ no duplicate runs, no lost retries |
| Verify concurrent scheduler claim safety | Backend | `RunClaimConcurrencyIT` passes with 3+ scheduler instances |
| Manual retry / rerun / cancel convergence | Backend | `RunOpsService` tests + `CancelConvergenceIT` |

**Exit Criteria:** Restart and concurrency tests demonstrate documented guarantees.

---

## Phase 3: Worker Reliability & Execution Safety (Week 2)

**Goal:** Production-grade worker lifecycle; safe execution boundaries.

| Task | Owner | Acceptance Criteria |
|---|---|---|
| Add `DRAINING` worker status (V10 migration) | Backend | `WorkerStatus` enum + CHECK constraint + migration |
| Implement graceful shutdown hook (`@PreDestroy`) | Backend | SIGTERM â†’ stop accepting â†’ wait active attempts (configurable timeout) |
| Add capabilities advertisement (CSV column) | Backend | `Worker.capabilities` used in `WorkerSelectionService.selectWorker()` |
| Implement capacity-aware selection (`max_concurrency`) | Backend | Selection filters workers where `active_runs < max_concurrency` |
| Worker software version in API/UI | Backend/Frontend | `software_version` column â†’ `/workers` response â†’ WorkerDetail page |
| Execution deadline enforcement (per-job `timeoutSeconds`) | Backend | ApiJobExecutor/ScriptJobExecutor/DatabaseJobExecutor all enforce |
| Lease renewal every ~20s during execution | Backend | `LeaseRenewer` wired; integration test: 75s execution survives 60s lease |
| Ambiguous outcome handling (timeout after side effect) | Backend | Documented at-least-once; HTTP propagates `Idempotency-Key` |

**Exit Criteria:** Worker failure/timeout scenarios behave predictably; no orphaned work.

---

## Phase 4: API & Database Hardening (Week 2â€“3)

**Goal:** Schema constraints, query efficiency, API contracts, migration safety.

| Task | Owner | Acceptance Criteria |
|---|---|---|
| Add V10 migration (DRAINING, capabilities, version, exhausted_at) | Backend | Flyway V10 + `validate-on-migrate` passes |
| Add missing indexes (claim selection, lease expiry, retry eligibility) | Backend | `EXPLAIN ANALYZE` shows index scans for hot queries |
| Exhausted-run filter on `/runs` | Backend | `?exhausted=true` returns FAILED runs with attempts==max |
| Claim latency metric (`Timer`) | Backend | `scheduler.claim.duration.seconds` histogram |
| Retry exhaustion counter | Backend | `scheduler.retries.exhausted` counter |
| OpenAPI spec accuracy (springdoc when Boot 4 compatible) | Backend | `documentation/api.md (current contract source; no OpenAPI artifact)` matches controllers |
| Migration upgrade test (V1â†’V10 on real data) | Backend | Testcontainers test: migrate existing DB, verify data integrity |

**Exit Criteria:** Migration and API contract tests pass.

---

## Phase 5: FlowOps Quality (Week 3)

**Goal:** Professional operations console; operator workflows tested E2E.

| Task | Owner | Acceptance Criteria |
|---|---|---|
| Misfire policy selector in JobForm | Frontend | Dropdown with SKIP/LATEST_ONLY/CATCH_UP_N; cron preview updates |
| One-time schedule support in JobForm | Frontend | "Run once at" datetime picker |
| DRAINING state badge + filter in Workers page | Frontend | Chip shows DRAINING; "Drain & Shutdown" button (ADMIN) |
| Capacity column + sort in Workers table | Frontend | `max_concurrency` + `active_runs` displayed |
| Exhausted runs filter in Runs page | Frontend | Checkbox "Show exhausted" |
| Keyboard navigation audit (Tab, Enter, Esc) | Frontend | All dialogs, tables, forms navigable |
| Reduced-motion support | Frontend | `@media (prefers-reduced-motion)` disables animations |
| Accessibility pass (axe-core in CI) | Frontend | `npm test` includes a11y checks |
| Playwright E2E: critical operator flows | Frontend | Login â†’ create job â†’ trigger â†’ inspect run â†’ retry â†’ cancel â†’ audit |

**Exit Criteria:** Critical operator workflows tested end-to-end; a11y baseline met.

---

## Phase 6: Observability & SRE (Week 3â€“4)

**Goal:** Structured logs, metrics, health checks, alert guidance, runbooks.

| Task | Owner | Acceptance Criteria |
|---|---|---|
| Structured JSON logging (Logback + Logstash encoder) | Backend | `application.yml` profile `prod` â†’ JSON to stdout; dev stays human-readable |
| Correlation ID propagation (`X-Request-Id` â†’ MDC â†’ logs) | Backend | Every log line carries `requestId`; audit row correlates |
| Alert rules (PrometheusRule or documented thresholds) | SRE | `docs/observability.md` with rules for: queue depth, oldest due age, lease recovery, ack rejection, worker heartbeat age, retry storm |
| Health check separation (liveness vs readiness) | Backend | `/actuator/health/liveness` (never fails on transient DB), `/actuator/health/readiness` (fails if DB unavailable or no workers) |
| Operational runbooks (stuck lease, worker crash, retry storm, etc.) | SRE | `docs/runbooks/{failure-recovery,local-development,stuck-lease,worker-outage,retry-storm,queue-backlog,failed-migration,credential-rotation}.md` |
| Backup/restore drill documented + tested | SRE | `docs/disaster-recovery.md` with RTO/RPO estimates |

**Exit Criteria:** Operators can diagnose major failure scenarios using documented signals and procedures.

---

## Phase 7: CI/CD & Production Deployment (Week 4)

**Goal:** Reproducible builds, safe deployments, rollback procedures.

| Task | Owner | Acceptance Criteria |
|---|---|---|
| Multi-stage Dockerfile (build â†’ runtime, non-root) | DevOps | `Dockerfile` already compliant â€” verify `docker scout` / `trivy` clean |
| CI pipeline: format â†’ compile â†’ unit â†’ IT â†’ frontend lint/test/build â†’ container â†’ smoke | DevOps | `.github/workflows/ci.yml` runs all gates; fails on any red |
| Dependency scanning (OWASP / Trivy) in CI | DevOps | Fail on HIGH/CRITICAL; report in PR |
| Migration validation in CI (Flyway validate + baseline test) | DevOps | CI runs `flyway validate` against test DB |
| API contract validation (Pact or schema diff) | DevOps | PR fails if OpenAPI breaks |
| Deployment strategy doc (rolling, blue/green, canary) | DevOps | `docs/deployment.md` with steps for each tier |
| Rollback procedure tested (code + DB) | DevOps | Drill: deploy vN â†’ break â†’ rollback to vN-1 in <10 min |

**Exit Criteria:** Deployment process reproducible; failure modes documented.

---

## Phase 8: Performance & Fault Testing (Week 4â€“5)

**Goal:** Measured results, resource limits, bottlenecks identified.

| Task | Owner | Acceptance Criteria |
|---|---|---|
| Load test: 1000 jobs, 10/min cron, 10 workers | Perf | Sustained 100 runs/min; P99 latency < 2s; queue age stable |
| Concurrency test: 3 schedulers + 10 workers | Perf | Zero duplicate runs; claim contention < 5% |
| Fault injection: PG kill, scheduler kill, worker kill, network partition | Chaos | Each scenario: recovery < 60s; no data loss; documented in `docs/testing.md` |
| Benchmark report with hardware spec | Perf | `docs/benchmark-report.md`: CPU, RAM, PG config, results |

**Exit Criteria:** Actual results recorded; bottlenecks identified; scaling strategy validated.

---

## Phase 9: Final Production Readiness Review (Week 5)

**Goal:** Truthful assessment; no hidden critical issues.

| Task | Owner | Acceptance Criteria |
|---|---|---|
| Re-inspect against master prompt acceptance criteria | Architect | Every criterion in Â§39 verified or explicitly documented as limitation |
| Update production-readiness-assessment.md to final | Architect | All capabilities classified: Verified / Implemented-not-verified / Partial / Not-implemented / Blocked |
| Publish known limitations with severity/impact/remediation | Architect | Appendix in assessment |
| Sign-off from security, ops, backend, frontend leads | Team | Recorded in `docs/production-signoff.md` |

**Exit Criteria:** No critical issue hidden; every claimed guarantee has evidence.

---

## Summary Timeline

```
Week 1: Phase 1 (Critical) â”€â”€â”€â”€â”€â”€â–º Phase 2 (Scheduling) â”€â”€â”€â”€â”€â”€â–º
Week 2: Phase 3 (Worker) â”€â”€â”€â”€â”€â”€â”€â”€â”€â–º Phase 4 (API/DB) â”€â”€â”€â”€â”€â”€â”€â”€â”€â–º
Week 3: Phase 5 (FlowOps) â”€â”€â”€â”€â”€â”€â”€â”€â–º Phase 6 (Observability) â”€â”€â–º
Week 4: Phase 7 (CI/CD) â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â–º Phase 8 (Perf/Chaos) â”€â”€â”€â”€â”€â–º
Week 5: Phase 9 (Final Review) â—„â”€â”€â”˜
```

---

## Dependency Graph

```mermaid
graph TD
    P0[Phase 0: Baseline] --> P1[Phase 1: Correctness/Security]
    P1 --> P2[Phase 2: Scheduling]
    P1 --> P3[Phase 3: Worker]
    P2 --> P4[Phase 4: API/DB]
    P3 --> P4
    P4 --> P5[Phase 5: FlowOps]
    P4 --> P6[Phase 6: Observability]
    P5 --> P7[Phase 7: CI/CD]
    P6 --> P7
    P7 --> P8[Phase 8: Perf/Chaos]
    P8 --> P9[Phase 9: Final Review]
```

---

## Risk Register

| Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|
| Spring Boot 4 springdoc incompatibility blocks OpenAPI | Medium | Low | Manual openapi.yaml maintenance; defer springdoc |
| Script executor sandbox requirement emerges | Low | High | Document clearly; container isolation path defined |
| PostgreSQL single-point-of-failure in Tier 2 | High | High | Tier 3 requires PG HA; document clearly |
| DNS rebinding / redirect SSRF residual | Medium | Medium | Tight allowlist + Idempotency-Key downstream |
| No 48h durable soak observed yet | High | High | Mandatory before production promotion (Phase 9 gate) |

---

*Updated 2026-10-18. This roadmap is the execution plan â€” update as phases land.*
