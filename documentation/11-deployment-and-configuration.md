# Deployment and Configuration

## Docker Deployment

### docker-compose.yml Services

The project uses Docker Compose to orchestrate all services:

| Service | Image | Ports | Description |
|---|---|---|---|
| `postgres` | `postgres:16` | 5432:5432 | PostgreSQL 16 database, volume `pgdata` |
| `scheduler` | Built JAR + scheduler profile | 8080:8080 | Spring Boot with `profile=scheduler` |
| `worker-1` | Built JAR + worker profile | 8081:8081 | Spring Boot with `profile=worker`, `WORKER_NAME=worker-1` |
| `worker-2` | Built JAR + worker profile | 8082:8082 | Spring Boot with `profile=worker`, `WORKER_NAME=worker-2` |
| `frontend` | `nginx:alpine` | 3000:80 | Serves React bundle, proxies `/api` to scheduler:8080 |

### Environment Configuration

All configuration via environment variables (see `application.yaml`). Key variables:

| Variable | Default | Description |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/job_scheduler` | PostgreSQL JDBC URL |
| `DB_USER` | `postgres` | Database username |
| `DB_PASS` | `admin` | Database password |
| `SCHEDULER_POLL_MS` | `10000` | Scheduler poll interval (ms) |
| `SCHEDULER_LEASE_SECONDS` | `60` | Lease duration for RUNNING claims |
| `WORKER_NAME` | `worker-1` | Worker identifier |
| `WORKER_HOST` | `localhost` | Worker host |
| `WORKER_PORT` | `8081` | Worker HTTP port |
| `WORKER_TOKEN` | `change-me-worker-token` | Auth token for worker ingress |
| `AUTH_TOKEN_TTL_HOURS` | `12` | Session token TTL |
| `ALLOW_SIGNUP` | `true` | Allow self-service signup |
| `REQUIRE_STRONG_SECRETS` | `false` | Fail startup with default credentials |

### Production Considerations

- **TLS**: Terminate TLS at reverse proxy/ingress; set `WORKER_HTTP_SCHEME=https`
- **Generated secrets**: Set `REQUIRE_STRONG_SECRETS=true` in production; fail startup with defaults (`admin/admin123`, `change-me-worker-token`)
- **Database backups**: Regular `pg_dump` of `job_scheduler` database
- **Flyway migrations**: V1-V16 additive only; never set `ddl-auto=update`
- **Resource limits**: Define CPU/memory limits for Kubernetes deployment
- **Health checks**: `/actuator/health` (liveness/readiness)

### Configuration Files

#### `src/main/resources/application.yaml`
Main Spring Boot configuration covering:
- Datasource (HikariCP pool)
- JPA/Hibernate (ddl-auto=validate, show-sql)
- Scheduler properties (poll interval, lease, retry, dispatch)
- Worker properties (heartbeat, capabilities, concurrency)
- Security (auth token TTL, admin reset, strong secrets)
- Management endpoints (exposure, health details)
- Logging pattern (requestId correlation)

#### `src/main/resources/application-scheduler.yaml`
Scheduler-specific overrides and properties.

#### `src/main/resources/application-worker.yaml`
Worker-specific overrides and properties.

## Local Development

### Prerequisites
- Docker and Docker Compose
- Java 17 Maven (`./mvnw`)
- Node.js + npm (for frontend)

### Startup
```bash
# From project root
docker compose up --build
```

### Access Points
- Dashboard (FlowOps Console): http://localhost:3000
- Scheduler API: http://localhost:8080
- Swagger/OpenAPI: http://localhost:8080 (actuator endpoints)
- Prometheus metrics: http://localhost:8080/actuator/prometheus

### Shutdown
```bash
docker compose down
```

### Rebuild & Recreate
```bash
docker compose up --build --force-recreate
```

## Environment Setup

### `.env` File
Create `.env` from `.env.example` with real secrets:

```
# Database
DB_URL=jdbc:postgresql://localhost:5432/job_scheduler
DB_USER=postgres
DB_PASS=<strong-password>

# Scheduler
SCHEDULER_POLL_MS=10000
SCHEDULER_LEASE_SECONDS=60
SCHEDULER_DISPATCH_CONCURRENCY=4
SCHEDULER_DISPATCH_QUEUE_CAPACITY=100

# Worker
WORKER_NAME=worker-1
WORKER_HOST=localhost
WORKER_PORT=8081
WORKER_TOKEN=<strong-token>
WORKER_HEARTBEAT_MS=30000
WORKER_HEARTBEAT_TIMEOUT_S=90
WORKER_OFFLINE_TIMEOUT_S=300

# Security
AUTH_TOKEN_TTL_HOURS=12
REQUIRE_STRONG_SECRETS=true
ALLOW_SIGNUP=true

# Retry
RETRY_BASE_DELAY_S=60
RETRY_MAX_DELAY_S=3600
RETRY_MULTIPLIER=2.0
RETRY_JITTER_PERCENT=100

# Dispatch
DISPATCH_MODE=durable  # legacy|shadow|durable
```

### Production Checklist
- [ ] TLS terminated at reverse proxy/ingress
- [ ] `REQUIRE_STRONG_SECRETS=true` with generated secrets
- [ ] Database backups configured
- [ ] Health checks armed (scheduler, worker, postgres)
- [ ] Prometheus metrics exposed and monitored
- [ ] Resource limits defined
- [ ] Rollback procedure documented and tested
- [ ] Backup/restore drill executed
- [ ] Rollback drill executed (legacy ↔ durable)
- [ ] `npm audit` clean in CI
- [ ] Dependency vulnerability scan (OWASP/Trivy)

## Flyway Migration Management

### Migration Policy
- **Additive-only after V9**: V1-V9 are frozen history
- **New migrations are additive**: Add new tables, columns, or constraints; never modify or drop existing
- **V10+**: Worker lifecycle, EXHAUSTED status, misfire policies, one-time scheduling, interval scheduling, worker management, failure recovery

### Running Migrations
```bash
# Initialize empty database
docker exec -i <postgres-container> bash -c \
  "PGPASSWORD=<password> psql -U <user> -d job_scheduler -c 'FLYWAY BASELINE -baselineVersion=1;'"

# Run pending migrations
docker exec <postgres-container> bash -c \
  "PGPASSWORD=<password> flyway migrate"

# Check migration status
docker exec <postgres-container> bash -c \
  "PGPASSWORD=<password> flyway status"

# Info about applied migrations
docker exec <postgres-container> bash -c \
  "PGPASSWORD=<password> flyway info"
```

### Migration Versions
- V1: Baseline (initial schema)
- V2: Run attempt table
- V3: ShedLock table
- V4: Scheduling entities
- V5: Run operations support
- V6: Alignment scripts
- V7: Dispatcher indexes
- V8: Audit events
- V9: Auth users tokens
- V10: Worker lifecycle
- V11: EXHAUSTED status
- V12: Misfire policy
- V13: One-time scheduling
- V14: Interval scheduling
- V15: Worker management
- V16: Failure recovery (Feature 6)

### Rollback Strategy
- **Code downgrade**: Redeploy previous image; new columns are nullable, forward-compatible reads
- **Data forward-compatible**: New code can read newer columns; writes omit them
- **Test rollback**: Always test in staging before relying on rollback
- **Never set `ddl-auto=update`**: Always use Flyway for schema evolution

## graceful Shutdown

The application uses graceful shutdown configured in `application.yaml`:

- `spring.shutdown.grace-period`: Default 30s grace period for in-flight requests
- Scheduler stops accepting new claims, lets in-flight work complete
- Worker's `@PreDestroy` marks itself DRAINING so no new leases arrive
- Ensures no data corruption during deployments

## Nginx Configuration (Frontend)

The frontend nginx reverse proxy:

- Serves static React bundle on port 80
- Proxies `/api/*` to scheduler:8080 (avoids CORS, maintains basic auth same-origin)
- Health check endpoint forwarding
- SSL termination configurable for production

```nginx
# Simplified nginx.conf
events { worker_connections 1024; }
http {
    server {
        listen 80;
        location /api/ {
            proxy_pass http://localhost:8080;
            proxy_set_header Host $host;
            proxy_set_header X-Real-IP $remote_addr;
        }
        location / {
            root /usr/share/nginx/html;
            index index.html;
        }
    }
}
```