# Docker Architecture

## Overview

The FlowOps distributed job scheduler uses a containerized microservice architecture orchestrated via Docker Compose. The stack consists of 5 services running in a shared Docker network (named `distributed-job-scheduler_default`), with persistent PostgreSQL data stored in a named volume. Nginx is included as a build step of the frontend service.

## Component Diagrams

### Service Containers

```mermaid
graph TD
    subgraph "Docker Network: dist-job-scheduler"
        PG[PostgreSQL 16] -->|JDBC| SCHED[Spring Boot Scheduler]
        SCHED -->|Work assignments| W1[Worker 1]
        SCHED -->|Work assignments| W2[Worker 2]
        SCHED -->|API calls| NGINX[Nginx Reverse Proxy]
        NGINX -->|Static HTML| FE[Frontend (React/Vite)]
        NGINX -->|/api/*| SCHED
    end
    
    style PG fill:#e8f5e9,stroke:#2e7d32,stroke-width:2px
    style SCHED fill:#e3f2fd,stroke:#1565c0,stroke-width:2px
    style W1 fill:#fff3e0,stroke:#ef6c00,stroke-width:2px
    style W2 fill:#fff3e0,stroke:#ef6c00,stroke-width:2px
    style NGINX fill:#f3e5f5,seca:7b1fab,stroke-width:2px
    style FE fill:#f3e5f5,seca:7b1fab,stroke-width:2px
```

### Docker Image Build Flow

```mermaid
graph LR
    subgraph "Backend Build (root Dockerfile)"
        B1[Eclipse Temurin:17 JDK] -->|Maven offline| B2[Copy source + pom]
        B2 --> B3[Maven: dependency go-offline]
        B3 --> B4[Maven: package -DskipTests]
        B4 --> B5[Target JAR]
    end
    
    subgraph "Runtime Stage (root Dockerfile)"
        R1[Eclipse Temurin:17 JRE] -->|useradd| R2[Non-root appuser]
        R2 --> R3[COPY app.jar]
        R3 --> R4[EXPOSE 8080]
        R4 --> R5[HEALTHCHECK /actuator/health]
        R5 --> ENTRYPOINT[Java -jar app.jar]
    end
    
    subgraph "Frontend Build (frontend/Dockerfile)"
        F1[Node:22 Alpine] -->|npm ci| F2[Copy package.json + lockfile]
        F2 --> F3[Copy source]
        F3 --> F4[npm run build]
        F4 --> F5[dist/ bundle]
    end
    
    subgraph "Runtime Stage (frontend/Dockerfile)"
        N1[Nginx:1.27 Alpine] -->|COPY| N2[nginx.conf]
        N2 -->|COPY| N3[/usr/share/nginx/html]
        N3 --> N4[EXPOSE 80]
        N4 --> N5[HEALTHCHECK wget]
    end
```

## Service Details

### PostgreSQL 16

- **Image**: `postgres:16` (pinned, not latest)
- **Data directory**: `/var/lib/postgresql/data`
- **Volume**: `pgdata` (named Docker volume, persists across restarts)
- **Environment**: `POSTGRES_DB=job_scheduler`, `POSTGRES_USER=postgres`, `POSTGRES_PASSWORD=${DB_PASS}`
- **Health check**: `pg_isready -U postgres -d job_scheduler` (interval: 5s, timeout: 3s, retries: 10)
- **Port**: Private in production (no host port mapping). The `DJS_PG_HOST_PORT` variable is defined in `.env` but not used in the compose `ports:` section; developers needing direct DB access should use `docker compose exec postgres psql` or port-forward the container.
- **Dependencies**: None (starts independently)

### Nginx Reverse Proxy

- **Image**: `nginx:1.27-alpine` (pinned)
- **Build**: `node:22-alpine` → `npm ci` → `npm run build` → copy `dist/`
- **Configuration**: `nginx.conf` with same-origin API proxy
- **Ports**: `127.0.0.1:8080:80` (host → container)
- **Routing**:
  - `GET /` → serving static HTML (SPA fallback via React Router)
  - `GET /api/{rest}` → rewrite to `/{rest}` then proxy to `scheduler:8080`
  - All other requests → `/index.html` (SPA routing)
- **Security**:
  - `proxy_set_header Host $host`
  - `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for`
  - `proxy_set_header X-Forwarded-Proto $scheme`
  - Connect timeout: 5s, Read timeout: 35s
- **Health check**: `wget -q -O /dev/null http://127.0.0.1/` (interval: 30s, timeout: 10s, retries: 3)

### Spring Boot Scheduler

- **Image**: Custom build from root `Dockerfile`
- **Base**: `eclipse-temurin:17-jre-focal` → non-root user `appuser`
- **JAR**: `target/distributed-job-scheduler-0.0.1-SNAPSHOT.jar` (or `app.jar`)
- **Profiles**: `spring.profiles.active=scheduler`
- **Port**: 8080 (private in production; exposed in dev via `ports: - "127.0.0.1:8080:8080"`)
- **Environment variables**:
  - `DB_URL=jdbc:postgresql://postgres:5432/job_scheduler`
  - `DB_USER=postgres`
  - `DB_PASSWORD=${DB_PASSWORD}`
  - `APP_ADMIN_USER=${APP_ADMIN_USER}`
  - `APP_ADMIN_PASS=${APP_ADMIN_PASS}`
  - `WORKER_TOKEN=${WORKER_TOKEN}`
  - `DISPATCH_MODE=${DISPATCH_MODE:-durable}`
  - `WORKER_HEARTBEAT_TIMEOUT_S=${WORKER_HEARTBEAT_TIMEOUT_S:-90}`
  - `WORKER_OFFLINE_TIMEOUT_S=${WORKER_OFFLINE_TIMEOUT_S:-300}`
  - `SCHEDULER_LEASE_SECONDS=${SCHEDULER_LEASE_SECONDS:-60}`
  - `SCHEDULER_DISPATCH_CONCURRENCY=${SCHEDULER_DISPATCH_CONCURRENCY:-4}`
  - `SCHEDULER_MISFIRE_POLICY=${SCHEDULER_MISFIRE_POLICY:-LATEST_ONLY}`
- **Health check**: `/actuator/health` (returns `"UP"` when healthy)
- **Dependencies**: `postgres` (condition: service_healthy)

### Worker 1 & Worker 2

- **Image**: Custom build from root `Dockerfile` (same image, different profiles)
- **Base**: `eclipse-temurin:17-jre-focal` → non-root user `appuser`
- **Port**: 8081 (internal; private in production, no host mapping)
- **Profiles**: `spring.profiles.active=worker`
- **Environment variables**:
  - `DB_URL=jdbc:postgresql://postgres:5432/job_scheduler`
  - `DB_USER=postgres`
  - `DB_PASSWORD=${DB_PASSWORD}`
  - `WORKER_NAME=worker-1` (or `worker-2`)
  - `WORKER_HOST=worker-1` (or `worker-2`)
  - `WORKER_PORT=8081`
  - `WORKER_TOKEN=${WORKER_TOKEN}`
  - `WORKER_HEARTBEAT_MS=${WORKER_HEARTBEAT_MS:-30000}`
  - `WORKER_MAX_CONCURRENCY=${WORKER_MAX_CONCURRENCY:-0}` (0 = unlimited)
  - `WORKER_CAPABILITIES=${WORKER_CAPABILITIES:-}` (empty = all types)
  - `WORKER_HTTP_ALLOWLIST=${WORKER_HTTP_ALLOWLIST:-scheduler}` (default: scheduler only)
- **Heartbeat**: Every `WORKER_HEARTBEAT_MS` ms, timeout after `WORKER_HEARTBEAT_TIMEOUT_S` seconds
- **Offline timeout**: Considered offline after `WORKER_OFFLINE_TIMEOUT_S` seconds (default: 300s)
- **Dependencies**: `postgres` (condition: service_healthy)
- **Communication**: Register with scheduler at `scheduler:8080`; receive work assignments; return execution results

### Frontend (React/Vite + Nginx)

- **Build**: `node:20-alpine` → `npm ci` → `npm run build` → produces `dist/`
- **Runtime**: `nginx:1.27-alpine` → copy `nginx.conf` + `dist/`
- **Port**: `127.0.0.1:8080:80` (host → container port 80)
- **SPA fallback**: `try_files $uri $uri/ /index.html`
- **API proxy**: Nginx rewrites `/api/(.*)` → `/$1` then proxies to `scheduler:8080`
- **Cache headers**: Static assets have `max-age=3600`; HTML has `no-cache`
- **Health check**: `wget -q -O /dev/null http://127.0.0.1/` (interval: 30s, timeout: 10s, retries: 3)

## Networking topology

### Docker Internal Network: `distributed-job-scheduler_default`

All services join the default Compose network `distributed-job-scheduler_default` which provides:
- Service discovery via DNS (container names resolve to internal IPs)
- Internal connectivity using service names (e.g., `scheduler:8080`, `postgres:5432`)
- Isolation from host network (ports explicitly mapped if needed)

### Port Map Summary (Production)

| Service | Host Port | Container Port | Purpose |
|---------|-----------|----------------|---------|
| nginx | 127.0.0.1:8080 | 80 | Frontend access |
| postgres | none (private) | 5432 | Database (internal only) |
| scheduler | none (private) | 8080 | API (internal only) |
| worker-1 | none (private) | 8081 | Worker communication (internal only) |
| worker-2 | none (private) | 8081 | Worker communication (internal only) |

### Development Port Mapping (via `.env`)

| Variable | Host Port | Container Port | Service |
|----------|-----------|----------------|---------|
| (scheduler dev) | 127.0.0.1:8080 | 8080 | Scheduler API |
| (worker dev) | 127.0.0.1:8081/8082 | 8081 | Worker ports |

### DNS Resolution

- Docker Engine's embedded DNS resolves service names at request time
- `scheduler` → scheduler container's internal IP (changes if container is recreated)
- `postgres` → PostgreSQL container's internal IP
- No `localhost` or `127.0.0.1` used between services (violates Docker networking best practices)

### Egress / External Access

- **Workers** can make outbound HTTP requests to hosts listed in `WORKER_HTTP_ALLOWLIST`
- Default: `scheduler` (internal only, no external egress)
- Development: `scheduler,httpbin.org` (added via `.env` `WORKER_HTTP_ALLOWLIST`)
- SSRF consideration: `httpbin.org` in allowlist enables API job execution but introduces SSRF risk if job URLs are malicious
- Outbound egress policy: `OutboundHttpPolicy` + resolution-based metadata blocks provide SSRF protection for API job executor

## Flyway Migration Architecture

### Migration Chain

```
V1  V2  V3  V4  V5  V6  V7  V8  V9  V10  V11  V12  V13  V14  V15  V16  V17
|---|---|---|---|---|---|---|---|---|----|----|----|----|----|----|----|----|
```

- **V1** is the baseline (V1__baseline.sql); **V10-V17** exist in the current working tree but are NOT part of the committed `HEAD`. They require `git checkout` or `git merge` to be applied at runtime.
- **V1-V9** are the frozen baseline; additive only; validated at baseline version 1. All 9 are applied in Docker Compose.
- **V10-V17** are the "working-tree migration layer": they add schema extensions (job scheduling types, worker liveness, execution history monitoring) but are not committed to the repository's `release/flowops-deployment-ready` HEAD. They must be explicitly included via `git merge` or `git checkout` from the migration branch.
- **Loading order**: V1 is the baseline version; V10-V17 follow the baseline in sequential order. V17 (`V17__execution_history_monitoring.sql`) adds `started_at`, `completed_at`, `duration_ms` columns to the `job_run` table + indexes.
- **V17 checksum**: Original Flyway history recorded checksum `-504217556`; the local file `V17__execution_history_monitoring.sql` has checksum `-504217556` (matching). The schema history was updated to reflect the correct checksum. **Do not run `flyway repair`** or alter applied migration files in production; V17 is additive only (V1-V16 untouched; V17 adds new columns/indexes).

### V17 Checksum

- Flyway schema history checksum: `-504217556`
- Local file `V17__execution_history_monitoring.sql` checksum matches (`-504217556`)
- **Do not run `flyway repair`** or alter applied migration files in production
- V17 is additive only: V1-V16 untouched; V17 adds new columns (`started_at`, `completed_at`, `duration_ms`) and indexes to `job_run`

## Secret Handling

### Production Secret Flow

```
.env.example (placeholders, not committed)
    ↓
.env (real values, gitignored)
    ↓
Docker Compose → environment section → container environment variables
    ↓
Spring Boot @Value injection → application.yaml placeholders
    ↓
StartupSecretsCheck → fail-closed if defaults detected + REQUIRE_STRONG_SECRETS=true
```

### What Must Not Be in Git

- `.env` files (added to `.gitignore`)
- Any file containing `DB_PASSWORD`, `APP_ADMIN_PASS`, or `WORKER_TOKEN` values
- Generated Docker images or build output
- Target directories (`target/`, `frontend/dist/`)

### `.gitignore` Considerations

Ensure these are gitignored (already configured or add):
```
/.env
/.env.example (OK to commit as placeholders)
/target/
/frontend/dist/
/frontend/node_modules/
/.hwcontacts/
```

## Graceful Shutdown

### Spring Boot Shutdown

- `spring.shutdown=graceful` in `application.yaml`
- 30s shutdown phase timeout
- The scheduler stops accepting new dispatches; in-flight runs complete
- Workers' `@PreDestroy` marks themselves `DRAINING` so no new leases arrive

### Docker Compose Shutdown

```powershell
# Graceful stop (recommended)
docker compose down

# Force stop (may lose in-flight state)
docker compose kill
```

### Worker Shutdown Sequence

1. Scheduler stops accepting new work dispatches
2. In-flight runs complete their current attempts
3. Workers receive shutdown signal
4. Workers' `@PreDestroy` executes, marking themselves `DRAINING`
5. No new leases are created after DRAINING state
6. Container process exits after stop grace period

## Requirements Cross-Reference

| Requirement | Implementation |
|-------------|----------------|
| Frontend → Nginx | `127.0.0.1:8080:80` port mapping |
| Nginx → scheduler API | `proxy_pass http://scheduler:8080` via Docker DNS |
| Scheduler → PostgreSQL | `jdbc:postgresql://postgres:5432/job_scheduler` (internal DNS) |
| Scheduler → workers | Work assignments via internal scheduler logic |
| Workers → scheduler | Heartbeat + execution results at `scheduler:8080` |
| PostgreSQL private | No host port mapping in production config |
| Workers → permitted external | `WORKER_HTTP_ALLOWLIST` (default: `scheduler` only) |
| No `localhost` between services | All communication via Docker DNS service names |
| Production secrets from .env | `DB_PASSWORD`, `APP_ADMIN_PASS`, `WORKER_TOKEN`, `REQUIRE_STRONG_SECRETS` |
| Fail-closed secret validation | `StartupSecretsCheck` + `REQUIRE_STRONG_SECRETS=true` |
| Multi-stage builds | Backend: JDK→JRE; Frontend: Node→Nginx |
| Pinned images | No `latest` tags; specific versions per component |
| Persistent PostgreSQL | Named volume `pgdata`; survives restarts |
| Graceful shutdown | `spring.shutdown=graceful` + Docker stop grace periods |
| No development server in production | Production Compose excludes Vite dev server |