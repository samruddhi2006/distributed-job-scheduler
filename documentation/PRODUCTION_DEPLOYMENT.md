# Production Deployment

## Prerequisites

- Docker Desktop or Docker Engine (v20.10+)
- Docker Compose v2 (plugin)
- At least 4GB RAM allocated to Docker Desktop
- Git installed
- 15GB+ disk space for Docker images and volumes

## Development Startup

1. **Clone the repository**
   ```powershell
   git clone <repository-url>
   cd distributed-job-scheduler
   ```

2. **Configure environment variables**
   ```powershell
   # Copy the example env file
   copy .env.example .env
   
   # Edit .env with your local settings:
   # - DB_PASSWORD: PostgreSQL password (required for local dev)
   # - APP_ADMIN_USER: Administrator username (default: admin)
   # - APP_ADMIN_PASS: Administrator password (default: admin123 - change for local dev)
   # - WORKER_TOKEN: Worker bearer token (default: change-me-worker-token - change for local dev)
   # - DJS_PG_HOST_PORT: Host port for PostgreSQL if 5432 is occupied (e.g., 55432)
   # - DB_PASS: Database password (same as DB_PASSWORD, used by Spring Boot)
   # - DISPATCH_MODE: durable (default) | shadow | legacy
   ```
   
3. **Start the development stack**
   ```powershell
   # Start all services (PostgreSQL, Scheduler, 2 Workers, Nginx, Frontend)
   docker compose up -d --build
   
   # Wait for services to become healthy
   # PostgreSQL: pg_isready -U postgres -d job_scheduler
   # Scheduler: curl -sf http://127.0.0.1:8080/actuator/health
   # Nginx: visit http://127.0.0.1:8080
   
   # View service status
   docker compose ps
   ```

4. **Access the application**
   - Frontend: `http://127.0.0.1:8080`
   - Scheduler API: `http://127.0.0.1:8080/api/...` (proxied through Nginx)
   - PostgreSQL: `jdbc:postgresql://127.0.0.1:55432/job_scheduler` (if DJS_PG_HOST_PORT=55432)
   - Health checks: `http://127.0.0.1:8080/actuator/health` (scheduler)

5. **Verify development setup**
   - Login with `admin/admin123` (or your configured credentials)
   - Navigate to overview, jobs, runs pages
   - Create a test job via `POST /api/jobs`
   - Verify worker registration and health

## Production Startup

1. **Configure production environment**
   ```powershell
   # Copy the example env file and set REAL secrets
   copy .env.example .env
   
   # Critical: Set these to non-default production values:
   DB_PASSWORD=<strong-generated-password>
   APP_ADMIN_USER=<admin-username>
   APP_ADMIN_PASS=<strong-admin-password>
   WORKER_TOKEN=<strong-worker-bearer-token>
   REQUIRE_STRONG_SECRETS=true
   
   # Optional: Set DJS_PG_HOST_PORT if 5432 is occupied on the host
   # DJS_PG_HOST_PORT=54320
   ```
   
2. **Pull the latest images (or build from updated Dockerfiles)**
   ```powershell
   docker compose pull
   # Or rebuild from source:
   docker compose up -d --build
   ```
   
3. **Start the production stack**
   ```powershell
   docker compose up -d --build
   ```
   
4. **Verify production startup**
   - All services should be `HEALTHY`
   - Frontend accessible at `http://127.0.0.1:8080`
   - API calls through Nginx work (`/api/health` → 200)
   - No startup secret warnings in Docker/logs
   
5. **Production health verification**
   ```powershell
   # Check all service health statuses
   docker compose ps
   
   # Verify frontend loads
   curl -sf http://127.0.0.1:8080 | findstr "job scheduler"
   
   # Verify API proxy works
   curl -sf http://127.0.0.1:8080/api/actuator/health
   
   # Verify scheduler is healthy
   curl -sf http://127.0.0.1:8080/actuator/health
   ```

## Environment Variables

### Required Production Variables (from `.env.example`)

| Variable | Description | Example |
|----------|-------------|---------|
| `DB_PASSWORD` | PostgreSQL `postgres` user password | `PgS3cR3t2024!` |
| `APP_ADMIN_USER` | Administrator username | `admin` |
| `APP_ADMIN_PASS` | Administrator password | `Adm!n2024!Sec` |
| `WORKER_TOKEN` | Worker bearer token (sent in `Authorization` header) | `WrK3rT0k3n!@#` |
| `REQUIRE_STRONG_SECRETS` | Fail startup if default credentials detected | `true` |

### Development Overrides

| Variable | Description | Default |
|----------|-------------|---------|
| `DJS_PG_HOST_PORT` | Host port mapping for PostgreSQL (if 5432 is occupied) | (empty, direct mapping) |
| `DISPATCH_MODE` | Dispatch engine selection | `durable` |
| `WORKER_MAX_CONCURRENCY` | Max concurrent runs per worker (0 = unlimited) | `0` |
| `WORKER_HEARTBEAT_TIMEOUT_S` | Scheduler lease timeout in seconds | `90` |
| `WORKER_OFFLINE_TIMEOUT_S` | Worker offline timeout in seconds | `300` |
| `SCHEDULER_LEASE_SECONDS` | Lease duration for RUNNING claims | `60` |
| `SCHEDULER_DISPATCH_CONCURRENCY` | Max concurrent dispatches per tick | `4` |
| `SCHEDULER_MISFIRE_POLICY` | Misfire handling policy | `LATEST_ONLY` |
| `ALLOW_SIGNUP` | Allow new account signup (dev only) | `true` |
| `AUTH_TOKEN_TTL_HOURS` | Bearer token lifetime in hours | `12` |
| `ADMIN_RESET_ON_BOOT` | Force admin password reset on boot | `false` |

### Variable Source Priority

1. Docker Compose environment (highest priority)
2. `.env` file in project root
3. System environment variables
4. `application.yaml` Spring Boot defaults (lowest priority)

## Docker Build Process

### Backend Image

```powershell
# Build from project root (Dockerfile)
docker build -t distributed-job-scheduler/scheduler .

# Or using Docker Compose
docker compose up -d --build
```

**Build stages:**
1. **Maven dependency resolution**: `./mvnw -q dependency:go-offline`
2. **Compile**: `./mvnw -q package -DskipTests`
3. **Runtime**: `eclipse-temurin:17-jre-focal` → `useradd appuser` → `COPY app.jar` → `USER appuser` → `EXPOSE 8080` → `ENTRYPOINT ["java", "-jar", "app.jar"]`

**Dockerfile improvements over previous version:**
- Uses `eclipse-temurin:17-jre-focal` (smaller than JDK)
- Adds non-root user `appuser` (UID 10001)
- Adds `HEALTHCHECK` via `/actuator/health` using `curl`
- Exposes only port 8080 (was 8080 8081)
- Non-root user prevents privilege escalation

### Frontend Image

```powershell
# Build from frontend directory
docker build -t distributed-job-scheduler/frontend ./frontend
```

**Build stages:**
1. **Build stage**: `node:20-alpine` → `npm ci` → `npm run build` → produces `dist/`
2. **Runtime stage**: `nginx:1.27-alpine` → copy `nginx.conf` → copy `dist/` → `EXPOSE 80` → `HEALTHCHECK` `wget -q -O /dev/null http://127.0.0.1/`

**Nginx configuration improvements:**
- Same-origin API proxy (`/api` → scheduler via Docker DNS)
- React Router SPA fallback (`try_files $uri $uri/ /index.html`)
- Cache headers: static assets `max-age=3600`, HTML `no-cache`
- No development Vite server in production image

## Compose Service Architecture

### Service Dependencies

```yaml
# Key dependency relationships
postgres:         # No dependencies - starts independently
nginx:            → postgres: healthy (not strictly required, nginx just needs to serve)
scheduler:        → postgres: healthy
worker-1:         → postgres: healthy
worker-2:         → postgres: healthy
```

### Important Notes on `depends_on`

- `depends_on` with `condition: service_healthy` ensures PostgreSQL is healthy before dependent services start
- `depends_on` **does not** guarantee application readiness - use health checks separately
- The scheduler and workers depend on PostgreSQL being healthy, not just running
- Nginx depends on scheduler for the `/api` proxy, but can serve static HTML even if scheduler is down

### Service Ports (Production)

| Service | Exposed Ports | Access Pattern |
|---------|--------------|----------------|
| nginx | `127.0.0.1:8080:80` | Browser → `http://127.0.0.1:8080` |
| postgres | None (private) | Internal only: `postgres:5432` |
| scheduler | None (private) | Internal only: `scheduler:8080` (through nginx) |
| worker-1 | None (private) | Internal only: communicates with scheduler |
| worker-2 | None (private) | Internal only: communicates with scheduler |

### Development Port Extensions (via `.env`)

- `DJS_PG_HOST_PORT=55432` → `127.0.0.1:55432:5432` for PostgreSQL local dev
- Scheduler dev port: add `ports: - "127.0.0.1:8080:8080"` to scheduler service
- Worker dev ports: add `ports: - "127.0.0.1:8081:8081"` and `127.0.0.1:8082:8081` for worker-1 and worker-2

## Database Migration Process

### Validate Migrations Before Applying

```powershell
# Check Flyway status and validate migrations
docker compose exec scheduler ./mvnw flyway:info

# Expected output: V1 through V17 applied, with no pending migrations
# If migrations fail validation, inspect the error and fix the migration file
```

### Apply New Migrations

```powershell
# Add a new migration file
# src/main/resources/db/migration/V18__description.sql

# Run migration
docker compose exec scheduler ./mvnw flyway:migrate

# Verify
docker compose exec scheduler ./mvnw flyway:info
```

### Do NOT Do These Things

- ❌ Do not enable `baseline-on-migrate` in production without understanding the implications
- ❌ Do not use `flyway repair` to fix checksum issues - instead, document the checksum repair transparently
- ❌ Do not run migrations out-of-order as a production workaround
- ❌ Do not modify already-applied migration files

### Inspect Flyway Schema History

```powershell
# View applied migrations and their details
docker compose exec scheduler ./mvnw flyway:info

# View migration execution times, checksums, and descriptions
# Schema history stored in flyway_schema_history table (PostgreSQL)

# To manually inspect the PostgreSQL database:
psql -U postgres -d job_scheduler -c "SELECT * FROM flyway_schema_history ORDER BY installed_rank;"
```

## Backup and Recovery

### PostgreSQL Backup

```powershell
# Take a logical backup using pg_dump
docker compose exec postgres pg_dump -U postgres -d job_scheduler > backup-$(date +%Y%m%d).sql

# Or using Docker volume copy (if using named volume)
docker run --rm -v pgdata:/source -v /backup:/backup alpine tar czf /backup/pgdata.tar.gz -C /source .

# Recommended: Schedule daily backups via cron or task scheduler
```

### PostgreSQL Recovery

```powershell
# Stop the current PostgreSQL container
docker compose stop postgres

# Remove the PostgreSQL container (keep the volume!)
docker compose rm postgres

# Start a new PostgreSQL container with the same volume
docker compose up -d postgres

# Restore from backup
docker compose exec postgres psql -U postgres -d job_scheduler < /path/to/backup-20240101.sql

# Or restore using volume backup
docker run --rm -v pgdata:/source -v /backup:/backup alpine tar xzf /backup/pgdata.tar.gz -C /
```

### Flyway Schema History Recovery

- Flyway schema history is stored in the `flyway_schema_history` table in the `job_scheduler` database
- When restoring a database backup, the Flyway history is included
- To re-apply migrations after restore: `docker compose exec scheduler ./mvnw flyway:migrate`
- To check if migrations need re-applying: `docker compose exec scheduler ./mvnw flyway:info`

## Upgrade and Rollback Strategy

### Upgrade Strategy (New Version Deployment)

1. **Build new Docker images**: `docker compose up -d --build`
2. **Run database migrations**: `docker compose exec scheduler ./mvnw flyway:migrate`
3. **Verify health**: `docker compose ps` and API health checks
4. **Monitor**: Check logs for errors during the transition period
5. **Rollback if needed**: `docker compose down` → `docker compose up` (previous version)

### Rollback Strategy

```powershell
# Option 1: Revert to previous Docker Compose configuration
docker compose down
# Restore previous docker-compose.yml and .env
docker compose up -d

# Option 2: Roll back specific service images
docker compose pull scheduler  # Pull previous scheduler image tag
docker compose up -d scheduler

# Option 3: Database point-in-time recovery
# Use PostgreSQL backup and restore (see Backup and Recovery section)
```

### Image Updates Without Losing Database Data

```powershell
# 1. Pull new images (preserves existing pgdata volume)
docker compose pull

# 2. Run migrations to validate new schema changes
docker compose exec scheduler ./mvnw flyway:info

# 3. Restart services
docker compose up -d

# 4. Verify data integrity
# - Check run/attempt records still exist
# - Verify Flyway schema history is consistent
# - Test job creation and execution
```

## Logs and Troubleshooting

### View Service Logs

```powershell
# All services
docker compose logs -f

# Specific service
docker compose logs -f scheduler
docker compose logs -f worker-1
docker compose logs -f nginx
docker compose logs -f postgres
```

### Common Issues

| Problem | Cause | Solution |
|---------|-------|----------|
| Nginx 502 Bad Gateway | Scheduler not healthy or not running | `docker compose ps` → check scheduler status → `docker compose logs -f scheduler` |
| CORS errors | Browser calling API directly | Use Nginx proxy at `http://127.0.0.1:8080/api/...` |
| PostgreSQL connection failed | DB_PASSWORD not set or wrong | Check `.env` has `DB_PASSWORD=<value>` → `docker compose restart postgres` |
| Worker not registering | WORKER_TOKEN mismatch | Ensure `.env` has matching `WORKER_TOKEN` in scheduler and worker services |
| Health check failing | Service startup delay | Check `docker compose logs -f <service>` for startup errors |
| 404 on SPA routes | Browser refresh on `/dashboard` etc. | Nginx config includes `try_files $uri $uri/ /index.html` |
| `REQUIRE_STRONG_SECRETS` startup fail | Default credentials detected | Set `REQUIRE_STRONG_SECRETS=true` only in production; provide real secrets in `.env` |

### Viewing Application Logs

```powershell
# Scheduler application logs (container)
docker compose logs -f scheduler | grep -E "(SECRETS|ERROR|WARN)"

# Worker application logs
docker compose logs -f worker-1 | grep -E "(heartbeat|registration|execution)"

# Nginx logs
docker compose exec nginx cat /var/log/nginx/access.log | tail -20

# PostgreSQL logs
docker compose exec postgres cat /var/log/postgresql/postgresql-16-main.log | tail -20
```

## How to Stop the Application Safely

```powershell
# Graceful stop - allows in-flight runs to complete
docker compose down

# Or stop individual services
docker compose stop

# Force stop (may lose in-flight state)
docker compose kill
```

**Do not run** `docker compose down -v` as a normal stop or upgrade procedure - this will delete the PostgreSQL data volume and all stored job data.

## Security Requirements

### Credential Rules

1. **Never commit `.env` files** containing real secrets to Git
2. **Set `REQUIRE_STRONG_SECRETS=true`** in production `.env`
3. **Rotate secrets** periodically (admin password, worker token, DB password)
4. **Never use development defaults in production**:
   - `admin123` → never production admin password
   - `change-me-worker-token` → never production worker token
   - `admin` → never production DB password
   - `db` → never production DB user (use `postgres` via internal only)

### Secret Provisioning Workflow

```powershell
# 1. Generate strong secrets (use a password manager or $ pwsh -Command "Random -Password 32")
# 2. Set in .env (never commit the .env file itself)
echo "DB_PASSWORD=PgS3cR3t2024!" >> .env
echo "APP_ADMIN_PASS=Adm!n2024!Sec" >> .env
echo "WORKER_TOKEN=WrK3rT0k3n!@#" >> .env
echo "REQUIRE_STRONG_SECRETS=true" >> .env

# 3. Verify startup passes secrets check
docker compose up -d --build 2>&1 | findstr "SECRETS"

# 4. If startup fails, review which defaults are still in use and update .env
```

### Outbound Egress / SSRF Protection

- **Worker HTTP allowlist**: Default `scheduler` only; `httpbin.org` only for development API job execution
- **OutboundHttpPolicy**: Resolution-based egress metadata blocks provide SSRF protection for API job executor
- **Resolution-based policy**: `OutboundHttpPolicy` + metadata blocks protect against SSRF when `httpbin.org` is in the allowlist
- **Security consideration**: External host (`httpbin.org`) in allowlist enables SSRF if job URLs are malicious; rated Medium in roadmap
- **Production deployment**: Do NOT include `httpbin.org` in production allowlist unless API job execution to external hosts is required
- **If external job execution is needed**: Configure `OutboundHttpPolicy` resolution-based metadata blocks as well as the allowlist

## Stopping the Application Safely

```powershell
# Graceful shutdown - allows in-flight runs to complete naturally
docker compose down

# What docker compose down does:
# - Stops all containers
# - Removes containers (but NOT volumes - data persists)
# - Removes the default network
# - PostgreSQL data in pgdata volume survives

# What docker compose down -v DOES (avoid in production):
# - Removes the pgdata volume
# - DELETES all PostgreSQL data (runs, attempts, jobs)
# - Requires full re-setup on restart

# To safely upgrade/restart without data loss:
docker compose stop       # Stop containers
# Make changes, then:
docker compose up -d        # Start containers (data persists in pgdata volume)
```

---

**Last updated**: 2026-12-25

**Contact**: Refer to team documentation for secret provisioning and security questions.

**Support**: Issues with deployment should reference the Docker architecture diagram and environment configuration sections.