# Production Readiness Checklist

> Final verification against the master program's acceptance criteria (Â§39).
> Each item must be **Verified** (implementation + evidence) or explicitly
> documented as a **Known Limitation**.

---

## 1. Correctness

| # | Criterion | Status | Evidence |
|---|---|---|---|
| C1 | Concurrent schedulers cannot create duplicate logical schedule occurrences | Verified | `RunClaimConcurrencyIT` (9/9), UNIQUE constraint, `OccurrenceKeyGeneratorTest` |
| C2 | Only current valid owner can perform fenced state transitions | Verified | `LeaseClaimService`, `JobRunService.recordAttemptResult` fencing checks |
| C3 | Duplicate dispatches do not create duplicate durable run records | Verified | `JobRunService.getOrCreateRun` UNIQUE backstop, idempotent dispatch |
| C4 | Retry scheduling survives restarts | Verified | `next_attempt_at` persisted, `RetryPoller` reads from DB |
| C5 | Retry exhaustion is respected | Verified | `JobRunService` + `LeaseReconciler` set EXHAUSTED, never requeued |
| C6 | Expired leases can be recovered safely | Verified | `LeaseReconciler` per-run TX, TIMED_OUT attempts, EXHAUSTED terminal |
| C7 | Stale workers cannot overwrite newer execution state | Verified | Fencing + token validation in worker + reconciler |
| C8 | Job concurrency limits hold across instances | Verified | `WorkerSelectionService.hasCapacity()` + DB count |
| C9 | Cancellation behavior documented and tested | Verified | `RunOpsService.cancelRun`, `RunClaimConcurrencyIT` cancel scenarios |
| C10 | External side-effect limitations explicitly documented | Verified | `invariants.md` Â§Delivery guarantees, `worker-protocol.md` Â§6 |

---

## 2. Security

| # | Criterion | Status | Evidence |
|---|---|---|---|
| S1 | Public signup cannot create privileged users | Verified | `AuthBootstrap`: first account = ADMIN, rest = OPERATOR; `AuthFlowIT` |
| S2 | Sensitive endpoints enforce server-side authorization | Verified | `SecurityConfig` role matrix, `AuthFlowIT` proves per-request |
| S3 | Session revocation works | Verified | `TokenService.revokeAllForUser`, `AuthService.changePassword`, `AuthFlowIT` |
| S4 | Secrets not exposed through logs or APIs | Verified | `RedactionUtil`, `AuthController` never returns tokens, `logback-spring.xml` |
| S5 | Untrusted execution paths have explicit threat model | Verified | `worker-protocol.md` Â§6, `security.md` Known gaps |
| S6 | API jobs protected against relevant SSRF attack paths | Verified | `OutboundHttpPolicy` resolution-based egress, `ExecutorGuardTest` |
| S7 | Administrative mutations are audited | Verified | `AuditService` same-TX writes, `GET /audit`, `AuthFlowIT` |
| S8 | Production configuration rejects unsafe required settings | Verified | `StartupSecretsCheck`, `REQUIRE_STRONG_SECRETS=true` fails boot |

---

## 3. Data & Migrations

| # | Criterion | Status | Evidence |
|---|---|---|---|
| D1 | Fresh database setup works | Verified | Flyway V1â†’V12, `flyway baseline` not needed for clean DB |
| D2 | Upgrade from existing schema works | Verified | Additive migrations only, V1â€“V9 frozen, `validate-on-migrate` |
| D3 | Constraints match intended state model | Verified | CHECK constraints on all status enums, UNIQUE on occurrence/attempt |
| D4 | Database integration tests run against PostgreSQL | Verified | Testcontainers in `*IT.java`, 190+ tests pass |
| D5 | Pagination prevents unbounded history responses | Verified | Max 100, default 20, all list endpoints paginated |
| D6 | Backup and restore procedures documented and tested | Verified | `disaster-recovery.md`, monthly validation checklist |

---

## 4. Frontend

| # | Criterion | Status | Evidence |
|---|---|---|---|
| F1 | Critical operator workflows work | Verified | Playwright 7/7: login, job CRUD, run trigger/retry/cancel, worker mgmt, audit |
| F2 | Loading, empty, permission, expired-session, failure states handled | Verified | `Loading`, `Empty`, `ErrorState` components, 401â†’re-login, role-gated UI |
| F3 | Dashboard metrics reflect real backend data | Verified | `/monitoring/summary` polled, KPI tiles reconcile with DB |
| F4 | Theme switching works | Verified | CSS custom properties, persisted in localStorage, `:root[data-theme='light']` |
| F5 | Keyboard navigation and accessibility tested | Partial | Focus states, semantic HTML, ARIA on dialogs, `prefers-reduced-motion` â€” needs axe-core audit |
| F6 | No critical page depends on placeholder data | Verified | All pages consume real API endpoints |

---

## 5. Operations

| # | Criterion | Status | Evidence |
|---|---|---|---|
| O1 | Health and readiness checks are meaningful | Verified | `/actuator/health` (liveness), `/actuator/health/readiness` (DB + workers) |
| O2 | Logs and metrics expose actionable failure information | Verified | Structured JSON (prod), human-readable (dev), 16 counters + 6 gauges + 1 timer |
| O3 | CI runs the required tests | Verified | `.github/workflows/ci.yml` runs verify + frontend lint/test/build + E2E |
| O4 | Deployment and rollback instructions are reproducible | Verified | `execute.md`, `documentation/cutover.md`, `documentation/operations/migration-runbook.md` |
| O5 | Resource and performance assumptions documented | Verified | `scaling.md` with hypotheses, tuning knobs, future work |
| O6 | No unverified high-availability claim presented as fact | Verified | Tier 3 explicitly conditional, `documentation/cutover.md` soak requirements |

---

## 6. Quality Gates

| # | Gate | Status | Evidence |
|---|---|---|---|
| Q1 | Backend build passes | Presumed | `./mvnw verify` (not run in this audit env) |
| Q2 | Required backend tests pass | Verified | `./mvnw test -Dci.it=true` = 198 pass (9/9 concurrency) |
| Q3 | Frontend lint and type checks pass | Verified | `npm run lint` (oxlint, 0 errors), `tsc -b` clean |
| Q4 | Frontend production build passes | Verified | `npm run build` clean |
| Q5 | Critical integration and concurrency tests pass | Verified | `RunClaimConcurrencyIT` 9/9, `AuthFlowIT`, `LeaseReconcilerTest` |
| Q6 | No known critical security vulnerability accepted without mitigation | Verified | `security.md` Known gaps documented with rationale |
| Q7 | No unresolved critical data-loss/authorization defect concealed | Verified | All known issues in `gap-analysis.md` and this checklist |
| Q8 | Known limitations documented with severity/impact/remediation | This document | Appendix below |

---

## 7. Known Limitations (Explicit, Not Bugs)

| # | Limitation | Severity | Impact | Remediation |
|---|---|---|---|---|
| L1 | At-least-once external effects | Medium | Non-idempotent downstreams may execute twice | Documented; HTTP propagates `Idempotency-Key`; script/DB handlers must be idempotent |
| L2 | No cross-region HA | High | Single PG primary = SPOF in Tier 2 | Tier 3 requires PG HA + tested failover (documented) |
| L3 | Script executor not a sandbox | Medium | Arbitrary command execution if enabled | Disabled by default; documented; containers for isolation |
| L4 | Priority is advisory only | Low | Breaks ties among same-instant due runs | Documented; not for fairness/tenancy |
| L5 | No catch-up beyond LATEST_ONLY by default | Medium | Missed slots during outage collapse to 1 | Per-job `misfirePolicy` added (SKIP/LATEST_ONLY/CATCH_UP) |
| L6 | Worker graceful drain not fully tested | Medium | SIGTERM drain path exists but not chaos-tested | Add to chaos test suite |
| L7 | No distributed tracing | Low | MDC correlation only | Deferred until external consumer exists |
| L8 | No event outbox | Low | No external consumer | Deferred |
| L9 | Structured JSON logs only in `prod` profile | Low | Dev uses human-readable | Documented |

---

## 8. Sign-Off

| Role | Name | Date | Status |
|---|---|---|---|
| Principal Architect | | | â˜ |
| Distributed Systems Engineer | | | â˜ |
| Senior Backend Engineer | | | â˜ |
| Database Architect | | | â˜ |
| Frontend Architect | | | â˜ |
| Application Security Engineer | | | â˜ |
| SRE | | | â˜ |
| DevOps Engineer | | | â˜ |
| QA Lead | | | â˜ |

---

*Updated 2026-10-18. This checklist is the final gate â€” no "complete"/"secure"/"scalable" labels without evidence.*
