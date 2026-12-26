# Project Overview

The Distributed Job Scheduler is a backend system for scheduling, executing, monitoring, and retrying jobs across distributed worker nodes. The project is built using Java + Spring Boot + Spring Data JPA + REST APIs and follows a scheduler-worker architecture.

## Core Concepts

- **Scheduler**: Determines when jobs should execute and selects a worker. Responsible for job management, scheduling, worker management, and execution tracking.
- **Worker**: A machine/process capable of executing jobs. Registers with the scheduler, sends heartbeats, and receives execution requests via HTTP.
- **Job Executor**: Abstraction for executing different job types (API calls, scripts, database queries).

## High-Level Architecture

```mermaid
C4Context
    title System Context â€” Distributed Job Scheduler + FlowOps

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

## Technology Stack

### Backend
- Java 17, Spring Boot 4
- Spring MVC, Spring Data JPA, Hibernate
- Maven, REST APIs

### Database
- PostgreSQL 16 managed via Flyway migrations

### Frontend
- React 19 + TypeScript + Vite
- axios for API calls, playwright for E2E testing

### Infrastructure
- Docker Compose (postgres:16 + scheduler + 2 workers + frontend nginx)
- Health checks, Prometheus metrics, structured logging

## Job Types

| Type | Description |
|---|---|
| API | HTTP call to external endpoint |
| SCRIPT | Script execution (disabled by default) |
| DATABASE | SQL query execution (read-only, 1000-row cap) |

## Scheduling Types

| Schedule Type | Description |
|---|---|
| CRON | 6-field cron expression (e.g., `0 */5 * * * *`) |
| INTERVAL | Fixed-rate: `intervalValue` + `intervalUnit` (SECONDS/MINUTES/HOURS/DAYS) |
| ONCE | One-time: `runAt` (ISO-8601 UTC) or `delay` (seconds) |

## Worker Status Vocabulary

| Status | Meaning |
|---|---|
| ACTIVE | Enabled, online, receiving leases |
| INACTIVE | Disabled, no fresh heartbeat |
| DRAINING | Accepting in-flight only, no new leases |
| OFFLINE | Sticky disabled, heartbeats never revive |

## Public Status (API-mapped)

| Internal Status | Public Mapped |
|---|---|
| QUEUED with 0 attempts | PENDING |
| QUEUED with >0 attempts | RETRYING |
| RUNNING | RUNNING |
| SUCCEEDED | COMPLETED |
| FAILED/EXHAUSTED | FAILED |
| CANCELLED | CANCELLED |

## Key Design Decisions

- **PostgreSQL as coordination backbone**: ACID + row locks + UNIQUE constraints provide sufficient correctness without external queue/lock service.
- **ShedLock for efficiency only**: Correctness never depends on ShedLock; DB constraints are the authority.
- **Durable run/attempt model**: Separates logical occurrence from physical tries; enables fencing, audit, replay.
- **Fencing token (monotonic long) per claim**: Detects stale owners across crashes/restarts without clock sync.
- **Full-jitter exponential backoff persisted in next_attempt_at**: Survives restarts, prevents thundering herd, bounded by 1h cap.
- **At-least-once external effects**: Exactly-once impossible for arbitrary HTTP/SQL/scripts; downstream idempotency required.
- **Opaque Bearer tokens (SHA-256 at rest)**: No JWT dependency; revocable, TTL, audit-correlatable.
- **Script executor disabled by default**: Not a sandbox; real isolation requires containers/gVisor.
- **Single-tenant, ADMIN/OPERATOR roles**: Multi-tenancy adds complexity without current requirement.
- **`ONCE` scheduled as one durable run in the job transaction**: Delayed work survives restarts without in-memory timers.

## Verification Status (Current Environment)

- Backend: Full default suite reports 397 tests with 19 Docker-gated skipped and 4 pre-existing unrelated failures
- Frontend: `npm test -- --run` passes 16 files / 71 tests, `npm run build` passes, `npm run lint` reports 0 errors
- Targeted Feature 6 suites pass (81 tests)
- Docker/Testcontainers and Playwright unavailable in this environment, so V16 runtime Flyway/PostgreSQL migration, *IT concurrency/recovery tests and browser E2E remain UNVERIFIED
- Evidence and audit details live in `documentation/retries-and-recovery.md`, `documentation/api.md`, `documentation/api.md (current contract source; no OpenAPI artifact)`, `documentation/invariants.md`

## How to Run

1. `cp .env.example .env` (set real secrets)
2. `docker compose up --build`
3. Dashboard at http://localhost:3000, scheduler at http://localhost:8080
4. Local dev: `./mvnw test` (backend), `cd frontend && npm install && npm run dev` (UI at :5173, proxied to :8080)

## Getting Started

- `documentation/api.md` â€” REST API contracts
- `documentation/api.md (current contract source; no OpenAPI artifact)` â€” Machine-readable API contract
- `documentation/operations/operations-runbook.md` â€” Operations runbook
- `documentation/security.md` â€” Security baseline
- `documentation/invariants.md` â€” Guarantees and failure modes
- `documentation/architecture.md` â€” System design in plain words
