# Requirements

## Functional Requirements

### Job Management
- **Create Job**: POST /jobs with job definition (name, type, schedule type, configuration)
- **List Jobs**: GET /jobs with optional filters (status, type, scheduleType, search)
- **Get Job**: GET /jobs/{id}
- **Update Job**: PUT /jobs/{id} (full replacement) or PATCH /jobs/{id}/pause/resume
- **Delete Job**: DELETE /jobs/{id} (pauses if terminal history exists)
- **Pause/Resume Job**: PATCH /jobs/{id}/pause and PATCH /jobs/{id}/resume

### Scheduling
- **CRON Scheduling**: 6-field Spring cron expression (e.g., `0 */5 * * * *`)
- **INTERVAL Scheduling**: Fixed-rate with intervalValue + intervalUnit (SECONDS/MINUTES/HOURS/DAYS, max 10 years)
- **ONCE Scheduling**: One-time execution with runAt (ISO-8601 UTC) or delay (seconds)
- **Misfire Policies**: SKIP (drop missed), LATEST_ONLY (collapse to latest), CATCH_UP (run every missed slot bounded by max-catchup-slots)
- **Schedule Validation**: Preview next fire times without persistence

### Job Execution
- **Manual Trigger**: POST /runs/jobs/{jobId}/execute with Idempotency-Key header (returns existing run if idempotent)
- **Run Retrieval**: GET /runs with filters (status, jobId, workerId, from/to datetime, failureCategory, deadLettered, search, sort, direction)
- **Get Run**: GET /runs/{id}
- **Retry Run**: POST /runs/{id}/retry (attempts remaining) or with overrideExhausted (ADMIN only)
- **Rerun**: POST /runs/{id}/rerun (terminal sources only, new manual run)
- **Cancel Run**: POST /runs/{id}/cancel (QUEUED stops durably, RUNNING sets cancelRequested)

### Worker Management
- **List Workers**: GET /workers with filters (status, search)
- **Get Worker**: GET /workers/{id}
- **Register Worker**: POST /workers (upsert by workerName → ACTIVE + heartbeat)
- **Worker Heartbeat**: POST /workers/{id}/heartbeat
- **Enable/Disable Worker**: POST /workers/{id}/enable, POST /workers/{id}/disable
- **Drain Worker**: POST /workers/{id}/drain (stops new leases, finishes in-flight)
- **Active Workers**: GET /workers/active

### Authentication
- **Signup**: POST /auth/signup (OPERATOR; first account on empty DB becomes ADMIN)
- **Login**: POST /auth/login (Bearer token or DB-backed Basic auth)
- **Me**: GET /auth/me (current principal)
- **Change Password**: POST /auth/change-password
- **Logout**: POST /auth/logout
- **Users**: GET /users (ADMIN), PATCH /users/{id} (role/enable change)

### Monitoring & Audit
- **Health Check**: GET /actuator/health (UP status)
- **Monitoring Summary**: GET /monitoring/summary (sanitized aggregates)
- **Audit Trail**: GET /audit (admin paginated trail with filters)
- **Failure Summary**: GET /runs/failures/summary
- **Dead Letters**: GET /runs/dead-letters

### Status Vocabulary
- **Internal Run Status**: QUEUED, RUNNING, SUCCEEDED, FAILED, EXHAUSTED, CANCELLED
- **Internal Job Status**: ACTIVE, PAUSED, COMPLETED, FAILED
- **Public Status (API)**: PENDING, RUNNING, RETRYING, COMPLETED, FAILED, CANCELLED
- Mapping: QUEUED→PENDING (0 attempts) or RETRYING (>0 attempts); SUCCEEDED→COMPLETED; FAILED/EXHAUSTED→FAILED; CANCELLED→CANCELLED

## Non-Functional Requirements

### Availability
- Scheduler poll cadence: 10 seconds (configurable via SCHEDULER_POLL_MS)
- Retry poll cadence: 5 seconds (configurable via SCHEDULER_RETRY_POLLER_MS)
- Lease duration: 60 seconds (configurable via SCHEDULER_LEASE_SECONDS)
- Health checks: /actuator/health returns UP

### Security
- Role-based access: ADMIN and OPERATOR roles
- Bearer token authentication (opaque, SHA-256 at rest, TTL 12 hours)
- DB-backed HTTP Basic auth for scripts/back-compat
- Auth throttling: 429 after sustained failures
- REQUIRE_STRONG_SECRETS: fail startup with default credentials

### Performance
- Dispatch concurrency: 4 (configurable via SCHEDULER_DISPATCH_CONCURRENCY)
- Dispatch queue capacity: 100 (configurable via SCHEDULER_DISPATCH_QUEUE_CAPACITY)
- Retry batch size: 50 (configurable via SCHEDULER_RETRY_BATCH_SIZE)
- Max concurrent runs per worker: configurable via WORKER_MAX_CONCURRENCY (0 = unlimited)

### Reliability
- Atomic claims via PostgreSQL SELECT FOR UPDATE
- Fencing token (monotonic per claim) prevents stale ownership
- Full-jitter exponential backoff for retries (base configurable, multiplier 2.0, jitter 100%)
- Lease reconciler recovers expired runs every 30 seconds
- Duplicate prevention via UNIQUE(job_id, occurrence_key) and UNIQUE(idempotency_key)

### Operations
- Docker Compose: postgres:16 + scheduler + 2 workers + frontend
- Flyway migrations V1-V16 (additive only)
- Health checks: /actuator/health, /actuator/prometheus
- Metrics: Micrometer/Prometheus integration (16 counters + gauges)
- Graceful shutdown configured

### Database
- PostgreSQL 16 with Flyway migration management
- Connection pool: HikariCP (max-pool 10, min-idle 2)
- Connection URL: jdbc:postgresql://localhost:5432/job_scheduler
- Default credentials: postgres/admin (must be changed for production)

### Configuration Environment Variables
See application.yaml for all configurable properties including:
- DB_URL, DB_USER, DB_PASS, DB_POOL_SIZE, DB_POOL_MIN_IDLE
- SCHEDULER_POLL_MS, SCHEDULER_LEASE_SECONDS, SCHEDULER_DISPATCH_CONCURRENCY
- WORKER_NAME, WORKER_HOST, WORKER_PORT, WORKER_TOKEN
- AUTH_TOKEN_TTL_HOURS, ALLOW_SIGNUP, REQUIRE_STRONG_SECRETS
- And 50+ more configuration properties