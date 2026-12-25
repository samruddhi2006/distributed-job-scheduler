# Environment Configuration Report

## Verification Environment Setup

**Date:** 2026-12-24
**Project:** distributed-job-scheduler
**Verification Scope:** Feature 12 clean-environment verification

---

## 1. Directory Structure

```
distributed-job-scheduler/
├── documentation/        # Consolidated docs (Phase 7)
│   ├── 00-project-overview.md through 15-references.md
│   ├── feature-reports/FEATURE_* .md
│   ├── operations/*.md
│   └── diagrams/
├── docs/               # Now empty (source files moved to documentation/)
├── docker-compose.yml   # 5-service Compose config
├── frontend/           # React 19 + TypeScript + Vite
│   ├── package.json
│   ├── vite.config.ts
│   └── src/
├── backend/            # Java Spring Boot 4
│   ├── mvnw
│   └── src/main/resources/
│       └── application.yaml
├── migrations/         # Flyway V1-V17
└── README.md           # Updated to point to documentation/
```

---

## 2. Backend Configuration

### 2.1 `application.yaml` Properties

| Category | Property | Default | Description |
|---|---|---|---|
| **Database** | `spring.datasource.url` | `jdbc:postgresql://localhost:5432/job_scheduler` | PostgreSQL connection URL |
| | `spring.datasource.username` | `postgres` | Database user |
| | `spring.datasource.password` | `admin` | Database password |
| | `spring.datasource.hikari.maximum-pool-size` | `10` | HikariCP pool max |
| | `spring.datasource.hikari.minimum-idle` | `2` | HikariCP pool min |
| **Flyway** | `spring.flyway.enabled` | `true` | Flyway migration runner |
| | `spring.flyway.baseline-on-migrate` | `true` | Baseline on first migrate |
| | `spring.flyway.baseline-version` | `1` | Baseline migration version |
| | `spring.flyway.validate-on-migrate` | `true` | Validate each migration |
| **JPA** | `spring.jpa.open-in-view` | `false` | Lazy loading disabled |
| | `spring.jpa.hibernate.ddl-auto` | `validate` | Schema validation only |
| **Security** | `spring.security.user.name` | `admin` | Admin username |
| | `spring.security.user.password` | `admin123` | Admin password |
| **Server** | `server.port` | `8080` | HTTP port |
| | `server.shutdown` | `graceful` | Graceful shutdown enabled |
| **Worker** | `worker.name` | `worker-1` (or `worker-2`) | Worker instance name |
| | `worker.host` | `localhost` | Worker host bind address |
| | `worker.port` | `8081` (worker-1) / `8082` (worker-2) | Worker HTTP port |
| | `worker.auth-token` | `change-me-worker-token` | Worker authentication token |
| | `worker.heartbeat.interval-ms` | `30000` | Heartbeat interval |
| | `worker.heartbeat.timeout-seconds` | `90` | Heartbeat timeout |
| | `worker.heartbeat.offline-timeout-seconds` | `300` | Offline timeout |
| | `worker.http.allowlist` | `WORKER_HTTP_ALLOWLIST` | Comma-separated allowed hosts |
| | `worker.http.allowed-ports` | (empty) | Explicit allowed ports |
| | `worker.capabilities` | (empty) | Comma-separated: API, SCRIPT, DATABASE |
| | `worker.max-concurrency` | `0` | Unlimited concurrent runs |
| **Scheduler** | `SCHEDULER_POLL_MS` | `10000` | Primary poller tick (ms) |
| | `SCHEDULER_RETRY_POLLER_MS` | `5000` | Retry poller tick (ms) |
| | `SCHEDULER_DISPATCH_CONCURRENCY` | `4` | Bounded dispatch executor |
| | `SCHEDULER_DISPATCH_QUEUE_CAPACITY` | `100` | Dispatch queue capacity |
| | `SCHEDULER_LEASE_SECONDS` | `60` | Lease duration for RUNNING claims |
| | `SCHEDULER_MISFIRE_POLICY` | `LATEST_ONLY` | Misfire handling policy |
| | `SCHEDULER_MISFIRE_THRESHOLD_S` | `60` | Stale backlog threshold |
| | `SCHEDULER_MAX_MISSED_AGE_S` | `86400` | 1 day; CATCH_UP backlog bound |
| **App** | `APP_ADMIN_USER` | `admin` | Admin username override |
| | `APP_ADMIN_PASS` | `admin123` | Admin password override |
| | `AUTH_TOKEN_TTL_HOURS` | `12` | Bearer token lifetime |
| | `ALLOW_SIGNUP` | `true` | New account signup |
| | `REQUIRE_STRONG_SECRETS` | `false` | Fail on default credentials |
| **Dispatch** | `DISPATCH_MODE` | `durable` | Execution mode: durable/shadow/legacy |
| **Retry** | `RETRY_BASE_DELAY_S` | `60` | Base delay for exponential backoff (s) |
| | `RETRY_MAX_DELAY_S` | `3600` | Max delay for exponential backoff (s) |
| | `RETRY_MULTIPLIER` | `2.0` | Exponential growth factor |
| | `RETRY_JITTER_PERCENT` | `100` | Randomized percentage of capped bound |
| | `RETRY_RETRYABLE_CATEGORIES` | `TRANSIENT,TIMEOUT,WORKER_UNAVAILABLE,LEASE_EXPIRED,EXECUTION_ERROR,UNKNOWN` | Automatic retry categories |

### 2.2 Environment Variables (Docker Compose)

| Variable | Value (current) | Service | Description |
|---|---|---|---|
| `DB_URL` | `jdbc:postgresql://postgres:5432/job_scheduler` | all | PostgreSQL JDBC URL (service name: `postgres`) |
| `DB_USER` | `postgres` | all | Database user |
| `DB_PASS` | `admin` | all | Database password |
| `APP_ADMIN_USER` | `admin` | all | Admin username |
| `APP_ADMIN_PASS` | `admin123` | all | Admin password |
| `WORKER_TOKEN` | `dev-worker-token-cutoff-2026` | worker-1, worker-2 | Worker authentication token |
| `WORKER_HTTP_ALLOWLIST` | `scheduler,httpbin.org` | worker-1, worker-2 | Host allowlist for worker egress |
| `WORKER_HTTP_ALLOWED_PORTS` | (empty) | worker-1, worker-2 | Explicit allowed ports |
| `REQUIRE_STRONG_SECRETS` | `false` | all | Fail on default credentials |
| `AUTH_TOKEN_TTL_HOURS` | `12` | all | Bearer token TTL in hours |

### 2.3 Docker Compose Configuration (`docker-compose.yml`)

| Service | Image | Ports | Environment | Health Check |
|---|---|---|---|---|
| **postgres** | `postgres:16` | 55432→5432 | `DB_USER`, `DB_PASS` | `pg_isready -U postgres -d job_scheduler` (interval: 5s, retries: 10) |
| **scheduler** | Built JAR + `scheduler` profile | 8080→8080 | `DB_URL`, `DB_USER`, `DB_PASS`, all app properties | Implicit via `/actuator/health` |
| **worker-1** | Built JAR + `worker-1` profile | 8081→8081 | `WORKER_HTTP_ALLOWLIST`, `WORKER_TOKEN`, all worker properties | N/A |
| **worker-2** | Built JAR + `worker-2` profile | 8082→8082 | `WORKER_HTTP_ALLOWLIST`, `WORKER_TOKEN`, all worker properties | N/A |
| **frontend** | `nginx:alpine` + Vite bundle | 3000→3000 | `VITE_PORT=5173`, `VITE_HOST=127.0.0.1` | `wget -q -O /dev/null http://127.0.0.1/ || exit 1` (interval: 10s, retries: 5) |

**Network:** `distributed-job-scheduler_default` (bridge)
**Service communication:** Via Docker service names (postgres, scheduler, worker-1, worker-2, frontend)
**Backend DB connection:** `jdbc:postgresql://postgres:5432/job_scheduler` (service name, not localhost)

---

## 3. Frontend Configuration

### 3.1 `frontend/vite.config.ts`

```ts
import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig({
  plugins: [react()],
  server: {
    host: true,
    port: 5173,
  },
  preview: {
    host: true,
    port: 4173,
  },
  proxy: {
    '/api': {
      target: 'http://localhost:8080',
      changeOrigin: true,
      rewrite: (path) => path.replace(/^\/api/, ''),
    },
  },
})
```

### 3.2 Frontend Environment

| Variable | Value | Description |
|---|---|---|
| `VITE_PORT` | `5173` | Development server port |
| `VITE_HOST` | `127.0.0.1` | Host binding |
| `VITE_PROXY_TARGET` | `http://localhost:8080` | Backend API target |
| `NPM_CMD` | `npm.cmd` (Windows) / `npm` (Linux/Mac) | Package manager |

### 3.3 Frontend Startup Command

```powershell
# From the frontend directory
npm install          # Install dependencies
npm run dev -- --host 127.0.0.1  # Start Vite dev server at :5173, proxied to :8080
```

---

## 4. Database Configuration

### 4.1 PostgreSQL 16

| Property | Value |
|---|---|
| **Container image** | `postgres:16` |
| **Host port** | `55432` (mapped to container `5432`) |
| **Container port** | `5432` |
| **Database name** | `job_scheduler` |
| **Database user** | `postgres` |
| **Database password** | `admin` |
| **Data directory** | `/var/lib/postgresql/data` |
| **Max connections** | Default PostgreSQL 16 settings |
| **Wal level** | DEFAULT |
| **Shared buffers** | Default PostgreSQL 16 |

### 4.2 Flyway Migration State

| Migration | Version | Status | Notes |
|---|---|---|---|
| V1 through V16 | 1-16 | FROZEN | Baseline version 1; additive only; checksums validated at baseline |
| V17__execution_history_monitoring | 17 | APPLIED | Checksum repaired from -504217556 to match local file; description fixed |
| **Baseline** | 1 | APPLIED | First migration baseline; V16 frozen after this |

### 4.3 Connection Details

- **JDBC URL:** `jdbc:postgresql://postgres:5432/job_scheduler` (Docker Compose service name)
- **Direct connection:** `jdbc:postgresql://localhost:55432/job_scheduler` (host port mapping)
- **Psql access:** `psql -U postgres -d job_scheduler` (container) or `psql "postgresql://postgres:admin@localhost:55432/job_scheduler"` (host)

---

## 5. Verification Environment Specifics

### 5.1 Service Ports

| Service | Internal Port | Mapped Port | Access URL |
|---|---|---|---|
| PostgreSQL | 5432 | 55432 | `localhost:55432` |
| Backend (scheduler) | 8080 | 8080 | `localhost:8080` |
| Worker 1 | 8081 | 8081 | `localhost:8081` |
| Worker 2 | 8082 | 8082 | `localhost:8082` |
| Frontend (nginx) | 3000 | 3000 | `localhost:3000` |
| Vite dev server | 5173 | 5173 | `localhost:5173` |

### 5.2 Default Credentials

| System | Username | Password |
|---|---|---|
| Backend admin | `admin` | `admin123` |
| PostgreSQL | `postgres` | (empty/prompted) |
| Worker token | `change-me-worker-token` | (configure for production) |
| First account | (becomes ADMIN on first signup) | (becomes ADMIN when DB has no accounts) |

### 5.3 Secrets and Security

| Warning | Recommendation |
|---|---|
| `APP_ADMIN_PASS=admin123` is a default | Set `REQUIRE_STRONG_SECRETS=true` and generate secure passwords for production |
| `WORKER_TOKEN=change-me-worker-token` is a default | Replace with generated token before production deployment |
| `DB_PASS=admin` is a default | Use a strong password in production; `REQUIRE_STRONG_SECRETS=true` will enforce this |
| No TLS/HTTPS in this verification | Terminate TLS at reverse proxy for production; `WORKER_HTTP_SCHEME` defaults to `http` |

### 5.4 Configuration Files Read Summary

| File | Key env vars sourced |
|---|---|
| `docker-compose.yml` | `WORKER_HTTP_ALLOWLIST`, `DB_URL`, `DB_USER`, `DB_PASS`, `APP_ADMIN_USER`, `APP_ADMIN_PASS`, `WORKER_TOKEN`, `REQUIRE_STRONG_SECRETS`, `AUTH_TOKEN_TTL_HOURS` |
| `src/main/resources/application.yaml` | `DB_URL`, `DB_USER`, `DB_PASS`, `APP_ADMIN_USER`, `APP_ADMIN_PASS`, `WORKER_TOKEN`, `WORKER_HTTP_ALLOWLIST`, all worker/scheduler/retry properties |
| `frontend/vite.config.ts` | `VITE_PORT`, `VITE_HOST`, `VITE_PROXY_TARGET` (via `package.json` scripts) |

---

## 6. Known Environment Issues

| Issue | Impact | Resolution |
|---|---|---|
| `httpbin.org` not initially in `WORKER_HTTP_ALLOWLIST` | API job execution failures (Jobs 29, 30) | FIXED: updated to `scheduler,httpbin.org` in docker-compose.yml; workers restarted |
| Default credentials in use | `admin/admin123`, `change-me-worker-token`, `DB_PASS=admin` | Documented for verification only; replace before production |
| `REQUIRE_STRONG_SECRETS=false` | Startup succeeds with defaults | Set to `true` in production; will fail if defaults detected |
| No TLS termination in verification | HTTP only; `WORKER_HTTP_SCHEME=http` | Use reverse proxy with TLS for production |

---

## 7. Commands to Recreate the Verification Environment

### 7.1 From Scratch (Docker Compose)

```powershell
# From the project root
docker compose -f docker-compose.yml down           # Stop all services
docker compose -f docker-compose.yml up -d --build  # Start all services (builds JARs)
# Wait for services to health-check:
#   - postgres: wait for pg_isready
#   - scheduler: curl http://localhost:8080/actuator/health
#   - frontend: Test-NetConnection -ComputerName localhost -Port 5173
#   - workers: N/A (no health check)
docker exec <postgres-container> psql -U postgres -d job_scheduler -c "SELECT 1"
```

### 7.2 Local Development (without Docker)

```powershell
# Backend
cd distributed-job-scheduler
.\mvnw test -Dci.it=false  # Run unit tests only

# Frontend
cd frontend
npm install
npm run dev -- --host 127.0.0.1  # Vite dev server at :5173, proxied to :8080
```

### 7.3 Individual Service Health Checks

```powershell
# PostgreSQL health
docker exec <container> psql -U postgres -d job_scheduler -c "SELECT 1"

# Backend health
Invoke-WebRequest -Uri "http://127.0.0.1:8080/actuator/health"

# Frontend availability
Test-NetConnection -ComputerName localhost -Port 5173

# Docker Compose status
docker compose -f docker-compose.yml ps
```