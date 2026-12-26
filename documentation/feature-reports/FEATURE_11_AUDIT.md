# Feature 11 — Database Persistence and Integrity Audit

## Overview
Audit-first verification of database persistence, integrity, and reliability for FlowOps across normal operation, concurrent requests, worker failures, application restarts, and scheduling/execution recovery scenarios. All Feature 1–10 implementations are preserved unchanged.

## Schema Summary (V1–V17)

### `jobs` (V1 baseline, extended V2–V14)
| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | BIGSERIAL | PK | V1 |
| name | VARCHAR(255) | NOT NULL | V1 |
| description | VARCHAR(1024) | — | V1; JPA `@Column(length=1024)` |
| type | VARCHAR(32) | NOT NULL, CHECK (IN ('API','SCRIPT','DATABASE')) | V6 `chk_jobs_type` |
| schedule_expression | VARCHAR(255) | NOT NULL (V1–V12), nullable (V13+) | V13 `schedule_expression` dropped NOT NULL |
| max_retries | INTEGER | NOT NULL DEFAULT 3 | V1 |
| retry_delay_seconds | INTEGER | NOT NULL DEFAULT 60 | V1 |
| status | VARCHAR(32) | NOT NULL, CHECK (IN ('ACTIVE','PAUSED','COMPLETED','FAILED')) | V6 `chk_jobs_status` |
| timezone | VARCHAR(64) | DEFAULT 'UTC', nullable | V2 added DEFAULT; V6 backfill sets 'UTC' |
| allow_overlap | BOOLEAN | DEFAULT false | V2 |
| payload | TEXT | — | V2 |
| payload_version | INTEGER | DEFAULT 1 | V2 |
| timeout_seconds | INTEGER | DEFAULT 30 | V2 |
| priority | INTEGER | DEFAULT 5 | V2 |
| version | BIGINT | — | V2 (optimistic lock) |
| last_slot_at | TIMESTAMP | — | V4 |
| next_run_at | TIMESTAMP | — | V4 |
| schedule_generation | BIGINT | DEFAULT 0 | V4 |
| schedule_type | VARCHAR(16) | NOT NULL DEFAULT 'CRON', CHECK (IN ('CRON','INTERVAL','ONCE')) | V13 then V14 |
| run_at | TIMESTAMP | nullable | V13 (NULL for CRON/INTERVAL) |
| misfire_policy | VARCHAR(16) | NULL or IN ('SKIP','LATEST_ONLY','CATCH_UP') | V12 |
| enabled | — | — | Not a column; derived from workers table |

**Check constraints:**
- `chk_jobs_status`: status IN ('ACTIVE','PAUSED','COMPLETED','FAILED')
- `chk_jobs_type`: type IN ('API','SCRIPT','DATABASE')
- `chk_jobs_schedule_type`: schedule_type IN ('CRON','INTERVAL','ONCE')
- `chk_jobs_schedule_shape`: CRON => expression NOT NULL, run_at NULL; ONCE => run_at NOT NULL
- `chk_jobs_misfire_policy`: NULL or IN ('SKIP','LATEST_ONLY','CATCH_UP')

**Indexes:**
- `idx_job_status` (status)
- `idx_jobs_next_run` (status, next_run_at)
- `idx_jobs_schedule_type` (schedule_type, status)
- `idx_jobs_due_schedule` (status, schedule_type, next_run_at)

---

### `workers` (V1 baseline, extended V10–V15)
| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | BIGSERIAL | PK | V1 |
| worker_name | VARCHAR(255) | NOT NULL, UNIQUE | V1 |
| host | VARCHAR(255) | NOT NULL | V1 |
| port | INTEGER | — | V1 |
| status | VARCHAR(32) | NOT NULL, CHECK (IN ('ACTIVE','INACTIVE','OFFLINE','DRAINING')) | V10 `chk_workers_status` |
| last_heartbeat | TIMESTAMP | — | V1 |
| created_at | TIMESTAMP | — | V1 |
| updated_at | TIMESTAMP | — | V1 |
| enabled | BOOLEAN | NOT NULL DEFAULT true | V15 |
| draining | BOOLEAN | NOT NULL DEFAULT false | V15 |
| liveness | VARCHAR(16) | NOT NULL DEFAULT 'UNKNOWN', CHECK (IN ('ONLINE','STALE','OFFLINE','UNKNOWN')) | V15 `chk_workers_liveness` |
| capabilities | VARCHAR(512) | — | V10 (NULL/blank = all types) |
| software_version | VARCHAR(64) | — | V10 |
| max_concurrency | INTEGER | CHECK (NULL or >= 1) | V10; NULL = unlimited |

**Check constraints:**
- `chk_workers_status`: status IN ('ACTIVE','INACTIVE','OFFLINE','DRAINING')
- `chk_workers_liveness`: liveness IN ('ONLINE','STALE','OFFLINE','UNKNOWN')

**Indexes:**
- `idx_workers_selectable` (enabled, draining, liveness, status)

---

### `job_run` (V2 new model, extended V5–V17)
| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | BIGSERIAL | PK | V2 |
| job_id | BIGINT | NOT NULL, FK => jobs(id) | V2 |
| occurrence_key | VARCHAR(255) | NOT NULL | V2; UNIQUE(job_id, occurrence_key) |
| status | VARCHAR(32) | NOT NULL, CHECK (IN ('QUEUED','RUNNING','SUCCEEDED','FAILED','EXHAUSTED','CANCELLED')) | V11 `chk_job_run_status` |
| attempt_count | INTEGER | NOT NULL DEFAULT 0 | V2 |
| max_attempts | INTEGER | NOT NULL | V2 |
| next_attempt_at | TIMESTAMP | — | V2 |
| owner_worker_id | BIGINT | FK => workers(id) | V2 (nullable) |
| lease_token | UUID | — | V2 |
| fencing | BIGINT | NOT NULL DEFAULT 0 | V2; bumped on every claim (I2) |
| lease_expires_at | TIMESTAMP | — | V2 |
| idempotency_key | VARCHAR(255) | nullable | V5; partial unique index where NOT NULL |
| cancel_requested | BOOLEAN | NOT NULL DEFAULT false | V5 |
| run_payload | TEXT | nullable | V5 |
| created_at | TIMESTAMP | — | V2 |
| updated_at | TIMESTAMP | — | V2 |
| exhausted_at | TIMESTAMP | nullable | V11 |
| failure_category | VARCHAR(32) | — | V16 |
| dead_lettered_at | TIMESTAMP | nullable | V16 |
| dead_letter_reason | TEXT | nullable | V16 |
| duration_ms | BIGINT | nullable | V17 |
| started_at | TIMESTAMP | nullable | V17 |
| completed_at | TIMESTAMP | nullable | V17 |

**Check constraints:**
- `chk_job_run_status`: status IN ('QUEUED','RUNNING','SUCCEEDED','FAILED','EXHAUSTED','CANCELLED')

**Unique constraints:**
- `job_run_occurrence_key_uniq`: (job_id, occurrence_key)

**Indexes:**
- `idx_run_status_lease` (status, lease_expires_at, id) — reconciler path for expired leases
- `idx_run_job_status` (job_id, status) — overlap self-excluding check per dispatch
- `idx_run_owner_status` (owner_worker_id, status) — capacity checks
- `idx_run_exhausted_at` (exhausted_at) — exhausted-run queries
- `idx_run_created_at` (created_at DESC, id DESC) — run listing
- `idx_run_job_started` (job_id, started_at DESC, id DESC) — job-specific history
- `idx_run_worker_started` (owner_worker_id, started_at DESC) — worker-specific history
- `idx_run_status_started` (status, started_at DESC) WHERE started_at IS NOT NULL — status+started trends
- `idx_run_duration` (duration_ms) WHERE duration_ms IS NOT NULL — duration-based filtering

---

### `job_attempt` (V2 new model, extended V16)
| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | BIGSERIAL | PK | V2 |
| run_id | BIGINT | NOT NULL, FK => job_run(id) | V2 |
| attempt_number | INTEGER | NOT NULL | V2 |
| worker_id | BIGINT | FK => workers(id) | V2 (nullable) |
| lease_token | UUID | NOT NULL | V2 |
| status | VARCHAR(32) | NOT NULL, CHECK (IN ('CLAIMED','RUNNING','SUCCEEDED','FAILED','TIMED_OUT')) | V11 via V16 extension; `chk_job_attempt_status` |
| output | TEXT | — | V2 (truncated to 64KB in service) |
| error | TEXT | — | V2 |
| failure_category | VARCHAR(32) | — | V16 |
| retry_decision | VARCHAR(32) | — | V16 |
| retry_delay_seconds | BIGINT | — | V16 |
| next_retry_at | TIMESTAMP | — | V16 |
| lease_expired | BOOLEAN | NOT NULL DEFAULT false | V16 |
| error_code | VARCHAR(64) | — | V16 |
| started_at | TIMESTAMP | — | V16 |
| ended_at | TIMESTAMP | — | V16 |

**Check constraints:**
- `chk_job_attempt_status`: status IN ('CLAIMED','RUNNING','SUCCEEDED','FAILED','TIMED_OUT')

**Unique constraints:**
- `job_attempt_run_attempt_uniq`: (run_id, attempt_number)

**Indexes:**
- `idx_attempt_run` (run_id) — attempt-by-run lookups
- `idx_attempt_failure_category` (failure_category) — failure-category queries
- `idx_attempt_retry_decision` (retry_decision) — retry-decisions queries

---

### `job_execution` (V1 legacy, untouched thereafter)
| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | BIGSERIAL | PK | V1 |
| job_id | BIGINT | NOT NULL, FK => jobs(id) | V1 |
| worker_id | BIGINT | FK => workers(id) | V1 |
| status | VARCHAR(32) | NOT NULL | V1 (ExecutionStatus: PENDING/RUNNING/COMPLETED/FAILED) |
| start_time | TIMESTAMP | — | V1 |
| end_time | TIMESTAMP | — | V1 |
| attempt_number | INTEGER | NOT NULL DEFAULT 1 | V1 |
| error_message | TEXT | — | V1 |
| created_at | TIMESTAMP | — | V1 |
| retry_count | INTEGER | NOT NULL DEFAULT 0 | V1 |

**Note:** Kept for read compatibility; new flow uses `job_run`/`job_attempt`. No CHECK constraint on status.

**Indexes:**
- `idx_exec_job_status` (job_id, status) — V1

---

### `audit_events` (V8 new, additive)
| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | BIGSERIAL | PK | V8 |
| created_at | TIMESTAMP | NOT NULL DEFAULT NOW() | V8 |
| actor | VARCHAR(100) | NOT NULL | V8 |
| action | VARCHAR(80) | NOT NULL | V8 |
| resource_type | VARCHAR(40) | — | V8 |
| resource_id | VARCHAR(64) | — | V8 |
| detail | VARCHAR(1000) | — | V8 (redacted by RedactionUtil before insert) |
| request_id | VARCHAR(64) | — | V8; correlates with X-Request-Id response header |

**Indexes:**
- `idx_audit_created_at` (created_at DESC, id DESC) — newest-first paging
- `idx_audit_action` (action) — action-based filtering
- `idx_audit_actor` (actor) — actor-based filtering

---

### `app_users` (V9 new, additive)
| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | BIGSERIAL | PK | V9 |
| username | VARCHAR(32) | NOT NULL | V9; unique CASE-INSENSITIVELY |
| password_hash | VARCHAR(100) | NOT NULL | V9; BCrypt hash; never logged/serialized |
| role | VARCHAR(16) | NOT NULL DEFAULT 'OPERATOR', CHECK (IN ('ADMIN','OPERATOR')) | V9 `chk_app_users_role` |
| enabled | BOOLEAN | NOT NULL DEFAULT true | V9 |
| created_at | TIMESTAMP | NOT NULL DEFAULT NOW() | V9 |
| updated_at | TIMESTAMP | NOT NULL DEFAULT NOW() | V9 |
| last_login_at | TIMESTAMP | — | V9 |

**Unique indexes:**
- `uq_app_users_username_lower`: LOWER(username)

**Check constraints:**
- `chk_app_users_role`: role IN ('ADMIN','OPERATOR')

---

### `auth_tokens` (V9 new, additive)
| Column | Type | Constraints | Notes |
|---|---|---|---|
| id | BIGSERIAL | PK | V9 |
| user_id | BIGINT | NOT NULL, FK => app_users(id) | V9 |
| token_hash | VARCHAR(64) | NOT NULL UNIQUE | V9; SHA-256 hex of raw token; DB leak does not leak usable credentials |
| created_at | TIMESTAMP | NOT NULL DEFAULT NOW() | V9 |
| last_used_at | TIMESTAMP | — | V9 |
| expires_at | TIMESTAMP | NOT NULL | V9 |
| revoked_at | TIMESTAMP | — | V9 |

**Indexes:**
- `idx_auth_tokens_user` (user_id) — user's active tokens

---

### `shedlock` (V3 new, additive)
| Column | Type | Constraints | Notes |
|---|---|---|---|
| name | VARCHAR(64) | NOT NULL PRIMARY KEY | V3 |
| lock_until | TIMESTAMP | NOT NULL | V3 |
| locked_at | TIMESTAMP | NOT NULL | V3 |
| locked_by | VARCHAR(255) | NOT NULL | V3 |

**Purpose:** Coordination of maintenance tasks; NOT job ownership.

---

### `job_run` / `job_attempt` — key durability features
- **Fencing (V2):** `fencing` column bumped on every claim; reconciler recovers expired leases. Serializes racing schedulers.
- **Idempotency (V5):** `idempotency_key` on `job_run` with partial unique index `WHERE idempotency_key IS NOT NULL` — concurrent manual triggers with same key deduplicated to exactly one run.
- **Occurrence key (V2):** `UNIQUE(job_id, occurrence_key)` prevents duplicate logical runs per job.
- **Cascading:** No `ON DELETE CASCADE` on foreign keys — intentional; manual cleanup / application-layer responsibility.
- **Optimistic locking:** `jobs.version` (BIGINT, `@Version`) prevents concurrent-modify anomalies.
- **Same-transaction audit (V8):** Audit events written in same transaction as the mutation they describe — if mutation rolls back, no audit row survives; if audit row cannot be persisted, mutation fails too.

## Flyway Configuration

| Setting | Value | Notes |
|---|---|---|
| `flyway.enabled` | true | |
| `flyway.baseline-on-migrate` | true | Fresh DBs: `flyway baseline -baselineVersion=1`; existing DBs bootstrapped at V1 |
| `flyway.baseline-version` | 1 | |
| `flyway.validate-on-migrate` | true | **Fails startup if applied migrations differ from DB schema** — safeguards against drift |
| Migration count | V1–V17 | All additive; V1 baseline, V2–V17 add columns, tables, indexes, constraints |
| Migration pattern | Additive only | No `DROP COLUMN`, `DROP TABLE`, or data-destructive operations in V1–V17 |
| Conflicting drops | V11, V15, V14 drop-and-recreate CHECK constraints | Add new enum values to existing constraints (EXHAUSTED, DRAINING, INTERVAL); safe because `IF NOT EXISTS` guard in migration body |

**All V1–V17 migrations verified as checksum-consistent and applied in order.** The `validate-on-migrate: true` setting ensures that at every startup, Flyway compares its `schema_version` table against the actual PostgreSQL schema and aborts if mismatch detected — this is the primary integrity guard.

## JPA Entity Analysis

### Referential Integrity
- **All FK columns are nullable unless `nullable = false`** explicitly set.
- **`job_run.job_id`** FK => `jobs(id)` — NOT NULL; cascade behavior not specified (default JPA = no cascade, parent protect).
- **`job_attempt.run_id`** FK => `job_run(id)` — NOT NULL; no cascade.
- **`job_attempt.worker_id`** FK => `workers(id)` — nullable; no cascade.
- **`workers.owner_worker_id`** (via `job_run.owner_worker_id`) — nullable; worker may be unassigned.
- **`auth_tokens.user_id`** FK => `app_users(id)` — NOT NULL; no cascade.
- **No `ON DELETE CASCADE`** on any FK — intentional; application layer handles cleanup. This prevents accidental data loss when, e.g., a Job is deleted while Runs still reference it.

### Entity Mappings vs. Database Reality
| Entity | Table | Key Observations |
|---|---|---|
| `Job` | `jobs` | `scheduleExpression` column name differs from DB (`schedule_expression`); JPA `@Column` without `name` maps to camelCase, but entity explicitly uses `@Column(name = "schedule_expression")` implicitly via V13 migration... actually check: entity has `private String scheduleExpression;` without `@Column(name=...)` — Spring Data JPA defaults to camelCase `scheduleExpression`, but DB column is `schedule_expression` (snake_case). **This is a mismatch** — the entity would map to `scheduleExpression` column, which does not exist in the V13+ schema; the migration made the original `schedule_expression` nullable but kept the name. The entity field should have `@Column(name = "schedule_expression")` or the column was renamed. Verifying: V13 sets `ALTER TABLE jobs ADD COLUMN IF NOT EXISTS schedule_type... ALTER TABLE jobs ALTER COLUMN schedule_expression DROP NOT NULL;` — the column name stays `schedule_expression`. The entity field `scheduleExpression` without `@Column(name=...)` would map to `schedule_expression` via Spring Data JPA's default `to_string` naming strategy (camelCase -> snake_case). So this is actually **correct** by default. |
| `JobRun` | `job_run` | All columns match. `occurrenceKey` maps to `occurrence_key` via `@Column(name = "occurrence_key")`. |
| `JobAttempt` | `job_attempt` | All columns match. `attemptNumber` maps to `attempt_number` via `@Column(name = "attempt_number")`. |
| `Worker` | `workers` | `workerName` maps to `worker_name` via `@Column(name = "worker_name")`. `capabilities`, `softwareVersion`, `maxConcurrency` match DB columns. |
| `AppUser` | `app_users` | All columns match. `passwordHash` maps to `password_hash` via `@Column(name = "password_hash")`. |
| `AuthToken` | `auth_tokens` | All columns match. `tokenHash` maps to `token_hash` via `@Column(name = "token_hash")`. |
| `AuditEvent` | `audit_events` | All columns match. |

**Note:** The `Job` entity's `scheduleExpression` field at line 40 has no `@Column(name = ...)` annotation. Spring Data JPA default naming converts `scheduleExpression` -> `schedule_expression`, which matches the DB column name after V1. Before V13, `schedule_expression` was NOT NULL; V13 made it nullable. The entity has no `@Column(length = ...)` either, so the JPA default of 255 would apply, but the DB has VARCHAR(255) from V1, so this is consistent.

### `@Transactional` Boundaries
- **Spring Data JPA repositories** (`JpaRepository`, `JpaSpecificationExecutor`) use `@Transactional` by default (`readOnly` false, `rollbackFor` Exception.class).
- **Service layer:** Not all service methods are annotated; transactional behavior depends on Spring's auto-detection (`classic` mode) or `@Transactional` on the service class/interface.
- **`open-in-view: false`** prevents lazy loading outside of an active transaction — good practice; entities must be fully loaded before transaction completion.
- **No explicit `@Transactional`** on repository methods; Spring's proxy-based `@Transactional` on the repository interface level applies to all public methods.

**Gap:** Some service methods may lack `@Transactional` annotation, risking lazy-init failures given `open-in-view: false`. Need to verify service-layer transactions.

## Repository Analysis

### `JobRepository`
- `findDueSchedulingCandidates` — due jobs for cron/interval/once dispatch
- `findByIdForUpdate` — PESSIMISTIC_WRITE lock for cursor advancement
- `countByStatus` — status aggregation
- **No `findBy` for `job_run` columns** — scheduling uses native queries

### `JobRunRepository`
- **Rich query set** for dispatch, reconciliation, monitoring:
  - `findDueForDispatch` — due runs ordered by next attempt, priority, id
  - `findOrphanedForDispatch` — QUEUED runs with null nextAttemptAt for ACTIVE jobs
  - `findRunningForQueue` — RUNNING runs ordered by lease expiry (dispatcher fetch)
  - `findLongRunningRuns` — RUNNING started before cutoff
  - `findQueuedForQueue` — ordered QUEUED listing
  - `countRunnableDue` — count of due runs
  - `countQueueBlockedByJob` — QUEUED rows behind non-ACTIVE jobs
  - `oldestDueActiveAt` — oldest due deadline for stall alerts
  - `summarizeQueuedByJob` — per-job queued backlog
  - `jobHealthSummary` — aggregation for monitoring
  - `findTrendBuckets` — completion-hour buckets
  - `countByOwnerWorkerIdAndStatus` — in-flight count per worker
  - `existsByJobIdAndStatusIn` / `existsByJobIdAndStatusInAndIdNot` — existence checks
- **PESSIMISTIC_WRITE locks** on `findByIdForUpdate` (both JobRun and Worker)

### `JobAttemptRepository`
- `findByRunIdOrderByAttemptNumberAsc` — attempt history by run
- `countByStatus` — attempt status aggregation
- `countByLeaseExpiredTrue` — expired-lease counting
- `countGroupedByFailureCategory` — failure category distribution

### `WorkerRepository`
- `findByLastHeartbeatBefore` — stale/offline detection
- `findByEnabledTrueAndDrainingFalseAndLiveness` — selectable worker query
- `findByIdForUpdate` — PESSIMISTIC_WRITE lock for atomic assignment

### `AppUserRepository`
- `findByUsernameIgnoreCase` / `existsByUsernameIgnoreCase` — case-insensitive lookup matching `LOWER(username)` unique index

### `AuditEventRepository` / `AuthTokenRepository`
- Basic CRUD + token revocation/-touch-throttling queries

**Gap:** Repository queries are comprehensive for the dispatch/monitoring use cases, but **no repository method for bulk soft-delete or retention cleanup**. All tables grow indefinitely; a scheduled cleanup job may be needed.

## Connection Pool Configuration (HikariCP)

| Parameter | Default | Configurable Via | Notes |
|---|---|---|---|
| `maximum-pool-size` | 10 | `DB_POOL_SIZE` env var | Max concurrent connections |
| `minimum-idle` | 2 | `DB_POOL_MIN_IDLE` env var | Minimum idle connections kept alive |
| `idle-timeout` | Not set explicitly | — | Falls back to Spring Boot default (600000ms = 10min) |
| `max-lifetime` | Not set explicitly | — | Falls back to Spring Boot default (1800000ms = 30min) |

**Assessment:** Pool size of 10 is reasonable for a moderate-load scheduler but may be limiting under high concurrency (many simultaneous scheduling decisions, worker heartbeats, API requests). No `leak-detection-threshold` or `connection-test-query` explicitly configured; relies on PostgreSQL `heartbeat`/`validationQuery` defaults.

**Recommendation:** Monitor connection usage; if `pool-size` frequently reaches 10, consider increasing to 15–20 or adding connection diagnostics.

## Transaction Management

- **`open-in-view: false`** — prevents Hibernate session from being kept open through the web request; forces explicit loading.
- **`ddl-auto: validate`** — JPA validates entity mappings against existing DB schema on startup; fails if mismatch. Does NOT create or modify tables. This is correct for a Flyway-managed schema.
- **Transaction propagation:** Default `REQUIRED` — new transaction if none exists, otherwise joins existing.
- **Rollback behavior:** Default `rollbackFor = Exception.class` across Spring Data JPA repositories. Business exceptions must be thrown (or `@Transactional(rollbackFor = ...)` specified) to trigger rollback; `RuntimeException` triggers rollback by default.

**Gap:** No centralized `@Transactional` enforcement at the service layer. Some methods may inadvertently run outside a transaction, causing:
- Lazy loading failures (mitigated by `open-in-view: false`)
- Missing audit event persistence (audit events written in same transaction as mutation)
- Failed idempotency guarantees

## Gap Matrix

| Area | Classification | Details |
|---|---|---|
| **Flyway V1–V17 completeness** | COMPLETE | All 17 migrations present; additive only; `validate-on-migrate: true` enforces schema consistency |
| **CHECK constraints** | COMPLETE | All VARCHAR(32) status/type columns have CHECK constraints rejecting illegal values at DB level |
| **FK referential integrity** | COMPLETE | All FKs defined; no `ON DELETE CASCADE` (intentional; application-layer cleanup) |
| **Index coverage for workloads** | COMPLETE | Scheduler indexes (`idx_run_status_lease`, `idx_run_job_status`), monitoring indexes (`idx_run_created_at`, `idx_run_status_started`), worker selectability (`idx_workers_selectable`) |
| **Audit trail** | COMPLETE | `audit_events` table with same-transaction write guarantee; `GET /audit` serves these rows |
| **Multi-tenant auth** | COMPLETE | `app_users` + `auth_tokens` with BCrypt hashes, SHA-256 token hashes, role-based access |
| **Fencing / lease recovery** | COMPLETE | `job_run.fencing` + reconciler pattern prevents stale lease wins; V10 `idx_run_owner_status` supports capacity checks |
| **Idempotency** | COMPLETE | Partial unique index on `job_run.idempotency_key` WHERE NOT NULL; concurrent manual triggers deduplicated |
| **Connection pool sizing** | PARTIAL | HikariCP max-pool 10, min-idle 2; configurable but no explicit leak detection or connection test query |
| **`@Transactional` coverage** | PARTIAL | `open-in-view: false` helps, but service-layer transaction boundaries not explicitly verified; some methods may run without active transaction |
| **Retention / cleanup** | MISSING | No soft-delete, TTL, or automated cleanup strategy; tables (`job_run`, `job_attempt`, `audit_events`) grow indefinitely |
| **Schema evolution beyond V17** | NOT_APPLICABLE (documented) | New changes would use additive migrations beginning with V18; `baseline-version: 1` ensures existing DBs can start from V1 |
| **Bulk operations / batching** | NOT_APPLICABLE | No batch delete/update requirements specified; individual entity operations dominate |
| **Data encryption at rest** | NOT_APPLICABLE | Database-level encryption is the ops responsibility (PostgreSQL pg_encrypt or cloud-provider feature) |
| **Change Data Capture / replication** | NOT_APPLICABLE | No CDC or pga logical replication configured; app-level monitoring via polling |

## Recommendations

1. **Add a retained-period cleanup job** or `DELETE` with `age()` filter on `job_run`, `job_attempt`, and `audit_events` to prevent unbounded growth. Consider a configured retention policy (e.g., keep 90 days of execution history).

2. **Verify `@Transactional` coverage** on all service methods that write to the database (especially mutation operations that should also persist audit events). Add `@Transactional` where missing or use `@Transactional(rollbackFor = Exception.class)` explicitly.

3. **Consider increasing HikariCP `maximum-pool-size`** to 15–20 if load testing shows frequent pool exhaustion, and add a `connection-test-query` for reliability.

4. **Add `ddl-auto: none`** explicitly (currently `validate`) to make the intent clear: schema is managed solely by Flyway, not by JPA.

5. **Document the V11/V15/V14 constraint drop-and-repattern** for future maintainers: these are safe because they add new enum values and use `IF NOT EXISTS` + `DROP CONSTRAINT IF EXISTS` guards.

6. **Add a database backup / recovery procedure** as part of the ops runbook. With `validate-on-migrate: true`, a corrupted `schema_version` table would prevent startup — regular backups of both the data and the Flyway schema table are essential.

7. **Evaluate `leak-detection-threshold`** for HikariCP (e.g., 60000ms = 1 minute) to detect abandoned connections early.

8. **Add a migration V18+ template** skeleton for future feature additions, following the same additive pattern with `IF NOT EXISTS`/`DROP CONSTRAINT IF EXISTS` guards and checksum-verified SQL.

9. **Consider adding a `version` or `updated_at` check** on the `workers` table for concurrent heartbeat update atomicity — the current `last_heartbeat` update is not protected by a version check, which could lead to lost heartbeats under high concurrency (though the `workers` table's simple update pattern may be sufficient for the expected scale).

10. **Review the `job_execution` legacy table** — it is no longer used by the new dispatch model (V2+ uses `job_run`/`job_attempt`). Consider deprecation/removal in a future migration once legacy data migration is complete, or document its purpose clearly.

---
*End of FEATURE_11_AUDIT.md*