# Testing Strategy

## Testing Pyramid

The project follows a testing pyramid approach with unit tests at the base, integration tests in the middle, and specialized concurrency tests at the top.

```
                    ┌────────────────────┐
                    │   Specialized ITs  │
                    │ (Docker/Testcontainers)│
                    └────────────────────┘
                              ▲
                    ┌────────────────────┐
                    │   Integration Tests│
                    │   (PostgreSQL-backed)│
                    └────────────────────┘
                              ▲
                    ┌────────────────────┐
                    │   Unit Tests       │
                    │   (JUnit 5, Mockito)│
                    └────────────────────┘
                              ▲
                    ┌────────────────────┐
                    │   Component Tests  │
                    │   (React Testing Lib)│
                    └────────────────────┘
```

## Test Layers

### 1. Unit Tests (Base of Pyramid)

**Framework**: JUnit 5 + Mockito (backend), Vitest + React Testing Library (frontend)

**Scope**: Individual methods/classes in isolation, no database connection, no external services

**Backend Example**:
```java
@Test
void shouldCalculateRetryDelay() {
    // Test RetryPolicy with specific parameters
    RetryPolicy policy = new RetryPolicy(60, 2.0, 100, 3600);
    long delay = policy.calculateDelay(attemptNumber=3);
    // Assert delay within expected range (with jitter)
}
```

**Frontend Example**:
```typescript
describe('format', () => {
    test('converts cron to readable', () => {
        expect(formatCron('0 */5 * * * *')).toBe('every 5 minutes');
    });
});
```

**Test Coverage Goals**:
- Backend: 80%+ line coverage on service layer
- Frontend: 70%+ coverage on utility functions

### 2. Integration Tests (PostgreSQL-Backed)

**Framework**: JUnit 5 + Testcontainers (PostgreSQL 16)

**Scope**: Full Spring Boot context, real database operations, transaction management

**Key Features**:
- Flyway migrations automatically applied before tests
- Transactions rolled back after each test (isolated state)
- Testcontainers for isolated PostgreSQL instance

**Backend Integration Test Example**:
```java
@IntegrationTest("flyway:flyway")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class JobServiceIT {
    @Autowired JobService jobService;
    
    @Test
    void shouldCreateJobAndMaterializeRun() {
        // Test end-to-end: create job → due run → dispatch
    }
}
```

**Test Profiles**:
- `test`: In-memory H2 (quick unit tests)
- `ci`: PostgreSQL Testcontainers (integration tests)
- `scheduler`: Active scheduler profile
- `worker`: Active worker profile

### 3. Specialized Concurrency Integration Tests

**Gated Requirement**: Docker/Testcontainers must be available

**Purpose**: Test distributed coordination, concurrent claims, race conditions, and recovery semantics

**Key Tests**:
- `RunClaimConcurrencyIT`: 9/9 tests pass - atomic claim + lease + fencing under concurrent schedulers
- `OneTimeSchedulingIT`: V13 one-time scheduling columns assertion
- `DistributedJobSchedulerApplicationTests.contextLoads`: Spring context loading

**Execution**:
```bash
./mvnw test -Dci.it=true  # Runs all including ITs (requires Docker)
```

### 4. Frontend Component Tests

**Framework**: Vitest + React Testing Library

**Scope**: Reusable UI components in isolation

**Test Files**:
- `palette.test.tsx`: Color palette component
- `ui.test.tsx`: General UI component tests

**Execution**:
```bash
cd frontend && npm test -- --run  # Runs once, no watch
```

### 5. End-to-End Tests (Playwright)

**Framework**: Playwright (browser automation)

**Scope**: Complete user workflows through the UI

**Test Files** (16 page-level tests):
- `Login.test.tsx`: Authentication flow
- `Users.test.tsx`: User management
- `Workers.test.tsx`: Worker management
- `Runs.test.tsx`: Run overview and management
- `Failures.test.tsx`: Failure and dead-letter pages
- `Attempts.test.tsx`: Attempt history
- `Signup.test.tsx`: Self-service signup
- `Overview.test.tsx`: Dashboard overview
- And more...

**Execution**:
```bash
cd frontend && npm test -- --run  # Requires browser setup
```

## Test Configuration

### Spring Boot Test Configuration

```yaml
# src/test/resources/application-test.yaml
spring:
  datasource:
    url: jdbc:postgresql://localhost:5432/job_scheduler
    username: test_user
    password: test_password
  jpa:
    hibernate:
      ddl-auto: validate
  flyway:
    enabled: true
    baseline-on-migrate: true
    baseline-version: 1
```

### Testcontainers Setup

```java
@Testcontainers
@SpringBootTest
@Container(postgres = PostgresContainer.class)
class ITClass {
    // PostgreSQL 16 container automatically managed
}
```

### Vitest Configuration

```typescript
// vite.config.ts
export default defineConfig({
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    include: ['src/**/*.test.{ts,tsx}'],
  },
});
```

## Continuous Integration

### GitHub Actions CI Workflow

```yaml
name: CI

on: [push, pull_request]

jobs:
  test:
    runs-on: ubuntu-latest
    services:
      postgres:
        image: postgres:16
        env:
          POSTGRES_USER: postgres
          POSTGRES_PASSWORD: password
        ports: ['5432:5432']
        options: >-
          >- health-cmd pg_isready -U postgres
          >- -e POSTGRES_DB=job_scheduler
    
    steps:
      - uses: actions/checkout@v4
      - name: Set up JDK 17
        uses: actions/setup-java@v3
        with:
          java-version: '17'
          distribution: 'temurin'
      - name: Cache Maven packages
        uses: actions/cache@v3
        with:
          path: ~/.m2/repository
          key: ${{ runner.os }}-maven-${{ hashFiles('pom.xml') }}
      - name: Build and test
        run: ./mvnw test -Dci.it=true
      - name: Frontend test
        run: cd frontend && npm test -- --run
      - name: Frontend lint
        run: cd frontend && npm run lint
      - name: Frontend build
        run: cd frontend && npm run build
```

### Quality Gates

| Gate | Pass Criteria |
|---|---|
| Backend build | `./mvnw compile` succeeds |
| Required tests | 198+ tests pass (19 Docker-gated skipped, 4 pre-existing unrelated) |
| Critical ITs | `RunClaimConcurrencyIT`: 9/9 pass |
| Frontend lint | 0 errors (`npm run lint`) |
| Frontend build | `npm run build` clean |
| No critical security vulns | Dependencies clean |

## Testing Best Practices

### 1. Transaction Isolation
- All integration tests use transaction rollback after each test
- Ensures test isolation without manual cleanup
- Flyway migrations applied once per test suite

### 2. Meaningful Test Data
- Use `@Sql` or test data builders for meaningful entity states
- Avoid hard-coded IDs where possible
- Use `@Testcontainers` for isolated DB

### 3. Concurrency Test Correctness
- `RunClaimConcurrencyIT` tests specifically verify:
  - Two schedulers racing for same run: loser sees RUNNING, defers
  - Fencing token prevents stale ack acceptance
  - Lease reconciler recovers expired leases correctly
- Never test concurrency with in-memory only; always use real PostgreSQL

### 4. API Contract Tests
- Controller tests validate request/response DTOs against expected schemas
- `openapi.yaml` kept in sync with controller annotations
- Contract tests catch breaking changes early

### 5. Error Path Testing
- Test failure paths: retries exhausted, lease timeout, concurrent claims
- Verify dead-letter metadata persistence
- Test override scenarios (ADMIN exhausted retry)

### 6. Frontend-Backend Contract
- Frontend API calls go through Vite proxy (`/api` → `http://localhost:8080`)
- Tests mock API responses or use real backend (Testcontainers)
- Authentication flow tested end-to-end

### 7. Performance Baseline
- No formal benchmarks in CI yet
- Metrics tracked via Prometheus/Grafana in staging
- Load testing considered for P9 future work

## Test Skipping and Gating

### Docker-Dependent Tests
```bash
# Skip Docker-gated tests
./mvnw test -Dskip.docker.tests=true

# Run only unit tests (no ITs)
./mvnw test -Dci.it=false

# Run with Docker compose up first
docker compose up -d
./mvnw test -Dci.it=true
```

### Frontend Test Skipping
```bash
# Run vitest only (no Playwright)
cd frontend && npm test -- --run --environment=jsdom

# Skip frontend tests entirely
./mvnw test -Dfrontend.tests.skip=true
```

### Feature Gating
- V16 runtime Flyway migrations: gated until Docker/Testcontainers available
- Playwright E2E: gated until browser automation configured
- Multi-tenant features: not implemented, no tests written