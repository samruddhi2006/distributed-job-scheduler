# References and Technical Resources

## Research Papers and Articles

1. ** "Distributed Job Scheduler That Won't Melt Down at 3 AM: A Deep Dive from Bad to Production-Ready" â€” Patrick Koss â€” Medium**
   - Practical lessons building production-grade distributed schedulers
   - Covers leader election, fault tolerance, exactly-once semantics
   - Recommended for understanding production requirements

2. ** "Building a Distributed Job Scheduler That Won't Melt Down at 3 AM" â€” Dilip Kumar â€” Medium**
   - Architecture diagrams and component breakdown
   - System context and deployment diagrams
   - Recommended for visual reference

3. ** "Task Scheduling in Distributed Systems" â€” Various**
   - Census of scheduling algorithms (CRRON, interval, ONCE)
   - Misfire policy semantics (SKIP, LATEST_ONLY, CATCH_UP, RUN_ONCE)
   - Due-candidate query patterns

## Open-Source Projects and Libraries

1. **Spring Boot** â€” Core application framework, Auto-configuration, Scheduling
2. **Spring Data JPA** â€” Repository pattern, Queries, JPQL
3. **Flyway** â€” Database migration management
4. **Testcontainers** â€” Docker-backed Java test containers
5. **Micrometer** â€” Application metrics abstraction
6. **Prometheus Client (Micrometer)** â€” Export to Prometheus
7. **OxcLint** â€” Fast Java linter (used in frontend CI)
8. **Vite** â€” Next-generation frontend build tool
9. **React 19** â€” UI library
10. **TypeScript** â€” Type-safe JavaScript

## API and Contract Resources

1. **`documentation/api.md (current contract source; no OpenAPI artifact)`** â€” Machine-readable API contract (OpenAPI 3.0.3)
2. **`documentation/api.md`** â€” Human-readable API documentation with all endpoints, parameters, schemas
3. **Controller contract tests** â€” Validate API responses against expected DTOs

## Database and Schema Resources

1. **`docs/database-and-data-model.md`** â€” Complete ER schema with all tables, columns, constraints, indexes
2. **`src/main/resources/db/migration/`** â€” SQL migration scripts V1-V16 (additive only)
3. **`src/main/resources/application.yaml`** â€” Configuration with all environment variables

## Infrastructure and Deployment Resources

1. **`docker-compose.yml`** â€” Orchestrates postgres:16 + scheduler + 2 workers + frontend
2. **`Dockerfile`** (root) â€” Multi-stage build: `mvn clean package` â†’ JAR â†’ runtime image
3. **`frontend/Dockerfile`** â€” Build React with Vite, serve with nginx:alpine
4. **`execute.md`** â€” Ordered runbook for everything (setup â†’ run â†’ verify)

## Security Resources

1. **`documentation/security.md`** â€” Security baseline, threat model, findings
2. **`documentation/invariants.md`** â€” Guarantees and failure modes (if exists)
3. **Auth flow**: `/auth/signup`, `/auth/login`, `/auth/me`, `/auth/change-password`, `/auth/logout`
4. **Constant-time token comparison**: `WorkerTokenFilter` prevents timing attacks
5. **SSRF protection**: `OutboundHttpPolicy` resolution-based egress, metadata blocks, allowlist

## Learning Resources

1. **Spring Boot Scheduling** â€” `@Scheduled`, `ShedLock`, cron expressions
2. **PostgreSQL Row Locks** â€” `SELECT FOR UPDATE`, transaction isolation levels
3. **Distributed Fencing** â€” Monotonic tokens, lease expiry, reconciler pattern
4. **Exactly-Once Semantics** â€” Why it's impossible for external effects; idempotency patterns
5. **Retry Backoff Strategies** â€” Exponential backoff with jitter, full-jitter vs deterministic
6. **C4 Model** â€” Context, Container, Component, Deployment diagrams used in this project

## Related Documentation Within This Project

- `docs/00-project-overview.md` â€” Project summary, objectives, scope, features
- `docs/01-requirements.md` â€” Functional and non-functional requirements
- `docs/02-system-architecture.md` â€” Overall architecture, nodes, scheduler, workers
- `docs/03-component-design.md` â€” Responsibilities of every component
- `docs/04-job-lifecycle-and-workflow.md` â€” Job states and execution flow
- `docs/05-scheduling-algorithm.md` â€” Scheduling policy, priority, FIFO, misfire policies
- `docs/06-worker-management.md` â€” Worker registration, health checks, availability
- `docs/07-distributed-coordination.md` â€” Coordination between scheduler nodes
- `docs/08-fault-tolerance-and-recovery.md` â€” Node crashes, network partitions, retries
- `docs/09-database-and-data-model.md` â€” Job, worker, scheduler and execution entities
- `docs/10-api-and-communication.md` â€” REST APIs, endpoints, request/response formats
- `docs/11-deployment-and-configuration.md` â€” Installation, startup and deployment
- `docs/12-testing-and-performance.md` â€” Unit, integration and distributed failure testing
- `docs/13-limitations-and-future-work.md` â€” Current limitations and known issues
- `docs/15-references.md` â€” This file: research papers, books and technical resources

## Acknowledgments

- Patrick Koss for the production-ready distributed scheduler deep dive
- Dilip Kumar for the Meta hyperscale architecture analysis
- Spring Community for battle-tested frameworks and patterns
- All contributors to this distributed job scheduler project
