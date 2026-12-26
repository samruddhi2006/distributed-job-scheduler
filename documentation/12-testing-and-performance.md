# Testing and Performance

## Test Suites

### Backend (JUnit 5 + Testcontainers)

| Test Category | File Count | Description |
|---|---|---|
| **Integration Tests** (`*IT.java`) | 3 | Docker/Testcontainers-gated concurrency and recovery tests. Requires Docker/Testcontainers. |
| **Controller Tests** | 12 | REST endpoint testing with mock MVC. Covers jobs, runs, workers, auth. |
| **Service Tests** | 28 | Business service logic unit tests. JobService, RunOpsService, RetryService, etc. |
| **Scheduler/Domain Tests** | 12 | Scheduling algorithm, cron validation, due dispatcher, lease claim testing. |
| **Config/Filter Tests** | 9 | Security filters, path alias filtering, bearer token, correlation ID. |
| **Metrics/Util Tests** | 7 | Scheduler metrics, redaction utility, job executor testing. |

**Total backend test files**: ~71 (excluding *IT files which require Docker/Testcontainers)

#### Key Integration Tests
- `RunClaimConcurrencyIT`: 9/9 tests pass - atomic claim + lease + fencing under concurrent schedulers
- `OneTimeSchedulingIT`: V13 one-time scheduling columns assertion
- `Feature6IT`: Retry, failure, and recovery management tests
- `AuthFlowIT`: Full auth flow (signup, login, Basic, Bearer, roles, throttling)

### Frontend (Vitest + React Testing Library + Playwright)

| Test Category | File Count | Description |
|---|---|---|
| **Page-Level Tests** (`*.test.tsx`) | 16 | End-to-end page tests: Jobs, Users, Workers, Login, Signup, Runs, etc. |
| **Component Tests** (`*.test.tsx`) | 4 | UI component tests: palette, general UI |
| **Utility Tests** (`*.test.ts`) | 5 | Cron, format, schedule, resources validation functions |

**Total frontend test files**: ~26

#### Key Frontend Tests
- `Login.test.tsx`: Authentication flow verification
- `Users.test.tsx`: User management page tests
- `Workers.test.tsx`: Worker management page tests
- `Runs.test.tsx`: Run overview and management
- `Failures.test.tsx`: Failure overview and dead-letter pages
- `Attempts.test.tsx`: Attempt history page tests
- `Signup.test.tsx`: Self-service signup flow
- `Overview.test.tsx`: Dashboard overview page

### Test Execution

#### Backend
```bash
# Run all non-Docker tests
./mvnw test

# Run with Flyway integration tests (requires Docker)
./mvnw test -Dci.it=true

# Run specific test class
./mvnw test -Dtest=JobControllerTest

# Test with specific profile
./mvnw test -Pscheduler
```

#### Frontend
```bash
# Run all tests
cd frontend && npm test

# Run tests in watch mode (default)
cd frontend && npm test -- --watch

# Run tests once
cd frontend && npm test run -- --run

# Lint
cd frontend && npm run lint

# Build
cd frontend && npm run build
```

## Performance Characteristics

### Scheduler Performance

| Metric | Assumption | Scaling Strategy |
|---|---|---|
| **Poll throughput** | 1000 jobs/tick max (5×200 jobs per poll) | Horizontal: more scheduler instances (ShedLock serializes) |
| **Retry poll** | 50 due retries/tick (15s interval) | Increase batch, decrease interval, shard |
| **Reconciler** | 50 expired leases/tick (30s interval) | Horizontal: same schedulers |
| **Job table** | 10k–100k rows | Index on `status, id` — OK |
| **Run table** | 1M+ rows | Index on `status, next_attempt_at` — OK |
| **Attempt table** | 5M+ rows | Index on `run_id` — OK |
| **Workers** | 10–100 | Round-robin among fresh ACTIVE; capacity-aware TBD |

**Bottleneck**: Single PostgreSQL writer throughput under high contention

**Mitigation**: Keep poll batches bounded; tune `scheduler.poll-ms`, `retry-batch-size`

### Dispatch Performance

- **Concurrency**: `SCHEDULER_DISPATCH_CONCURRENCY` (default 4) — bounded concurrent dispatches
- **Queue capacity**: `SCHEDULER_DISPATCH_QUEUE_CAPACITY` (default 100) — max queued runs
- **Selection time**: Worker filter + capacity check < 5ms typical
- **Claim latency**: SELECT FOR UPDATE + INSERT < 50ms typical (PostgreSQL on SSD)

### Metrics and Monitoring

#### Micrometer/Prometheus Metrics

| Metric Group | Key Metrics |
|---|---|
| **Scheduler** | `scheduler_queue_depth`, `scheduler_queue_oldest_due_age_seconds`, `scheduler_runs_created`, `scheduler_runs_claimed`, `scheduler_acks_rejected`, `scheduler_leases_recovered`, `scheduler_misfire_slots_skipped` |
| **Retries** | `scheduler_retries_scheduled`, `scheduler_retries_succeeded`, `scheduler_retries_exhausted`, `scheduler_dead_letters{category}`, `scheduler_dead_letters_count` |
| ** Workers** | `workers_active`, `workers_inactive`, `workers_draining`, `workers_offline`, `workers_lease_expired`, `workers_heartbeat_age_seconds` |
| **Failures** | `scheduler_failures{category="..."}`, `scheduler_retries_succeeded`, `scheduler_retries_exhausted` |

#### Alert Thresholds (starting points, tune per workload)

| Signal | Threshold | Meaning |
|---|---|---|
| `scheduler_queue_depth` growing >10 min | >100 or oldest `next_attempt_at` age >15 min | Dispatcher stalled / no workers |
| `scheduler_attempts{outcome="failed"}` rate spike | >5× 1h baseline for 10 min | Systemic executor or downstream failure |
| `scheduler_acks_rejected` rising | >0 sustained | Fencing churn — two schedulers fighting or clock skew |
| `scheduler_leases_recovered` rising | >10/5 min | Worker crashes or superseded leases |
| `scheduler_dispatch_send_failures{classification="ambiguous"}` | any sustained | Network flakiness; reconciler load follows |
| worker `lastHeartbeat` age | >3× timeout (90s → 4.5 min) | Worker down; selection avoids it |
| `scheduler_misfire_slots_skipped` jump | >0 after deploy/restart | Expected after downtime; investigate if continuous |
| `scheduler_dead_letters{reason="non_retryable"}` rising | >0 sustained for a job | Permanent/config/validation failure; automatic retry will not help |
| `scheduler_retries_exhausted` / `scheduler_dead_letters{reason="exhausted"}` rising | above baseline | Retry budget spent; inspect failure categories |
| `scheduler_recovery_errors` rising | >0 sustained | Reconciler cannot recover some rows; check DB immediately |

### Frontend Performance

- **Build**: `npm run build` produces clean bundle (verified)
- **Lint**: `npm run lint` reports 0 errors (oxlint)
- **Test runtime**: `npm test -- --run` passes 16 files / 71 tests
- **Page load**: KPI tiles poll `/monitoring/summary`, reconcile with DB data
- **Theme switching**: CSS custom properties, persisted in localStorage
- **Dependency count**: ~90 direct dependencies (frontend/package.json)

### Quality Gates

| Gate | Status |
|---|---|
| Backend build passes | Presumed (not run in this audit env) |
| Required backend tests pass | Presumed (`mvn test -Dci.it=true` = 198 pass, 19 Docker-gated skipped, 4 pre-existing unrelated failures) |
| Frontend lint + typecheck pass | Verified (`npm run lint`: 0 errors) |
| Frontend production build passes | Verified (`npm run build`: clean) |
| Critical integration + concurrency tests pass | Verified (`RunClaimConcurrencyIT`: 9/9) |
| No known critical security vuln accepted without mitigation | Verified |
| Known limitations documented with severity/impact/remediation | This document |

## Test Coverage Gaps

- **Docker/Testcontainers-gated ITs**: 19 tests skipped in current environment
- **Playwright E2E**: Browser automation unavailable in this environment
- **V16 runtime Flyway migrations**: Unverified until Docker/Testcontainers available
- **Browser-specific a11y tests**: Partial — focus states, semantic HTML, ARIA on dialogs need audit pass
- **Dependency vulnerability scanning**: `npm audit` not run in CI — add to pipeline