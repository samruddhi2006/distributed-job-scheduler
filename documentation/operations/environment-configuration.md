# Development Setup

## Prerequisites

| Tool | Version used | Check |
|---|---|---|
| Docker Desktop (Compose v2) | 29.x | `docker compose version` |
| Java (only for local backend dev) | 17 (Temurin) | `java -version` |
| Node.js (only for local frontend dev) | 24 | `node --version` |
| curl | any | `curl --version` |

No paid services. No cloud accounts. Everything runs on localhost.

## First Boot with Docker (the normal way to run it)

### Step 1 â€” Secrets and the first admin account

Accounts live in the database (V9 `app_users`): BCrypt hashes, two roles (`ADMIN`, `OPERATOR`). The environment admin below is seeded as the first ADMIN on first boot; after that the DB is authoritative. Signup is open by default (`ALLOW_SIGNUP=false` to close it) and creates OPERATORs â€” and if signups arrive before any account exists, the FIRST account becomes ADMIN so a fresh deployment is never locked out. Never commit the real file (git-ignored).

**`.env` copy**:

```env
# Copy to .env (never commit real secrets)
DB_URL=
DB_USER=
DB_PASS=
APP_ADMIN_USER=
APP_ADMIN_PASS=
WORKER_TOKEN=
# Cutover gate: legacy (default) | shadow | durable. See documentation/cutover.md.
DISPATCH_MODE=
# Host port for the compose PostgreSQL (5432 taken by native service on this machine)
DJS_PG_HOST_PORT=55432
```

### Step 2 â€” Start the compose stack

```powershell
docker compose up -d --build
```

Wait for services to become healthy:

```powershell
# Check PostgreSQL
docker compose ps

# Check scheduler health
curl http://localhost:8080/actuator/health

# Check frontend accessibility
open http://localhost:3000
```

### Step 3 â€” Default credentials

| Role | Username | Password |
|---|---|---|
| ADMIN | admin | admin123 |
| OPERATOR | (created via signup) | - |

### Step 4 â€” Verify services are running

```powershell
# Scheduler health endpoint
curl http://localhost:8080/actuator/health

# Frontend accessible at http://localhost:3000

# PostgreSQL connectivity
docker exec -i distributed-job-scheduler-postgres-1 pg_isready -U postgres -d job_scheduler
```

## Backend Development (local, without Docker)

### Building

```powershell
cd distributed-job-scheduler
./mvnw clean package -DskipTests
```

### Running locally

```powershell
# Scheduler profile
./mvnw spring-boot:run -Dspring.profiles.active=scheduler

# Worker profile
./mvnw spring-boot:run -Dspring.profiles.active=worker
```

### Running tests

```powershell
# Unit tests (no Docker required)
./mvnw test

# Integration tests (requires Docker/Testcontainers)
./mvnw test -Dci.it=true
```

## Frontend Development (local, without Docker)

### Installing dependencies

```powershell
cd distributed-job-scheduler/frontend
npm install
```

### Running the development server

```powershell
npm run dev
```

The frontend will be available at `http://localhost:5173`.

### Running tests

```powershell
npm test          # vitest unit tests
npm run lint      # oxlint linting
npm run build     # tsc -b && vite build (production build)
```

Current Feature 6 local verification (Docker/Playwright unavailable here):
backend full `.\mvnw.cmd -q test` = 397 tests with only 4 pre-existing unrelated
failures (`JobControllerTest` x3, `DistributedJobSchedulerApplicationTests.contextLoads` x1);
targeted retry/failure/run/reconciler/controller suites pass. Frontend
`npm test -- --run` = 16 files / 71 tests pass, `npm run build` passes,
`npm run lint` = warnings only (0 errors). PostgreSQL migration/concurrency ITs
and Playwright E2E remain **UNVERIFIED**. See `docs/FEATURE_6_IMPLEMENTATION_REPORT.md`.

### API Base URL

The frontend communicates with the backend at `http://localhost:8080` (configured via `VITE_API_BASE_URL` in `.env` or defaulted in `api/client.ts`).

## Database Migration Management

Flyway migrations are located in `src/main/resources/db/migration/`. The baseline is V1__baseline and the latest is V16__failure_recovery (Feature 6: additive attempt diagnostics + run dead-letter metadata/backfill). To add a new migration:

1. Create a new VNN__description.sql file in the migration directory
2. Run `./mvnw flyway:migrate` to apply

## ShedLock Configuration

The scheduler uses ShedLock for distributed locking. The lock name is `jobPoll`. To configure:

```yaml
# application.yaml
shedlock:
  lock-table: shedlock
  multiplier: 30  # lock refresh interval in seconds
```

## Worker Configuration

Workers are configured via `SPRING_PROFILES_ACTIVE=worker` and the following environment variables:

- `DB_URL`: JDBC connection string
- `DB_USER`: database user
- `DB_PASS`: database password
- `WORKER_NAME`: unique worker identifier
- `WORKER_PORT`: HTTP port for the worker (8081 or 8082)
- `WORKER_TOKEN`: token for scheduler-worker authentication
- `WORKER_HTTP_ALLOWLIST`: comma-separated list of allowed hosts (e.g., `scheduler`)

## Retry, Failure & Recovery Configuration (Feature 6)

Defaults live in `application.yaml` under `retry:`; override with environment variables:

| Property | Env var | Default | Notes |
|---|---|---|---|
| `retry.base-delay-seconds` | `RETRY_BASE_DELAY_S` | 60 | Per-job `retryDelaySeconds` overrides the base |
| `retry.max-delay-seconds` | `RETRY_MAX_DELAY_S` | 3600 | Global cap on exponential bound/delay |
| `retry.multiplier` | `RETRY_MULTIPLIER` | 2.0 | Growth factor (`>= 1.0`; invalid falls back to 2.0) |
| `retry.jitter-percent` | `RETRY_JITTER_PERCENT` | 100 | Randomized fraction of bound; 100 = full jitter, 0 = deterministic |
| `retry.retryable-categories` | `RETRY_RETRYABLE_CATEGORIES` | `TRANSIENT,TIMEOUT,WORKER_UNAVAILABLE,LEASE_EXPIRED,EXECUTION_ERROR,UNKNOWN` | Comma-separated `FailureCategory` names retried automatically; unknown names fail startup |
| `retry.max-error-length` | `RETRY_MAX_ERROR_LENGTH` | 512 | Sanitized/truncated error and dead-letter reason length |

Retry details, classification rules and dead-letter/admin override behavior are in
`documentation/retries-and-recovery.md`. Adding `V16` requires Docker/PostgreSQL to verify
runtime migration; never edit applied V1-V15 migrations or enable `ddl-auto=update`.

## Cutover Modes

The system supports three dispatch modes, configured via `DISPATCH_MODE`:

- **legacy**: Old `job_execution` dispatcher, rollback only
- **shadow**: Materializes occurrence runs for comparison; never executes
- **durable** (default): Run/attempt engine executes work with lease/fencing/reconciler

See `documentation/cutover.md` for detailed mode comparisons.
