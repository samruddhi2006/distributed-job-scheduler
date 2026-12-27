# FlowOps — Quick Start

A beginner-friendly guide to setting up, running, and verifying the FlowOps distributed job scheduler locally on Windows 11.

---

## 1. What is FlowOps?

FlowOps is a distributed job scheduler built with Spring Boot (Java 17) and a React + TypeScript frontend. It separates **scheduling** (deciding when jobs run) from **execution** (workers running the jobs). Key components:

- **Scheduler** (Spring Boot app): detects due jobs, claims them, dispatches execution requests to workers via HTTP
- **Workers** (Spring Boot apps): receive execution requests, select the appropriate JobExecutor (API, Script, Database), execute the job, and return success/failure
- **Database** (PostgreSQL 16): stores job definitions, execution history, worker heartbeats, and retry state
- **Frontend** (React): operations console for job management, worker monitoring, execution history, and manual trigger

After following this guide, you will have:

- Backend API running at `http://127.0.0.1:8080`
- Frontend UI at `http://127.0.0.1:8080` (via Nginx reverse proxy) or `http://127.0.0.1:5173` (direct Vite dev server)
- PostgreSQL database running and migrated
- Worker processes registered and able to receive execution requests
- Ability to create jobs, trigger execution, and view results

---

## 2. Prerequisites

### Required Software (verify versions)

| Tool | Minimum Version | Verification Command (PowerShell) |
|---|---|---|
| **Windows 11** | — | `ver` |
| **Java** | 17 | `java -version` (must show `17.x.x`) |
| **Maven** | 3.6+ (Wrapper included) | `mvn -version` or `.\mvnw -version` |
| **Node.js** | 22.12.0 | `node --version` (must be >= 22.12.0) |
| **npm** | 10.x | `npm --version` |
| **Git** | — | `git --version` |
| **PostgreSQL 16** | 16.x (local or Docker) | `psql --version` or Docker image check |
| **Docker Desktop** | 4.x+ (for Docker Compose) | `docker --version` & `docker compose version` |

### Optional Tools

- **Playwright** for browser E2E tests (`npm run test` in frontend)
- **Liquibase/Flyway** CLI (Flyway is embedded via Maven)
- **OpenAPI validator** (`npx @redocly/cli`)

> **Note:** If you are running behind a firewall or without Docker, you can run the backend and frontend separately (see Sections 6 and 7). Docker Compose (Section 8) is the easiest all-in-one approach if Docker is available.

---

## 3. Clone the Repository

Open PowerShell and run:

```powershell
git clone https://github.com/samruddhi2006/distributed-job-scheduler.git
cd distributed-job-scheduler
git checkout release/flowops-deployment-ready
```

Verify the current branch:

```powershell
git branch --show-current
# Should output: release/flowops-deployment-ready
```

---

## 4. Environment Configuration

The application uses environment variables for configuration. There are three categories:

### Required Variables (must be set for the application to start)

| Variable | Default (dev) | Description |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/job_scheduler` | PostgreSQL JDBC URL |
| `DB_USER` | `postgres` | Database user |
| `DB_PASS` | `admin` | Database password |
| `APP_ADMIN_USER` | `admin` | Admin username (first account becomes ADMIN if DB is empty) |
| `APP_ADMIN_PASS` | `admin123` | Admin password |
| `WORKER_TOKEN` | `dev-worker-token-cutoff-2026` | Token workers use to authenticate with the scheduler |
| `DISPATCH_MODE` | `durable` | Execution mode: `durable` (default), `shadow`, or `legacy` |

> **Important:** The `.env` file in the repository root contains development defaults. **Never commit real secrets.** The `REQUIRE_STRONG_SECRETS` flag (default `false` in dev) controls whether the app starts with default credentials. In production, set `REQUIRE_STRONG_SECRETS=true` and generate proper secrets.

### Where to set variables

- **Local backend only** (Sections 6/7): set as PowerShell environment variables or in a `.env` file in the project root
- **Docker Compose** (Section 8): set in the `.env` file (already copied to compose via `env_file`)

### Sample `.env` file (copy and modify)

```powershell
# 1. Copy this file
copy .env.example .env

# 2. Modify the values below for your environment
# Do NOT commit the .env file to version control

DB_URL=jdbc:postgresql://localhost:5432/job_scheduler
DB_USER=postgres
DB_PASS=admin
APP_ADMIN_USER=admin
APP_ADMIN_PASS=admin123
WORKER_TOKEN=dev-worker-token-cutoff-2026
DISPATCH_MODE=durable
```

> **Development warning:** The defaults above (`admin/admin123`, `dev-worker-token-cutoff-2026`) are **not safe for production**. Set `REQUIRE_STRONG_SECRETS=true` and provide non-default values before deploying to production.

---

## 5. Database Setup

FlowOps uses **Flyway** for database migration management. The project supports migrations V1 through V17.

### 5.1 Create the PostgreSQL database (if running locally, not Docker)

```powershell
# Start PostgreSQL if not already running
# If using Docker Compose, skip this (see Section 8)
# If native PostgreSQL:
#   - Ensure PostgreSQL 16 is running on port 5432
#   - Create the database: CREATE DATABASE job_scheduler;
#   - Create user: CREATE USER postgres WITH PASSWORD 'admin';
#   - Grant permissions: GRANT ALL PRIVILEGES ON DATABASE job_scheduler TO postgres;
```

### 5.2 Configure the connection

The backend reads `DB_URL`, `DB_USER`, and `DB_PASSWORD` from environment variables. The default `application.yaml` sets:

```
spring.datasource.url: jdbc:postgresql://localhost:5432/job_scheduler
spring.datasource.username: postgres
spring.datasource.password: admin
```

If using the `.env` file, these are automatically loaded by Spring Boot.

### 5.3 Apply Flyway migrations

Flyway runs automatically on application startup. To run manually:

```powershell
# From the project root
.\mvnw flyway:migrate
# Or with specific profile
.\mvnw flyway:migrate -Dspring.profiles.active=scheduler
```

### 5.4 Verify migration success

```powershell
# Check Flyway status
.\mvnw flyway:info

# Expected output should show:
# +----+---------------------+----------+----------+--------------------------+
# | Version| Description       | Type     | Status   | Instected schema version |
# +----+---------------------+----------+----------+--------------------------+
# |     1| Initial migration   | Baseline | Success  | 1                        |
# |     2| ...                 |          |          |                          |
# |    17| ...                 |          |          |                          |
# +----+---------------------+----------+----------+--------------------------+
```

Alternatively, query PostgreSQL directly:

```powershell
psql "jdbc:postgresql://localhost:5432/job_scheduler -U postgres"
SELECT * FROM flyway_schema_history ORDER BY installed_rank;
```

### 5.5 Troubleshooting database errors

| Error | Likely Cause | Fix |
|---|---|---|
| `Communications link failure` | PostgreSQL not running or wrong host/port | Start PostgreSQL; verify `DB_URL` host/port |
| `Access denied for user` | Wrong `DB_USER`/`DB_PASSWORD` | Fix credentials in `.env` or environment variables |
| `Flyway validation failed` | Migrations out of sync or corrupted | Run `.\mvnw flyway:clean` then `.\mvnw flyway:migrate` (destructive) |
| `SQL state 42P07` (already exists) | Database already has tables from a prior run | Ensure Flyway baseline version is correct; use `baseline-on-migrate:true` (default) |

> **Do not manually create tables.** Flyway manages all schema. If you need to reset, use `.\mvnw flyway:migrate -Dflyway.baseline-on-migrate=true` (default) or consult the troubleshooting section.

---

## 6. Start the Backend (Local Development)

### 6.1 Open a PowerShell terminal

```powershell
# Navigate to the backend directory
cd D:\Projects\distributed-job-scheduler\distributed-job-scheduler
```

### 6.2 Configure environment variables

If you have a `.env` file, PowerShell can load it:

```powershell
# Load environment variables from .env file
Get-Content .env | ForEach-Object { $env:($_.split('=')[0].trim()) = $_.split('=')[1].trim() }
```

Or set variables individually:

```powershell
$env:DB_URL = "jdbc:postgresql://localhost:5432/job_scheduler"
$env:DB_USER = "postgres"
$env:DB_PASS = "admin"
$env:APP_ADMIN_USER = "admin"
$env:APP_ADMIN_PASS = "admin123"
$env:WORKER_TOKEN = "dev-worker-token-cutoff-2026"
$env:DISPATCH_MODE = "durable"
```

### 6.3 Start Spring Boot using Maven Wrapper

```powershell
# Start the scheduler backend
.\mvnw spring-boot:run
```

> **Alternative:** `.\mvnw -Dspring.profiles.active=scheduler spring-boot:run`

The `-Dspring.profiles.active=scheduler` profile is already the default; you can omit it.

### 6.4 Identify the backend port

The backend starts on port **8080** (configured in `application.yaml`: `server.port: 8080`).

### 6.5 Verify startup

Wait for the Maven build to complete and see the Spring Boot banner. The application should start without errors.

### 6.6 Access the health endpoint

```powershell
# Check backend health (requires no auth or admin creds)
curl http://127.0.0.1:8080/actuator/health
# Or using PowerShell:
Invoke-RestMethod http://127.0.0.1:8080/actuator/health
```

Expected (简略):

```json
{"status":"UP","components":{"database":{"status":"UP"}}}
```

If `show-details: when-authorized` is set (default), you may need to authenticate:

```powershell
Invoke-RestMethod -Uri http://127.0.0.1:8080/actuator/health -Headers @{"Authorization"="Basic $([Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes('admin:admin123')))"}
```

---

## 7. Start the Frontend (Local Development)

### 7.1 Open a second PowerShell terminal

```powershell
# Navigate to the frontend directory
cd D:\Projects\distributed-job-scheduler\distributed-job-scheduler\frontend
```

### 7.2 Install dependencies (using existing lockfile)

```powershell
npm ci
# Or if npm ci fails:
npm install
```

> **Do not modify** `package.json` or `package-lock.json`.

### 7.3 Start the Vite development server

```powershell
npm run dev
```

The Vite dev server starts at `http://localhost:5173`.

### 7.4 Frontend-to-backend API connection

The Vite config proxies `/api` requests to `http://localhost:8080` (see `frontend/vite.config.ts`). This means:

- The frontend at `http://localhost:5173` can call `/api/jobs`, `/api/runs`, etc.
- The browser automatically forwards these to the backend
- No CORS configuration needed (same-origin via proxy)

If you get API connection errors:

1. **Backend not running?** Start the backend (Section 6) and verify the health endpoint.
2. **Port mismatch?** Ensure backend is on port 8080 and Vite proxy targets `http://localhost:8080`.
3. **Network/firewall?** Try accessing `http://127.0.0.1:5173/api/jobs` directly in the browser.

### 7.5 Access the frontend UI

Open your browser at `http://localhost:5173`.

> **Note:** If using Docker Compose (Section 8), the frontend is served via Nginx at `http://127.0.0.1:8080` and the Vite dev server is NOT needed.

---

## 8. Start the Complete Application Using Docker

If Docker Desktop is running, the easiest approach is to use Docker Compose.

### 8.1 Ensure Docker Desktop is running

```powershell
docker ps
# Should show running containers
```

### 8.2 Copy and configure the .env file

```powershell
copy .env.example .env
# Edit .env as described in Section 4
```

### 8.3 Start all services

```powershell
# From the project root
docker compose up -d --build
```

This starts 5 services:

| Service | Ports | Description |
|---|---|---|
| **postgres** | 5432 (internal only) | PostgreSQL 16, database `job_scheduler` |
| **nginx** | 127.0.0.1:8080 → 80 | Reverse proxy, serves frontend, proxies `/api` → scheduler |
| **scheduler** | 8080 (internal only) | Spring Boot scheduler app |
| **worker-1** | 8081 (internal only) | Worker 1 |
| **worker-2** | 8081 (internal only) | Worker 2 |

### 8.4 Verify service status

```powershell
docker compose ps
# Should show all 5 services with "healthy" or "running" status
```

### 8.5 View service logs

```powershell
# View logs for all services
docker compose logs

# View logs for a specific service (e.g., scheduler)
docker compose logs scheduler

# View logs for a specific service (e.g., postgres)
docker compose logs postgres
```

### 8.6 Access the application

- **Frontend UI:** `http://127.0.0.1:8080` (Nginx reverse proxy)
- **Backend API:** `http://127.0.0.1:8080/api/...` (directly, or via `/api` proxy from frontend)
- **PostgreSQL:** `jdbc:postgresql://localhost:55432/job_scheduler` (if `DJS_PG_HOST_PORT=55432` in `.env`, otherwise internal Docker network)

> **To expose PostgreSQL locally:** Set `DJS_PG_HOST_PORT=55432` in `.env`. This maps `127.0.0.1:55432 → 5432` inside the Docker network.

### 8.7 Stop the services

```powershell
docker compose down
# Stops and removes containers, but preserves volumes (data persists)

# To also remove volumes (destructive - DO NOT do for production data):
# docker compose down -v
```

> **Do not run `docker compose down -v`** unless you intend to delete the database. The compose file defines a named volume `pgdata` that persists data by default.

---

## 9. First-Time Application Usage

After starting the application (either locally or via Docker), follow this workflow:

### 9.1 Log in / Register

- Open `http://127.0.0.1:8080` (Docker) or `http://localhost:5173` (local frontend)
- The **first account** created in a fresh database automatically becomes **ADMIN**
- Alternatively, use the defaults: `APP_ADMIN_USER=admin`, `APP_ADMIN_PASS=admin123`
- If `ALLOW_SIGNUP=true` (default), new accounts can register as OPERATOR
- If `ALLOW_SIGNUP=false`, only ADMIN can create accounts

### 9.2 Navigate the dashboard

The dashboard (Ctrl+K command palette available) provides:

- **Jobs** page: list, create, edit, pause, resume jobs
- **Workers** page: view registered workers, their status, heartbeats
- **Runs** page: execution history, status, attempts
- **Audit** page: audit log of events
- **Monitoring** page: KPI tiles, metrics

### 9.3 Create a job

1. Go to **Jobs** → **Create Job**
2. Fill in the form:
   - **Name:** e.g., `Check Systems`
   - **Type:** `API` (default)
   - **Status:** `ACTIVE`
   - **Schedule Type:** `CRON`
   - **Schedule Expression:** `0 * * * * *` (every minute)
   - **Max Retries:** `3`
   - **Retry Delay Seconds:** `60`
   - **Timezone:** `UTC`
   - **Timeout Seconds:** `30`
   - **Priority:** `5`
3. Click **Create**

### 9.4 Configure a schedule

The scheduler automatically detects due jobs based on the cron expression. After creation:

- The job appears in the **Jobs** list with status `ACTIVE`
- The scheduler's poller (every 10s default) detects the job is due
- A `JobExecution` record is created with status `QUEUED`
- A worker can claim and execute the job

### 9.5 View the queue

Go to **Runs** → filter by **status = QUEUED** to see pending executions. Runs progress through:

```
QUEUED → RUNNING → COMPLETED/FAILED/EXHAUSTED/CANCELLED
```

### 9.5 Check workers

Go to **Workers** page. Workers should show:

- **Name:** `worker-1`, `worker-2` (as configured)
- **Status:** `ACTIVE` (if heartbeats are being received)
- **Last Heartbeat:** timestamp of last heartbeat
- **Capabilities:** `API,SCRIPT,DATABASE` (empty = all types)

### 9.6 Trigger a job manually

1. Go to **Jobs** → find your job → **Trigger Manual**
2. Provide an **Idempotency Key** (e.g., `my-first-run`)
3. Click **Trigger**

The scheduler creates a `JobRun` with `occurrence_key=manual:my-first-run`. If the same key is used concurrently, the idempotency constraint ensures only one run is created (see `QUICK_START.md` §11 for details).

### 9.7 Inspect execution history

Go to **Runs** page to see all executions. Click a specific run for details:

- Status timeline
- Attempt numbers and retry counts
- Worker that executed it
- Start/end times
- Error messages (if failed)

### 9.8 Review monitoring information

Go to **Monitoring** page for KPI tiles:

- Total jobs, successful executions, failed executions
- Retry count, average execution duration
- Worker availability and heartbeat status

Also check the **Actuator** endpoints:

- `GET /actuator/health` — backend health
- `GET /actuator/metrics` — Prometheus metrics (if enabled)

---

## 10. Verify That Everything Works

### Checklist

| # | Verification | How to Verify |
|---|---|---|
| [ ] | **Database is reachable** | `docker compose ps` (if Docker) or `psql "jdbc:postgresql://localhost:5432/job_scheduler -U postgres"` and confirm connection |
| [ ] | **Flyway migrations are successful** | `.\mvnw flyway:info` — all migrations show `Status: Success` |
| [ ] | **Backend starts successfully** | `\mvnw spring-boot:run` completes without errors; health endpoint responds |
| [ ] | **Backend health endpoint responds** | `Invoke-RestMethod http://127.0.0.1:8080/actuator/health` returns `"status":"UP"` |
| [ ] | **Frontend starts successfully** | `npm run dev` starts without errors; browser opens at `http://localhost:5173` |
| [ ] | **Frontend can communicate with backend** | Open frontend → create a job → the API call to `/api/jobs` succeeds |
| [ ] | **Authentication works** | Log in with `admin/admin123` or register a new account; protected routes require auth |
| [ ] | **Job creation works** | Create a job via the UI → appears in the Jobs list |
| [ ] | **Scheduling works** | After creating a cron job, wait for the scheduler poller (default 10s) → a run is created with status progressing from QUEUED |
| [ ] | **Workers register and send heartbeats** | Check the Workers page → workers show ACTIVE status with recent heartbeats |
| [ ] | **Job execution works** | A run progresses from QUEUED → RUNNING → COMPLETED (check the Runs page) |
| [ ] | **Execution history is visible** | The Runs page shows completed/failed runs with details |
| [ ] | **Monitoring endpoints work for authorized users** | `Invoke-RestMethod -Uri http://127.0.0.1:8080/actuator/metrics -Headers @{"Authorization"="Basic ..."}` |

**If any check fails:** See the troubleshooting section (Section 12).

---

## 11. Common Problems and Solutions

| Problem | Likely Cause | Diagnosis | Safe Corrective Action |
|---|---|---|---|
| **Java version mismatch** | `java -version` shows wrong version | Run `java -version`; verify `17.x.x` | Install Java 17: `winget install Microsoft.OpenJDK.17` or use SDKMAN |
| **Maven command not found** | `mvn` not in PATH | Use the wrapper: `.\mvnw` instead of `mvn` | Or add Maven to PATH |
| **Maven Wrapper download failure** | Network issues, corrupted cache | Run `.\mvnw dependency:go-offline` first; check internet | Delete `.m2` cache and re-run |
| **Node/npm version problems** | Node < 22.12.0 or npm mismatch | Run `node --version` && `npm --version` | Install Node 22+: `winget install Node.js` |
| **npm dependency installation problems** | Lockfile corrupted, network timeout | Remove `node_modules` and re-run `npm ci`; check firewall | `rm -r node_modules && npm ci` |
| **PostgreSQL connection refused** | PostgreSQL not running or wrong port | `docker compose ps` (if Docker) or `psql --version`; verify `DB_URL` | Start PostgreSQL; check Docker is running |
| **Incorrect database credentials** | Wrong `DB_USER`/`DB_PASS` in `.env` | Verify `.env` values match PostgreSQL config | Fix `.env`; restart backend |
| **Flyway migration validation failure** | Migrations out of sync, baseline version wrong | Run `.\mvnw flyway:info`; check `flyway_schema_history` | Reset: `.\mvnw flyway:clean` then `.\mvnw flyway:migrate` (destructive) |
| **Backend port already in use** | Another process on port 8080 | `netstat -ano | findstr :8080`; change `server.port` in `application.yaml` or use different port | Kill the conflicting process or change the port in `application.yaml` |
| **Frontend port already in use** | Another process on port 5173 | `netstat -ano | findstr :5173`; change Vite port | Modify `vite.config.ts` `port: 5173` to another port |
| **Frontend API connection errors** | Backend not running, wrong proxy target | Check backend health at `http://127.0.0.1:8080/actuator/health`; verify Vite proxy targets `http://localhost:8080` | Start backend; fix Vite proxy config |
| **Login/authentication failures** | Wrong credentials, `ALLOW_SIGNUP` settings | Try `admin/admin123`; if DB is fresh, first account becomes ADMIN | Check `ALLOW_SIGNUP` in `application.yaml`; reset DB if needed (`flyway:clean`) |
| **Docker Desktop not running** | Docker not started | Start Docker Desktop; wait for it to fully start | Reboot if Docker stuck |
| **Docker Compose service startup failures** | Missing env vars, port conflicts, resource limits | `docker compose logs` for specific service; check `.env` values | Fix `.env`; increase Docker resource limits |
| **Worker heartbeat problems** | Worker not connecting, token mismatch | Verify `WORKER_TOKEN` matches between scheduler and worker; check `WORKER_HEARTBEAT_TIMEOUT_S` and `WORKER_OFFLINE_TIMEOUT_S` | Fix worker token; check network connectivity |
| **Jobs remaining queued** | No workers available, all attempts exhausted, scheduler paused | Check Workers page → are workers ACTIVE? Check Runs → are attempts exhausted? | Register workers; increase max retries; check dispatch mode |
| **Integration tests skipped or failing** | `-Dci.it=true` not set, Docker not available | Integration tests are gated by `@EnabledIfSystemProperty("ci.it")`; run with `-Dci.it=true` requires Docker/Testcontainers | Run `mvn test` for unit tests only; use Docker for ITs |

---

## 12. Useful Development Commands

| Category | Command | Description |
|---|---|---|
| **Backend compilation** | `.\mvnw compile` | Compile the backend project |
| **Backend unit tests** | `.\mvnw test` | Run all unit tests (excludes ITs) |
| **Backend integration tests** | `.\mvnw verify -Dci.it=true` | Run integration tests with Testcontainers (requires Docker) |
| **Backend specific test** | `.\mvnw test -Dtest=RunClaimConcurrencyIT` | Run a specific integration test |
| **Frontend tests** | `npm test` (from frontend dir) | Run Vitest unit tests |
| **Frontend lint** | `npm run lint` (from frontend dir) | Run Oxlint checks |
| **Frontend production build** | `npm run build` (from frontend dir) | Build production bundle |
| **Docker Compose status** | `docker compose ps` | Show running/stopped services |
| **Docker Compose logs** | `docker compose logs` | Show logs from all services |
| **Docker Comdown** | `docker compose down` | Stop and remove containers (preserves volumes) |
| **Git status** | `git status` | Show working tree status |
| **Git diff** | `git diff` | Show unstaged changes |

> **Labels:** Optional tests (integration) require Docker. Unit tests and lint run without Docker.

---

## 13. Stopping the Application

### 13.1 Stop the frontend development server

In the **frontent PowerShell terminal** (where you ran `npm run dev`):

Press `Ctrl+C` to stop the Vite dev server gracefully.

### 13.2 Stop the backend process

In the **backend PowerShell terminal** (where you ran `.\mvnw spring-boot:run`):

Press `Ctrl+C` to stop the Spring Boot application gracefully. The shutdown hook runs with ` graceful` timeout (30s default), letting in-flight requests complete.

### 13.3 Stop Docker Compose services

In any PowerShell terminal from the project root:

```powershell
docker compose down
```

This stops and removes the 5 containers (postgres, nginx, scheduler, worker-1, worker-2). Data in the `pgdata` volume persists; you can restart later and the same data will be available.

> **Do not remove database volumes** unless you intend to lose all data. The compose file defines `pgdata` as a named volume that persists across `docker compose down` runs.

---

## 14. Next Documentation to Read

Link to the existing canonical documentation (relative to the repository root):

- `documentation/PRODUCTION_DEPLOYMENT.md` — Production startup guide
- `documentation/DOCKER_ARCHITECTURE.md` — Component diagram and service map
- `documentation/ENVIRONMENT_CONFIGURATION.md` — Full environment variable reference
- `documentation/CI_CD.md` — CI/CD pipeline details
- `documentation/DEPLOYMENT_READINESS_REPORT.md` — Readiness assessment
- `documentation/testing.md` — Testing strategy and commands
- `documentation/FEATURE_12_IMPLEMENTATION_REPORT.md` — Feature 12 reference
- `documentation/gap-analysis.md` — Known gaps and future enhancements
- `documentation/security.md` — Security configuration and secrets

---

## Appendix A: Directory Layout (Top-Level)

```
distributed-job-scheduler/
├── .env                    # Copy of environment variables (never commit)
├── .env.example            # Template .env file
├── mvnw                    # Maven Wrapper (Unix)
├── mvnw.cmd                # Maven Wrapper (Windows)
├── pom.xml                 # Maven project config
├── README.md               # Project overview (do not modify for quick start)
├── Dockerfile              # Backend Docker build
├── docker-compose.yml      # 5-service Compose config
├── frontend/
│   ├── package.json        # Frontend dependencies
│   ├── vite.config.ts      # Vite config (proxy :5173 → :8080)
│   ├── Dockerfile          # Frontend Docker build
│   └── src/              # React + TypeScript source
├── documentation/          # 92+ markdown files (canonical docs)
│   ├── 00-project-overview.md through 15-references.md
│   ├── feature-reports/
│   ├── operations/
│   └── diagrams/
└── src/main/java/...       # Backend Java source
```