# System Architecture

## Overview

The Distributed Job Scheduler implements a durable run/attempt model with PostgreSQL as the coordination backbone. The system avoids external queue infrastructure, using ACID transactions, row locks, and UNIQUE constraints for correct distributed execution semantics.

## C4 Context Diagram

```mermaid
C4Context
    title System Context — Distributed Job Scheduler + FlowOps

    Person(operator, "Operator", "Uses FlowOps dashboard to manage jobs, view runs, monitor workers")
    Person(dev, "Developer", "Integrates via REST API (scripts, CI/CD)")

    System_Boundary(c1, "Distributed Job Scheduler Platform") {
        System(frontend, "FlowOps Console", "React + TypeScript + Vite + nginx", "Operations UI at :3000")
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

## C4 Container Diagram

```mermaid
C4Container
    title Container Diagram — Deployment Units

    Container_Boundary(scheduler_b, "Scheduler Process") {
        Container(api, "REST API", "Spring MVC", "Controllers: /jobs, /runs, /workers, /auth, /audit, /monitoring")
        Container(sched_loop, "JobScheduler", "Spring @Scheduled + ShedLock", "Cron evaluation, run materialization (15s)")
        Container(retry_loop, "RetryPoller", "Spring @Scheduled + ShedLock", "Dispatch due retries (15s, sole dispatcher)")
        Container(reconciler, "LeaseReconciler", "Spring @Scheduled + ShedLock", "Recover expired leases (30s, per-run TX)")
        Container(health_mon, "WorkerHealthMonitor", "Spring @Scheduled + ShedLock", "Heartbeat ONLINE→STALE→OFFLINE (30s)")
    }

    Container_Boundary(worker_b, "Worker Process (×N)") {
        Container(worker_api, "Worker Ingress", "Spring MVC", "POST /worker/executions (X-Worker-Token)")
        Container(exec_svc, "WorkerExecutionService", "Spring Service", "Routes to executor, renews lease")
        Container(exec_factory, "JobExecutorFactory", "Strategy Pattern", "Selects API / SCRIPT / DATABASE executor")
        Container(api_exec, "ApiJobExecutor", "HttpClient + OutboundHttpPolicy", "SSRF-protected HTTP calls")
        Container(script_exec, "ScriptJobExecutor", "ProcessBuilder", "Disabled by default, cwd + timeout jail")
        Container(db_exec, "DatabaseJobExecutor", "JdbcTemplate", "Read-only, 1000-row cap, query timeout")
    }

    ContainerDb(db, "PostgreSQL 16", "Flyway V1-V16", "jobs, job_run, job_attempt, workers, app_users, auth_tokens, audit_events, shedlock")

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

## C4 Deployment Diagram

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
        Container(prod_sched, "Scheduler (×1+)", "Same JAR, profile=scheduler", "Rolling deploy, health checks")
        Container(prod_w, "Workers (×N)", "Same JAR, profile=worker", "Independent scaling")
        Container(prod_fe, "Frontend", "nginx + static bundle", "Same-origin /api proxy")
    }

    Deployment_Node(prod3, "Tier 3: HA Distributed", "Kubernetes / Multi-AZ") {
        Container(ha_pg, "PostgreSQL HA", "Patroni / Cloud SQL / RDS Multi-AZ", "Auto-failover, synchronous replication")
        Container(ha_sched, "Scheduler (×3+)", "Deployment + PodDisruptionBudget", "Leader election via ShedLock or lease")
        Container(ha_w, "Workers (×N per AZ)", "Deployment + HPA", "AZ-aware scheduling")
        Container(ha_lb, "Load Balancer", "L7 (Ingress/ALB)", "TLS termination, health checks")
        Container(ha_obs, "Observability Stack", "Prometheus + Grafana + Loki + Tempo", "Centralized logs/metrics/traces")
    }
```

## Key Design Decisions (ADRs)

| ADR | Decision | Rationale |
|---|---|---|
| ADR-001 | PostgreSQL as coordination backbone | No external queue/lock service; ACID + row locks + UNIQUE constraints provide sufficient correctness |
| ADR-002 | ShedLock for efficiency only | Correctness never depends on ShedLock; DB constraints are the authority |
| ADR-003 | Durable run/attempt model | Separates logical occurrence from physical tries; enables fencing, audit, replay |
| ADR-004 | Fencing token (monotonic long) | Detects stale owners across crashes/restarts without clock sync |
| ADR-005 | Full-jitter exponential backoff | Survives restarts, prevents thundering herd, bounded by 1h cap |
| ADR-006 | At-least-once external effects | Exactly-once impossible for arbitrary HTTP/SQL/scripts; downstream idempotency required |
| ADR-007 | Opaque Bearer tokens (SHA-256 at rest) | No JWT dependency; revocable, TTL, audit-correlatable |
| ADR-008 | Worker token rotation via comma list | Zero-downtime rotation without secret manager |
| ADR-009 | Script executor disabled by default | Not a sandbox; real isolation requires containers |
| ADR-010 | Single-tenant, ADMIN/OPERATOR roles | Multi-tenancy adds complexity without current requirement |
| ADR-011 | Persisted enums + StatusMapper public layer | Internal states stay precise while clients see one stable vocabulary |
| ADR-012 | ONCE scheduled as one durable run | Delayed work survives restarts without in-memory timers |
| ADR-013 | `/api` alias via pre-security path filter | One handler, two spellings; authz cannot drift between prefixed and unprefixed routes |
| ADR-014 | Fixed-rate INTERVAL schedules anchored on UTC cursor | Predictable cadence independent of run duration |

## Failure Modes & Mitigations

| Failure | Detection | Mitigation | Residual Risk |
|---|---|---|---|
| Scheduler crash mid-claim | Lease expires (60s) | Reconciler requeues with backoff | At-least-once duplicate possible |
| Worker crash mid-execution | Lease expires + no ack | Reconciler writes TIMED_OUT, requeues | Side effects may have completed |
| Network partition (scheduler↔worker) | Dispatch timeout → AMBIGUOUS | Leave RUNNING, reconciler handles | Duplicate execution if worker actually succeeded |
| Two schedulers claim same run | DB row lock serialization | Loser sees RUNNING, defers | None (correctness via DB) |
| Duplicate schedule occurrence | UNIQUE(job_id, occurrence_key) | Loser reads winner's row | None |
| Stale worker ack after lease expiry | Fencing mismatch | Reject ack, no attempt recorded | None |
| Non-retryable job failure | Category not in retryable-categories | Attempt recorded NO_RETRY; run becomes terminal FAILED | Operator must fix input/config |
| Database outage | Health check fails | Liveness/readiness separate; scheduler pauses | No scheduling during outage |
| Clock skew | Lease expiry anomalies | NTP required; lease 60s > typical skew | Documented assumption |