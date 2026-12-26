# Architecture â€” the whole system in plain words

> Companion to `execute.md` (how to run it) and `documentation/invariants.md` (the
> guarantees). Diagrams are Mermaid (render in GitHub, VS Code, Notion, etc.).

---

## 1. The one-paragraph version

A user defines **jobs** ("call this URL every 5 minutes"). A **scheduler**
watches the clock, and when a job is due it hands the work to a **worker**
over HTTP. The worker does the work (HTTP call, SQL query, or script) and
reports back. Every handoff and every outcome is written to **PostgreSQL**,
so restarts, crashes, and duplicate messages are all recoverable. A **React +
TypeScript console (FlowOps)** shows jobs, runs, workers, and health â€” it only
ever reads what the database persisted, never guesses.

---

## 2. System Context Diagram

```mermaid
C4Context
    title System Context â€” Distributed Job Scheduler + FlowOps

    Person(operator, "Operator", "Uses FlowOps dashboard to manage jobs, view runs, monitor workers")
    Person(dev, "Developer", "Integrates via REST API (scripts, CI/CD)")

    System_Boundary(c1, "Distributed Job Scheduler Platform") {
        System(frontend, "FlowOps Console", "React + TypeScript + nginx", "Operations UI at :3000")
        System(scheduler, "Scheduler Service", "Spring Boot 4 (profile=scheduler)", "REST API :8080, scheduling, dispatch, reconciliation")
        System(worker, "Worker Service", "Spring Boot 4 (profile=worker)", "Executes jobs :8081/:8082, renews leases")
        SystemDb(db, "PostgreSQL 16", "Single source of truth", "Jobs, runs, attempts, workers, audit, users")
    }

    Rel(operator, frontend, "HTTPS", "Browser UI")
    Rel(dev, scheduler, "HTTPS / REST", "API calls (Basic / Bearer)")
    Rel(frontend, scheduler, "HTTPS /api/*", "Proxied via nginx")
    Rel(scheduler, db, "JDBC", "Reads/writes all durable state")
    Rel(worker, db, "JDBC", "Reads job defs, writes attempts, heartbeats")
    Rel(scheduler, worker, "HTTP POST /worker/executions", "Dispatch with lease token + fencing")
```

---

## 3. Container Diagram

```mermaid
C4Container
    title Container Diagram â€” Deployment Units

    Container_Boundary(scheduler_b, "Scheduler Process") {
        Container(api, "REST API", "Spring MVC", "Controllers: /jobs, /runs, /workers, /auth, /audit, /monitoring")
        Container(sched_loop, "JobScheduler", "Spring @Scheduled + ShedLock", "Cron evaluation, run materialization (15s)")
        Container(retry_loop, "RetryPoller", "Spring @Scheduled + ShedLock", "Dispatch due retries (15s, sole dispatcher)")
        Container(reconciler, "LeaseReconciler", "Spring @Scheduled + ShedLock", "Recover expired leases (30s, per-run TX)")
        Container(health_mon, "WorkerHealthMonitor", "Spring @Scheduled + ShedLock", "Heartbeat ONLINEâ†’STALEâ†’OFFLINE (30s)")
    }

    Container_Boundary(worker_b, "Worker Process (Ã—N)") {
        Container(worker_api, "Worker Ingress", "Spring MVC", "POST /worker/executions (X-Worker-Token)")
        Container(exec_svc, "WorkerExecutionService", "Spring Service", "Routes to executor, renews lease")
        Container(exec_factory, "JobExecutorFactory", "Strategy Pattern", "Selects API / SCRIPT / DATABASE executor")
        Container(api_exec, "ApiJobExecutor", "HttpClient + OutboundHttpPolicy", "SSRF-protected HTTP calls")
        Container(script_exec, "ScriptJobExecutor", "ProcessBuilder", "Disabled by default, cwd + timeout jail")
        Container(db_exec, "DatabaseJobExecutor", "JdbcTemplate", "Read-only, 1000-row cap, query timeout")
    }

    ContainerDb(db, "PostgreSQL 16", "Flyway V1-V15", "jobs, job_run, job_attempt, workers, app_users, auth_tokens, audit_events, shedlock")

    Container(frontend, "FlowOps Console", "React 19 + TypeScript + Vite + nginx", "18 pages, dark/light theme, a11y, Ctrl+K palette")

    Rel(api, db, "JPA/Hibernate", "Transactional reads/writes")
    Rel(sched_loop, db, "JPA", "Locks job row, creates job_run")
    Rel(retry_loop, db, "JPA", "Claims runs, updates status")
    Rel(reconciler, db, "JPA", "Per-run REQUIRES_NEW TX")
    Rel(health_mon, db, "JPA", "Updates worker status")
    Rel(worker_api, db, "JPA", "Reads job, writes attempt")
    Rel(exec_svc, db, "JPA", "Renews lease")
    Rel(scheduler, worker, "HTTP POST", "Dispatch with lease context")
    Rel(frontend, api, "HTTPS /api/*", "Same-origin via nginx proxy")
```

---

## 4. Component Diagram (Scheduler)

```mermaid
C4Component
    title Component Diagram â€” Scheduler Internals

    Component(scheduler_main, "DistributedJobSchedulerApplication", "Spring Boot", "Entry point, @EnableScheduling, profiles")

    Component(job_ctrl, "JobController", "Spring MVC", "POST/GET/PUT/DELETE /jobs, pause/resume")
    Component(run_ctrl, "RunController", "Spring MVC", "POST /runs/jobs/{id}/execute, retry, rerun, cancel, GET /runs")
    Component(worker_ctrl, "WorkerController", "Spring MVC", "POST/GET/DELETE /workers, heartbeat, drain, enable, disable")
    Component(auth_ctrl, "AuthController", "Spring MVC", "signup, login, logout, me, change-password")
    Component(audit_ctrl, "AuditController", "Spring MVC", "GET /audit (ADMIN)")
    Component(monitor_ctrl, "MonitoringController", "Spring MVC", "GET /monitoring/summary")
    Component(legacy_exec_ctrl, "JobExecutionController", "Spring MVC", "GET /executions (legacy read-only)")

    Component(job_svc, "JobService", "Service", "CRUD, validation, payload versioning")
    Component(run_ops_svc, "RunOpsService", "Service", "Manual trigger, retry, rerun, cancel, search")
    Component(sched_svc, "SchedulingService", "Service", "ensureDueRun, cron/interval eval, misfire policies, cursor + miss-age bounds")
    Component(lease_claim, "LeaseClaimService", "Service", "Atomic claim: lock job â†’ lock worker â†’ assignable/capacity re-check â†’ lock run â†’ fenced attempt")
    Component(run_svc, "JobRunService", "Service", "getOrCreateRun, recordAttemptResult (fenced), consumeLegacyDispatch")
    Component(retry_policy, "RetryPolicy", "Service", "Full-jitter exponential backoff: U(0, min(max, baseÂ·2â¿))")
    Component(worker_sel, "WorkerSelectionService", "Service", "Hard filter: enabled/ACTIVE/non-draining/ONLINE, fresh heartbeat, capability, capacity; no fallback")
    Component(worker_svc, "WorkerService", "Service", "Registration, heartbeat, deregistration")
    Component(dispatcher, "DueRunDispatcher", "Service", "Claim â†’ dispatch â†’ fenced ack (THE only dispatcher)")
    Component(lease_renewer, "LeaseRenewer", "Service", "Worker-side lease renewal every ~20s")

    Component(job_repo, "JobRepository", "Spring Data JPA", "findByIdForUpdate, findByStatus (paged)")
    Component(run_repo, "JobRunRepository", "Spring Data JPA", "findByIdForUpdate, findByStatusAndNextAttemptAtBefore, findByJobIdAndOccurrenceKey")
    Component(attempt_repo, "JobAttemptRepository", "Spring Data JPA", "findByRunIdAndAttemptNumber, findByRunIdOrderByAttemptNumberAsc")
    Component(worker_repo, "WorkerRepository", "Spring Data JPA", "findByLastHeartbeatBefore, selectable query, findByIdForUpdate, findByStatus")
    Component(user_repo, "AppUserRepository", "Spring Data JPA", "findByUsernameIgnoreCase")
    Component(audit_repo, "AuditEventRepository", "Spring Data JPA", "Audit trail queries")

    Component(audit_svc, "AuditService", "Service", "Same-TX audit writes, redaction")
    Component(auth_svc, "AuthService", "Service", "Signup, login, password change, session mgmt")
    Component(token_svc, "TokenService", "Service", "Opaque token issue/validate/revoke (SHA-256 at rest)")
    Component(metrics, "SchedulerMetrics", "Micrometer", "Bounded-cardinality counters/gauges")
    Component(tracer, "TracerService", "MDC", "traceId = job-<id>-run-<id>-attempt-<n>")

    Rel(job_ctrl, job_svc, "Calls")
    Rel(run_ctrl, run_ops_svc, "Calls")
    Rel(worker_ctrl, worker_svc, "Calls")
    Rel(auth_ctrl, auth_svc, "Calls")
    Rel(audit_ctrl, audit_svc, "Calls")
    Rel(monitor_ctrl, metrics, "Reads")

    Rel(job_svc, job_repo, "Uses")
    Rel(run_ops_svc, run_repo, "Uses")
    Rel(run_ops_svc, attempt_repo, "Uses")
    Rel(sched_svc, job_repo, "Uses")
    Rel(sched_svc, run_repo, "Uses")
    Rel(lease_claim, job_repo, "Locks job row (SELECT FOR UPDATE)")
    Rel(lease_claim, run_repo, "Locks run row (SELECT FOR UPDATE)")
    Rel(run_svc, run_repo, "Uses")
    Rel(run_svc, attempt_repo, "Uses")
    Rel(worker_sel, worker_repo, "Uses")
    Rel(worker_svc, worker_repo, "Uses")
    Rel(dispatcher, lease_claim, "Claims run")
    Rel(dispatcher, run_svc, "Records attempt result")
    Rel(dispatcher, worker_sel, "Selects worker")
    Rel(lease_renewer, run_repo, "Extends lease_expires_at")

    Rel(audit_svc, audit_repo, "Writes in same TX")
    Rel(auth_svc, user_repo, "Uses")
    Rel(auth_svc, token_svc, "Issues/revokes tokens")
    Rel(token_svc, db, "auth_tokens table")
```

---

## 5. Component Diagram (Worker)

```mermaid
C4Component
    title Component Diagram â€” Worker Internals

    Component(worker_main, "DistributedJobSchedulerApplication (worker profile)", "Spring Boot", "No scheduling loops, only worker ingress")

    Component(worker_exec_ctrl, "WorkerExecutionController", "Spring MVC", "POST /worker/executions (X-Worker-Token)")
    Component(worker_exec_svc, "WorkerExecutionService", "Service", "Validates lease, routes to executor, renews lease")
    Component(exec_factory, "JobExecutorFactory", "Strategy", "Maps JobType â†’ JobExecutor")
    Component(api_exec, "ApiJobExecutor", "Executor", "HttpClient + OutboundHttpPolicy (SSRF protection)")
    Component(script_exec, "ScriptJobExecutor", "Executor", "ProcessBuilder (disabled by default)")
    Component(db_exec, "DatabaseJobExecutor", "Executor", "JdbcTemplate (read-only, row cap, timeout)")
    Component(lease_renewer, "LeaseRenewer", "Service", "Extends lease_expires_at while running")
    Component(outbound_policy, "OutboundHttpPolicy", "Security", "Resolution-based egress, metadata blocks, allowlist")

    Component(job_repo, "JobRepository", "JPA", "Read job definition")
    Component(attempt_repo, "JobAttemptRepository", "JPA", "Write attempt row")
    Component(run_repo, "JobRunRepository", "JPA", "Read run for lease validation")

    Rel(worker_exec_ctrl, worker_exec_svc, "Delegates")
    Rel(worker_exec_svc, exec_factory, "Gets executor")
    Rel(exec_factory, api_exec, "If API")
    Rel(exec_factory, script_exec, "If SCRIPT")
    Rel(exec_factory, db_exec, "If DATABASE")
    Rel(api_exec, outbound_policy, "Validates every request")
    Rel(worker_exec_svc, lease_renewer, "Renews lease during execution")
    Rel(worker_exec_svc, attempt_repo, "Writes CLAIMEDâ†’RUNNINGâ†’SUCCEEDED/FAILED/TIMED_OUT")
    Rel(worker_exec_svc, run_repo, "Validates lease token + fencing")
    Rel(worker_exec_svc, job_repo, "Reads job payload + config")
```

---

## 6. Entity Relationship Diagram

```mermaid
erDiagram
    JOBS ||--o{ JOB_RUN : "1:N"
    JOB_RUN ||--o{ JOB_ATTEMPT : "1:N"
    WORKERS ||--o{ JOB_RUN : "owner_worker_id (N:1)"
    WORKERS ||--o{ JOB_ATTEMPT : "worker_id (N:1)"
    APP_USERS ||--o{ AUTH_TOKENS : "1:N"

    JOBS {
        bigint id PK
        varchar name
        varchar description
        varchar type "API|SCRIPT|DATABASE"
        varchar schedule_type "CRON|INTERVAL|ONCE"
        varchar schedule_expression "NULL for INTERVAL/ONCE"
        int interval_value "INTERVAL only (V14)"
        varchar interval_unit "SECONDS|MINUTES|HOURS|DAYS (V14)"
        timestamp run_at "ONCE only"
        varchar status "ACTIVE|PAUSED|COMPLETED|FAILED"
        int max_retries
        int retry_delay_seconds
        text payload
        int payload_version
        boolean allow_overlap
        int timeout_seconds
        int priority
        bigint version "optimistic lock"
        timestamp created_at
        timestamp updated_at
        timestamp last_executed_at
        timestamp last_slot_at
        timestamp next_run_at
        bigint schedule_generation
        varchar timezone
    }

    JOB_RUN {
        bigint id PK
        bigint job_id FK
        varchar occurrence_key "cron:<zone>:<wall>, interval:<zone>:<utc>, once, manual:uuid"
        varchar status "QUEUED|RUNNING|SUCCEEDED|FAILED|EXHAUSTED|CANCELLED"
        int attempt_count
        int max_attempts
        timestamp next_attempt_at
        bigint owner_worker_id FK
        uuid lease_token
        bigint fencing
        timestamp lease_expires_at
        varchar idempotency_key
        boolean cancel_requested
        text run_payload
        timestamp created_at
        timestamp updated_at
        timestamp exhausted_at
    }

    JOB_ATTEMPT {
        bigint id PK
        bigint run_id FK
        int attempt_number
        bigint worker_id FK
        uuid lease_token
        varchar status "CLAIMED|RUNNING|SUCCEEDED|FAILED|TIMED_OUT"
        text output "truncated 64KB"
        text error
        timestamp started_at
        timestamp ended_at
    }

    WORKERS {
        bigint id PK
        varchar worker_name UK
        varchar host
        int port
        varchar status "derived: ACTIVE|INACTIVE|DRAINING|OFFLINE"
        boolean enabled "admin intent (V15)"
        boolean draining "acceptance intent (V15)"
        varchar liveness "ONLINE|STALE|OFFLINE|UNKNOWN (V15)"
        timestamp last_heartbeat
        varchar capabilities "CSV: API,SCRIPT,DATABASE"
        varchar software_version
        int max_concurrency
        timestamp created_at
        timestamp updated_at
    }

    APP_USERS {
        bigint id PK
        varchar username UK "lower-case unique"
        varchar password_hash "BCrypt"
        varchar role "ADMIN|OPERATOR"
        boolean enabled
        timestamp created_at
        timestamp updated_at
        timestamp last_login_at
    }

    AUTH_TOKENS {
        bigint id PK
        bigint user_id FK
        varchar token_hash "SHA-256"
        timestamp expires_at
        timestamp created_at
    }

    AUDIT_EVENTS {
        bigint id PK
        timestamp created_at
        varchar actor
        varchar action
        varchar resource_type "job|run|worker|user"
        varchar resource_id
        varchar detail "redacted+truncated"
        varchar request_id
    }

    SHEDLOCK {
        varchar name PK
        varchar lock_until
        varchar locked_at
        varchar locked_by
    }
```

---

## 7. Sequence: Scheduled Run Flow (Durable Mode)

```mermaid
sequenceDiagram
    autonumber
    actor S as Scheduler (JobScheduler)
    participant DB as PostgreSQL
    participant DP as DueRunDispatcher
    participant W as Worker

    Note over S,DB: Every 15s (ShedLock: jobPoll)
    S->>DB: SELECT * FROM jobs WHERE status='ACTIVE' ORDER BY id LIMIT 200 (page 0..4)
    loop For each ACTIVE job
        S->>DB: SELECT FOR UPDATE job row (lock)
        S->>S: Compute next cron slot in job.timezone (DST-aware)
        S->>S: Collapse missed slots â†’ latest only (misfire policy)
        S->>S: If allow_overlap=false, check for RUNNING sibling
        S->>DB: INSERT INTO job_run (job_id, occurrence_key, ...) ON CONFLICT DO NOTHING
        alt INSERT succeeded
            S-->>DB: New JobRun created (QUEUED, next_attempt_at=now)
        else INSERT conflict (duplicate occurrence_key)
            S->>DB: SELECT existing JobRun
        end
    end

    Note over DP,DB: Every 15s (ShedLock: retryPoll) â€” SOLE DISPATCHER
    DP->>DB: SELECT * FROM job_run WHERE status='QUEUED' AND next_attempt_at <= now ORDER BY next_attempt_at, job.priority DESC, id LIMIT 50
    loop For each due run
        DP->>DB: SELECT FOR UPDATE job row (lock)
        DP->>DB: SELECT FOR UPDATE run row (lock)
        DP->>DP: Re-check job.status=ACTIVE, allow_overlap (no RUNNING sibling)
        DP->>DB: UPDATE job_run SET status='RUNNING', owner_worker_id=?, lease_token=uuid(), fencing=fencing+1, attempt_count=attempt_count+1, lease_expires_at=now()+60s
        DP->>W: POST /worker/executions {runId, attempt, leaseToken, fencing, payloadVersion, runPayload, idempotencyKey, traceId}
        alt Connection refused / DNS / No route (PROVABLY UNSENT)
            DP->>DB: UPDATE job_run SET status='QUEUED', attempt_count=attempt_count-1, lease_token=NULL, owner_worker_id=NULL, next_attempt_at=now()
        else Timeout / 5xx / Empty response (AMBIGUOUS)
            DP-->>DB: Leave RUNNING (reconciler will handle)
        else Success response
            DP->>DB: INSERT INTO job_attempt (run_id, attempt_number, worker_id, lease_token, status='SUCCEEDED', output, error, ended_at)
            DP->>DB: UPDATE job_run SET status='SUCCEEDED', next_attempt_at=NULL, lease_token=NULL, owner_worker_id=NULL
        else Failure response
            DP->>DB: INSERT INTO job_attempt (..., status='FAILED', error, ended_at)
            DP->>DP: If attempt_count >= max_attempts â†’ FAILED, else QUEUED + next_attempt_at = full_jitter_backoff(attempt_count)
    end
```

---

## 8. Sequence: Lease Claim & Fencing

```mermaid
sequenceDiagram
    autonumber
    participant S1 as Scheduler 1
    participant S2 as Scheduler 2
    participant DB as PostgreSQL
    participant W as Worker

    Note over S1,S2: Two schedulers race for same run
    par Scheduler 1 claims
        S1->>DB: BEGIN TX
        S1->>DB: SELECT * FROM jobs WHERE id=? FOR UPDATE
        S1->>DB: SELECT * FROM job_run WHERE id=? FOR UPDATE
        S1->>DB: UPDATE job_run SET status='RUNNING', lease_token='t1', fencing=1, attempt_count=1, lease_expires_at=now()+60s
        S1->>DB: COMMIT
    and Scheduler 2 claims (concurrent)
        S2->>DB: BEGIN TX (waits for S1's job row lock)
        S2->>DB: SELECT * FROM jobs WHERE id=? FOR UPDATE (blocked)
        S2->>DB: SELECT * FROM job_run WHERE id=? FOR UPDATE (sees status='RUNNING')
        S2->>DB: ROLLBACK (returns empty Optional)
    end

    S1->>W: POST /worker/executions {leaseToken='t1', fencing=1, ...}
    W->>DB: BEGIN TX
    W->>DB: SELECT * FROM job_run WHERE id=? FOR UPDATE
    W->>DB: Verify lease_token='t1' AND fencing=1 AND status='RUNNING'
    W->>DB: INSERT job_attempt (status='CLAIMED')
    W->>DB: COMMIT
    W-->>S1: {success: true, ...}

    Note over W: Later, slow worker tries to ack with stale token
    W->>DB: BEGIN TX
    W->>DB: SELECT * FROM job_run WHERE id=? FOR UPDATE
    W->>DB: Verify lease_token='t1' AND fencing=1 â€” FAILS (reconciler incremented fencing to 2)
    W->>DB: ROLLBACK
    W-->>S1: {success: false, message: "Stale lease"} â€” rejected, nothing recorded
```

---

## 9. Sequence: Worker Crash Recovery (Lease Reconciler)

```mermaid
sequenceDiagram
    autonumber
    participant R as LeaseReconciler
    participant DB as PostgreSQL
    participant W2 as Worker 2 (healthy)

    Note over R,DB: Every 30s (ShedLock: leaseReconciler)
    R->>DB: SELECT id FROM job_run WHERE status='RUNNING' AND lease_expires_at < now() ORDER BY lease_expires_at LIMIT 50
    loop For each expired run (per-run REQUIRES_NEW TX)
        R->>DB: BEGIN TX
        R->>DB: SELECT * FROM job_run WHERE id=? FOR UPDATE
        alt Run no longer RUNNING or lease extended
            R->>DB: ROLLBACK (skip)
        else Cancel requested
            R->>DB: UPDATE job_run SET status='CANCELLED', next_attempt_at=NULL, lease_token=NULL, owner_worker_id=NULL
            R->>DB: COMMIT
        else Attempts remain (attempt_count < max_attempts)
            R->>DB: INSERT job_attempt (attempt_number=reserved, status='TIMED_OUT', error='Lease expired...', ended_at=now())
            R->>DB: UPDATE job_run SET status='QUEUED', next_attempt_at=full_jitter(attempt_count), lease_token=NULL, owner_worker_id=NULL
            R->>DB: COMMIT
            Note over R: Next retryPoll will dispatch to Worker 2
        else Budget exhausted (attempt_count >= max_attempts)
            R->>DB: UPDATE job_run SET status='EXHAUSTED', next_attempt_at=NULL, exhausted_at=now(), lease_token=NULL, owner_worker_id=NULL
            R->>DB: COMMIT
            Note over R: FAILED runs NEVER revived automatically
        end
    end
```

---

## 10. Sequence: Manual Trigger with Idempotency

```mermaid
sequenceDiagram
    autonumber
    actor Client
    participant API as Scheduler API
    participant DB as PostgreSQL

    Client->>API: POST /runs/jobs/42/execute {Idempotency-Key: "abc-123"}
    API->>DB: BEGIN TX
    API->>DB: SELECT * FROM job_run WHERE idempotency_key='abc-123'
    alt Found existing run
        API->>DB: COMMIT
        API-->>Client: 200 OK {run: existing_run, created: false}
    else Not found
        API->>DB: INSERT job_run (job_id=42, occurrence_key='manual:uuid', idempotency_key='abc-123', status='QUEUED', next_attempt_at=now())
        API->>DB: INSERT audit_events (actor='client', action='run.trigger', resource_type='run', resource_id=new_id, ...)
        API->>DB: COMMIT
        API-->>Client: 201 Created {run: new_run, created: true}
    end
```

---

## 11. Sequence: Cooperative Cancellation

```mermaid
sequenceDiagram
    autonumber
    actor Operator
    participant API as Scheduler API
    participant DB as PostgreSQL
    participant R as LeaseReconciler
    participant W as Worker

    Operator->>API: POST /runs/123/cancel
    API->>DB: BEGIN TX
    API->>DB: SELECT * FROM job_run WHERE id=123 FOR UPDATE
    alt Status = QUEUED
        API->>DB: UPDATE job_run SET status='CANCELLED', next_attempt_at=NULL
        API->>DB: COMMIT
        API-->>Operator: 200 {run: CANCELLED, sideEffectMayContinue: false}
    else Status = RUNNING
        API->>DB: UPDATE job_run SET cancel_requested=true
        API->>DB: COMMIT
        API-->>Operator: 200 {run: RUNNING, cancelRequested: true, sideEffectMayContinue: true}
    else Terminal
        API->>DB: ROLLBACK
        API-->>Operator: 409 Conflict
    end

    Note over W: Worker checks cancel_requested before/after each step
    W->>DB: SELECT * FROM job_run WHERE id=123 FOR UPDATE
    W->>W: See cancel_requested=true
    W->>DB: INSERT job_attempt (status='FAILED', error='Cancelled by operator')
    W->>DB: COMMIT

    Note over R: Reconciler also converges
    R->>DB: SELECT expired runs...
    R->>DB: See cancel_requested=true on RUNNING run
    R->>DB: UPDATE job_run SET status='CANCELLED' (if not already terminal)
    R->>DB: COMMIT
```

---

## 12. Deployment Diagram (Three Tiers)

```mermaid
C4Deployment
    title Deployment Tiers

    Deployment_Node(dev, "Tier 1: Local Development", "Docker Compose") {
        Container(dev_pg, "PostgreSQL 16", "postgres:16", "Volume: pgdata")
        Container(dev_sched, "Scheduler", "Same JAR, profile=scheduler", ":8080")
        Container(dev_w1, "Worker 1", "Same JAR, profile=worker", ":8081")
        Container(dev_w2, "Worker 2", "Same JAR, profile=worker", ":8082")
        Container(dev_fe, "Frontend", "nginx + static bundle", ":3000")
    }

    Deployment_Node(prod1, "Tier 2: Production Single-Env", "VM / Container Host") {
        Container(prod_pg, "PostgreSQL 16", "Managed / Self-hosted HA", "Backups, PITR, encrypted storage")
        Container(prod_sched, "Scheduler (Ã—1+)", "Same JAR, profile=scheduler", "Rolling deploy, health checks")
        Container(prod_w, "Workers (Ã—N)", "Same JAR, profile=worker", "Independent scaling")
        Container(prod_fe, "Frontend", "nginx + static bundle", "Same-origin /api proxy")
    }

    Deployment_Node(prod3, "Tier 3: HA Distributed", "Kubernetes / Multi-AZ") {
        Container(ha_pg, "PostgreSQL HA", "Patroni / Cloud SQL / RDS Multi-AZ", "Auto-failover, synchronous replication")
        Container(ha_sched, "Scheduler (Ã—3+)", "Deployment + PodDisruptionBudget", "Leader election via ShedLock or lease")
        Container(ha_w, "Workers (Ã—N per AZ)", "Deployment + HPA", "AZ-aware scheduling")
        Container(ha_lb, "Load Balancer", "L7 (Ingress/ALB)", "TLS termination, health checks")
        Container(ha_obs, "Observability Stack", "Prometheus + Grafana + Loki + Tempo", "Centralized logs/metrics/traces")
    }
```

---

## 13. Key Design Decisions (Architecture Decision Records)

| ADR | Decision | Rationale |
|---|---|---|
| ADR-001 | PostgreSQL as coordination backbone | No external queue/lock service; ACID + row locks + UNIQUE constraints provide sufficient correctness for claimed throughput |
| ADR-002 | ShedLock for efficiency only | Correctness never depends on ShedLock; DB constraints are the authority |
| ADR-003 | Durable run/attempt model (job_run + job_attempt) | Separates logical occurrence from physical tries; enables fencing, audit, replay |
| ADR-004 | Fencing token (monotonic long) per claim | Detects stale owners across crashes/restarts without clock sync |
| ADR-005 | Full-jitter exponential backoff persisted in next_attempt_at | Survives restarts, prevents thundering herd, bounded by 1h cap |
| ADR-006 | At-least-once external effects | Exactly-once impossible for arbitrary HTTP/SQL/scripts; downstream idempotency required |
| ADR-007 | Opaque Bearer tokens (SHA-256 at rest) | No JWT dependency; revocable, TTL, audit-correlatable |
| ADR-008 | Worker token rotation via comma list | Zero-downtime rotation without secret manager |
| ADR-009 | Script executor disabled by default | Not a sandbox; real isolation requires containers |
| ADR-010 | Single-tenant, ADMIN/OPERATOR roles | Multi-tenancy adds complexity without current requirement |
| ADR-011 | Persisted enums + a `StatusMapper` public layer | Internal states stay precise (`QUEUED` vs `RETRYING`, `FAILED` vs `EXHAUSTED`) while clients see one stable vocabulary |
| ADR-012 | `ONCE` scheduled as one durable run in the job transaction | Delayed work survives restarts without in-memory timers; reuses claim/lease/retry machinery unchanged |
| ADR-013 | `/api` alias via a pre-security path filter | One handler, two spellings; authz cannot drift between prefixed and unprefixed routes |
| ADR-014 | Fixed-rate `INTERVAL` schedules anchored on the scheduled cursor (UTC elapsed duration) | Predictable cadence independent of run duration; `ONCE` stays a single durable run; due-candidate query + age-bounded misfire handling prevent backlog floods |

---

## 14. Failure Modes & Mitigations

| Failure | Detection | Mitigation | Residual Risk |
|---|---|---|---|
| Scheduler crash mid-claim | Lease expires (60s) | Reconciler requeues with backoff | At-least-once duplicate possible |
| Worker crash mid-execution | Lease expires + no ack | Reconciler writes TIMED_OUT, requeues | Side effects may have completed |
| Network partition (schedulerâ†”worker) | Dispatch timeout â†’ AMBIGUOUS | Leave RUNNING, reconciler handles | Duplicate execution if worker actually succeeded |
| Two schedulers claim same run | DB row lock serialization | Loser sees RUNNING, defers | None (correctness via DB) |
| Duplicate schedule occurrence | UNIQUE(job_id, occurrence_key) | Loser reads winner's row | None |
| Stale worker ack after lease expiry | Fencing mismatch | Reject ack, no attempt recorded | None |
| Non-retryable job failure | Classifier category not in `retry.retryable-categories` | Attempt recorded `NO_RETRY`; run becomes terminal `FAILED` dead letter | Operator must fix input/config and explicitly retry/rerun |
| Retry storm (failing job) | Metrics spike + queue growth | Pause job â†’ investigate â†’ retry individually | Requires operator action |
| Database outage | Health check fails | Liveness/readiness separate; scheduler pauses | No scheduling during outage |
| Clock skew | Lease expiry anomalies | NTP required; lease 60s > typical skew | Documented assumption |

---

## 15. Scaling Limits (Current Design)

| Dimension | Limit | Constraint | Scale Strategy |
|---|---|---|---|
| Jobs | 100k | Poll scans ACTIVE jobs (5Ã—200/tick) | Partition by tenant/queue (future) |
| Runs/sec | ~50 | RetryPoller batch = 50, 15s interval | Increase batch, decrease interval, shard |
| Concurrent executions | Workers Ã— max_concurrency | Worker selection round-robin | Capacity-aware selection (W5) |
| History retention | Configurable | Manual cleanup / partition | Archival job + partition by date |
| Scheduler instances | 3â€“5 | ShedLock contention on single DB | Shard by job_id modulo (future) |

---

## 16. Retry, Failure & Recovery Management (Feature 6)

Feature 6 extends the existing durable run/attempt/claim/lease model; it does
not add a second retry scheduler, queue, registry or recovery engine.

- **Classifier:** `FailureClassifier` maps failed ack errors/exceptions to a
  bounded `FailureCategory` and decides retryability from
  `retry.retryable-categories`. It also sanitizes/truncates errors and reasons.
- **Backoff:** `RetryPolicy` computes `min(maxDelay, base * multiplier^n)` with
  configurable jitter fraction (`delay = bound*(1-j) + U(0, bound*j)`; 100% full
  jitter, 0% deterministic), a single consistent `(delay, nextAttemptAt)` schedule
  and saturated arithmetic.
- **Persistence (V16 additive):** attempts store category/decision/delay/next
  retry/lease-expired/error-code diagnostics; terminal `FAILED`/`EXHAUSTED` runs
  store dead-letter category/timestamp/reason. Legacy terminal failures are
  backfilled as dead letters without status rewrites.
- **Ack path (`JobRunService`):** non-retryable failures become terminal
  `FAILED` dead letters (`NO_RETRY`); retryable failures with budget requeue
  with persisted backoff (`RETRY`); budget exhaustion becomes `EXHAUSTED` dead
  letter; cancel-requested failures converge `CANCELLED`. Fencing/duplicate/
  cancel semantics are unchanged.
- **Reconciler (`LeaseReconciler`):** records `TIMED_OUT` attempts with
  `LEASE_EXPIRED` diagnostics, dead-letters on exhaustion, requeues with the
  same persisted policy, and contains per-run failures.
- **Manual controls:** `POST /runs/{id}/retry` continues the same run; retrying
  an exhausted budget requires ADMIN plus `overrideExhausted=true`, extends
  `maxAttempts` by one without reusing attempts, and audits a sanitized optional
  reason. Rerun is terminal-only and creates a new manual run.
- **Visibility:** run filters (`failureCategory`, `deadLettered`, `search`,
  allow-listed `sort`/`direction`), `/runs/dead-letters`,
  `/runs/failures/summary`, enriched run/attempt DTOs, bounded Prometheus
  metrics/gauges, and a Failures overview page plus RunDetail diagnostics/admin
  override UI.

Operational details and formulas: `documentation/retries-and-recovery.md`; contracts:
`documentation/api.md`; guarantees: `documentation/invariants.md`.

---

*Updated 2026-12-20 (Feature 6). Diagrams render in GitHub Markdown, VS Code
(Mermaid Preview), Notion, Obsidian.*
