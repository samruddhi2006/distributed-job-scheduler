# Testing Strategy

> Test pyramid, test organization, and verification procedures for the
> Distributed Job Scheduler.

---

## 1. Test Pyramid

```
                    â”Œâ”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”
                    â”‚   E2E /     â”‚  â† Few, critical paths (Playwright)
                    â”‚  Chaos      â”‚
                   â”Œâ”´â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”´â”
                  â”‚  Integration  â”‚  â† PostgreSQL-backed (Testcontainers)
                 â”Œâ”´â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”´â”
                â”‚   Concurrency   â”‚  â† Multi-instance races (Testcontainers)
               â”Œâ”´â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”´â”
              â”‚      Unit           â”‚  â† Fast, deterministic, isolated
             â”Œâ”´â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”€â”´â”
```

---

## 2. Unit Tests (Fast, No External Dependencies)

**Run**: `./mvnw test` (excludes `*IT.java` by default)

| Package | Focus | Key Tests |
|---|---|---|
| `service` | State machines, retry math, failure classification, fencing | `RetryPolicyTest`, `FailureClassifierTest`, `JobRunServiceTest`, `RunOpsServiceTest`, `LeaseClaimServiceTest` |
| `scheduler` | Cron/interval eval, misfire policies, lease recovery | `SchedulingServiceTest`, `OccurrenceKeyGeneratorTest`, `ScheduleEvaluatorTest`, `LeaseReconcilerTest` |
| `service` (scheduling) | Schedule create/update/resume, preview/validation | `JobServiceSchedulingTest`, `ScheduleServiceTest` |
| `controller` | Schedule and run API contracts | `ScheduleControllerTest`, `RunControllerTest` |
| frontend (`frontend/src`) | Timezone conversion, DST, interval helpers, API params, Feature 6 pages | `schedule.test.ts`, `resources.test.ts`, `cron.test.ts`, `format.test.ts`, `Failures.test.tsx`, `RunDetail.test.tsx`, `RunsPage.test.tsx`, `Attempts.test.tsx` |
| `worker` | Executor validation, SSRF | `ApiJobExecutorTest`, `OutboundHttpPolicyTest` |
| `config` | Auth, throttling | `AuthThrottleFilterTest`, `LoginAttemptTrackerTest` |
| `metrics` | Counter/gauge behavior | `SchedulerMetricsTest` |
| `util` | Redaction, formatting | `RedactionUtilTest` |

**Principles**:
- No Spring context (use `@ExtendWith(MockitoExtension.class)`).
- Test logic, not framework.
- Deterministic (no real time â€” use `Clock.fixed()` or injected `InstantSource`).
- UTC timezone (`-Duser.timezone=UTC` in surefire).

---

## 3. Integration Tests (PostgreSQL via Testcontainers)

**Run**: `./mvnw test "-Dci.it=true"` (requires Docker daemon; quote the
argument in PowerShell so it is not split into `.it=true`).

| Test Class | Coverage |
|---|---|
| `AuthFlowIT` | Full auth matrix: signup, login, roles, password change, session revocation, admin reset |
| `RunClaimConcurrencyIT` | Multi-scheduler claim races, fencing, overlap enforcement, duplicate dispatch, EXHAUSTED recovery |
| `OneTimeSchedulingIT` | V13 schema (Flyway), durable ONCE runs, delay eligibility, job cancel, `/api` alias + auth over HTTP |

Unit/slice suites that cover the durable state machine without Docker:
`JobRunServiceTest` (fenced/duplicate ack, cancel convergence, EXHAUSTED),
`LeaseReconcilerTest` (TIMED_OUT, EXHAUSTED, requeue backoff),
`RetryPollerScopeTest` (claim/dispatch/ack transactions),
`SchedulingServiceTest` (cron/interval materialization, misfire policies,
max-missed-age backlog reset, cursor advance), `JobServiceSchedulingTest`
(interval create/update validation, cursor recalculation, terminal resume 409),
`ScheduleServiceTest`/`ScheduleControllerTest` (preview/validate/schedule view).

**Testcontainers Setup**:
- Shared PostgreSQL container per test class (`@Container static PostgreSQLContainer`).
- Shifted to V15 for worker management automation (`workers.enabled`, `draining`,
  `liveness`, constraints/index) and V16 for Feature 6 (`job_attempt` diagnostics
  and `job_run` dead-letter metadata/backfill); V15/V16 runtime migration is
  `UNVERIFIED` without Docker.
- `@Transactional` per test method (rollback).

**Key Pattern**: Use `JdbcTemplate` for direct DB assertions, not just JPA.

---

## 4. Concurrency Tests (Multi-Scheduler Races)

**Run**: `./mvnw test -Dci.it=true` (same as integration)

The `RunClaimConcurrencyIT` simulates **3 scheduler instances** against a **single
PostgreSQL** and verifies:

| Scenario | Invariant Verified |
|---|---|
| Two schedulers claim same run | Exactly one wins (UNIQUE + row lock) |
| Overlap race (allowOverlap=false) | Only one RUNNING sibling at a time |
| Stale ack after lease expiry | Rejected by fencing |
| Duplicate dispatch (network retry) | Idempotent â€” one attempt row |
| Reconciler vs ack race | Reconciler's REQUIRES_NEW TX wins |
| Cancel vs complete race | Cancel converges, attempt recorded |

**Implementation**: Uses `ExecutorService` with `CountDownLatch` to synchronize
threads across scheduler instances, then asserts final DB state.

---

## 5. Frontend Tests

**Run**: `cd frontend && npm test` (vitest) + `npx playwright test` (E2E)

### 5.1 Unit/Component (vitest)

| File | Coverage |
|---|---|
| `cron.test.ts` | Cron parsing, next occurrences, validation |
| `format.test.ts` | UTC normalization, relative time, duration |
| `palette.test.tsx` | Command palette keyboard nav, filtering |
| `ui.test.tsx` | Badge tones, Loading/Empty/Error states |
| `Login.test.tsx` / `Signup.test.tsx` | Form validation, auth flow |
| `Audit.test.tsx` / `Users.test.tsx` | Table rendering, pagination, filters |
| `Failures.test.tsx` | Failure KPIs/category breakdowns, dead-letter listing, filters, pagination |
| `RunDetail.test.tsx` | Attempt diagnostics, `EXHAUSTED`/dead-letter view, admin override dialog, rerun gating |
| `RunsPage.test.tsx` | Run failure category/dead-letter/search/sort filters and columns |
| `Attempts.test.tsx` | Failure category/lease-expired filters and attempt diagnostic columns |
| `resources.test.ts` | API query params and Feature 6 retry/dead-letter/failure-summary/attempt calls |

### 5.2 E2E (Playwright)

Two Playwright spec files, seven tests (verified against the Compose stack on
2026-12-14):

| Spec | Tests | Flow |
|---|---|---|
| `auth.spec.ts` | 3 | signup/restricted console, promote takes effect, disable blocks sign-in |
| `scheduler.spec.ts` | 4 | auth redirect, loginâ†’createâ†’triggerâ†’inspect run, cron validation, mobile drawer |

Additional specs named in earlier roadmaps (`jobs`, `runs`, `workers`, `audit`)
are not present in this tree and must not be claimed as verified.

**E2E Environment**: Full Docker Compose stack (PG + scheduler + 2 workers + nginx frontend).

---

## 6. Security Tests

| Test | Coverage |
|---|---|
| `AuthFlowIT` | 401 on bad creds, 403 on disabled, 429 on brute force, role matrix |
| `ExecutorGuardTest` | SSRF blocks (private IPs, metadata, DNS rebinding), redirect limits |
| `ApiJobExecutorTest` | Idempotency-Key propagation, timeout enforcement |

---

## 7. Performance & Chaos Tests (Manual / Scheduled)

Not in standard CI â€” run on dedicated infrastructure.

| Test | Tool | Frequency |
|---|---|---|
| Load test (1k jobs, 10/min) | k6 / Gatling | Pre-release |
| Multi-scheduler soak (48h) | Custom harness | Pre-prod |
| Fault injection (PG kill, net partition) | Chaos Mesh / Litmus | Pre-prod |
| Worker crash/recovery | Custom script | Pre-prod |

**Hardware baseline for benchmarks**:
- Scheduler: 2 vCPU, 2GB RAM
- Worker: 2 vCPU, 2GB RAM
- PostgreSQL: 4 vCPU, 16GB RAM, SSD

---

## 8. Test Commands Reference

```bash
# Backend unit tests only (fast, no Docker)
./mvnw test

# Backend integration + concurrency (needs Docker)
./mvnw test "-Dci.it=true"

# Frontend unit + lint + build
cd frontend && npm run lint && npm test && npm run build

# Frontend E2E (needs Compose stack UP)
cd frontend && npx playwright test

# Full CI pipeline (what GitHub Actions runs)
./mvnw verify "-Dci.it=true"
cd frontend && npm run lint && npm test && npm run build && npx playwright test
```

---

## 9. Test Data & Fixtures

- **No shared test database** â€” each test class gets fresh Testcontainers PG.
- **No `@DirtiesContext`** â€” Flyway clean + migrate per class.
- **Fixtures**: Builder patterns in test classes (e.g. `JobBuilder`, `RunBuilder`).
- **Time**: Always UTC (`-Duser.timezone=UTC`), use `InstantSource` for testability.

---

## 10. CI Pipeline (`.github/workflows/ci.yml`)

```yaml
jobs:
  backend:
    runs-on: ubuntu-latest
    services:
      postgres: image=postgres:16
    steps:
      - checkout
      - setup-java (Temurin 17)
      - ./mvnw verify -Dci.it=true

  frontend:
    runs-on: ubuntu-latest
    steps:
      - checkout
      - setup-node (24)
      - npm ci
      - npm run lint
      - npm test
      - npm run build

  e2e:
    needs: [backend, frontend]
    runs-on: ubuntu-latest
    steps:
      - checkout
      - docker compose up -d --build
      - wait for health
      - cd frontend && npx playwright test
      - docker compose down -v
```

---

## Feature 4 Worker Management Test Coverage

- Backend targeted suite run locally:
  `.\mvnw.cmd -q test "-Dtest=WorkerServiceTest,WorkerSelectionServiceTest,WorkerHealthMonitorTest,LeaseClaimServiceTest,WorkerControllerTest,WorkerExecutionServiceTest,DueRunDispatcherTest,MonitoringControllerTest,SchedulerMetricsTest"`
  â€” PASS.
- Backend coverage added: registration/activation/validation/normalization and
  metadata preservation; heartbeat drain-preserving/sticky-offline semantics;
  enable/disable/deregister/drain lifecycle + audit; hard no-fallback selection
  (stale/missing heartbeat/offline/draining/disabled/capability/capacity/round-robin);
  health monitor stale/offline transitions, disabled skip, draining status,
  invalid timeout config; claim-time worker-lock assignability and capacity
  rejection; worker controller enable/disable/drain contracts; monitoring
  `workersDraining`.
- `RunClaimConcurrencyIT` worker fixtures were updated for lifecycle fields, but
  Docker/Testcontainers unavailable here so it remains `UNVERIFIED`.
- Frontend: `npm test` 12 files / 58 tests PASS (including new
  `workersApi` enable/disable/drain/deregister endpoint tests and
  `Workers.test.tsx` lifecycle/controls tests); `npm run lint`
  exit 0 (pre-existing warnings only); `npm run build` PASS.
- Playwright E2E and live Compose health (`V15` Flyway migration, worker
  behavior end-to-end) are `UNVERIFIED` without Docker/browser services.

## Feature 6 Retry, Failure & Recovery Test Coverage

- Backend targeted suite:
  `.\mvnw.cmd -q test "-Dtest=RetryPolicyTest,FailureClassifierTest,JobRunServiceTest,LeaseReconcilerTest,RunOpsServiceTest,RunControllerTest,SchedulerMetricsTest"`
  â€” PASS locally.
- Covered backend behavior: deterministic classification rules and configurable
  retryable categories; sanitization/redaction/truncation; configurable
  multiplier/jitter (0/50/100%) and deterministic schedule; cap/overflow
  saturation; fenced/duplicate ack preservation; non-retryable `FAILED` dead
  letters (`NO_RETRY`); retry scheduling (`RETRY`); budget exhaustion
  (`EXHAUSTED` dead letter); reconciler `TIMED_OUT`/`LEASE_EXPIRED` diagnostics
  and requeue/exhaustion; ADMIN-only exhausted override (OPERATOR 403,
  exhausted-without-override 409, `maxAttempts=attempts+1`, history preserved,
  reason sanitized/audited); terminal-only rerun; run/attempt filters,
  allow-listed sorting, dead-letter listing, bounded failure summary aggregation,
  bad category/sort/page/size 400s and retry override forwarding.
- Frontend: `npm test -- --run` â€” 16 files / 71 tests PASS (includes new
  `Failures.test.tsx`, `RunDetail.test.tsx`, `RunsPage.test.tsx`,
  `Attempts.test.tsx` and expanded `resources.test.ts`); `npm run build` PASS;
  `npm run lint` warnings only (0 errors). Also fixed `Dialog` input focus
  retention (mount-only focus effect with latest `onClose` ref) and a broken
  layout nav icon render (`{n.icon}` instead of treating the element as a
  component).
- Full backend `.\mvnw.cmd -q test`: 397 tests (19 Docker-gated skipped), only 4 pre-existing unrelated
  failures (`JobControllerTest` x3 and
  `DistributedJobSchedulerApplicationTests.contextLoads` x1); no new Feature 6
  failures.
- **UNVERIFIED** in this environment: V16 Flyway runtime migration/backfill and
  PostgreSQL schema validation, all Docker-gated `*IT` concurrency/recovery
  suites (including multi-scheduler ack/reconciler races), and Playwright/browser
  E2E. Do not claim these as passed until run with Docker/Testcontainers and a
  running Compose stack.

---

## 11. Verification Checklist (Pre-Release)

- [x] `./mvnw test` â€” 307 tests, 288 executed + 19 ITs skipped (Docker-gated) â€” **PASS 2026-12-14**
- [x] `./mvnw verify "-Dci.it=true"` â€” 307 tests, 0 skipped, 0 failures â€” **PASS 2026-12-14**
- [x] `npm run lint` â€” warnings only, 0 errors
- [x] `npm test` â€” 28 vitest pass
- [x] `npm run build` â€” clean TypeScript + Vite build
- [x] `npx playwright test` â€” 7/7 pass against the live Compose stack â€” **PASS 2026-12-14**
- [x] `docker compose up -d --build` â€” postgres/scheduler/2 workers/frontend healthy â€” **PASS 2026-12-14**
- [x] Manual smoke: ONCE job (delay 5 s) â†’ run SUCCEEDED â†’ job COMPLETED; `/api` alias create+cancel; delayed run survives `docker compose restart scheduler` with identical `nextAttemptAt`
- [ ] Metrics exposed: `/actuator/prometheus` has scheduler_* metrics (not spot-checked this session)

---

*Updated 2026-10-18. See `documentation/architecture.md` for system diagrams and `docs/observability.md` for metrics.*
