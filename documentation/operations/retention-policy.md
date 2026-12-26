# Database Retention Policy

## Purpose

This document establishes the retention policy considerations for the Distributed Job Scheduler database. It defines what record categories exist, their operational vs. historical nature, and the implications of retention decisions. **No automatic deletion is implemented.** All cleanup is manual and intentional.

## Record Categories

### 1. `jobs` table

- **Nature**: Operational configuration data. Jobs define what work the scheduler dispatches.
- **Immutability**: Schedule/type changes are typically new jobs; status changes (ACTIVE -> PAUSED -> COMPLETED/FAILED) are updates.
- **Retention rationale**: Historical job configuration is valuable for auditing, debugging, and understanding past scheduling decisions.
- **Dependencies**: Referenced by `job_run.job_id` (NOT NULL FK, no cascade).
- **Deletion impact**: Deleting a job while runs reference it would violate the FK constraint (enforced by the database). Application-layer protection prevents orphaned runs.
- **Consideration**: May need to archive inactive jobs separately from active scheduling configuration.

### 2. `job_run` table

- **Nature**: Execution history. Each row represents a dispatched run of a job.
- **Immutability**: Status progresses forward (QUEUED -> RUNNING -> terminal), but status updates are mutations.
- **Retention rationale**: Execution history is essential for monitoring, troubleshooting, capacity planning, and audit trails.
- **Dependencies**: 
  - `job_run.job_id` => `jobs.id` (NOT NULL, no cascade)
  - `job_run.owner_worker_id` => `workers.id` (nullable)
  - `job_run.idempotency_key` has partial unique index (WHERE NOT NULL)
  - `job_execution` legacy table (V1, read-only compatibility)
- **Effects of deletion**: 
  - Running runs would become orphaned; monitoring would lose track of in-flight work.
  - Completed/terminal runs are part of historical records; deleting them loses execution evidence.
  - Idempotency key deduplication would be compromised if concurrent manual triggers are deleted.
- **Consideration**: Execution history grows indefinitely; retention period should be configured per operational needs.

### 3. `job_attempt` table

- **Nature**: Individual attempt within a run. A run may have multiple attempts (retries).
- **Immutability**: Attempt records are append-only; once created, they are not updated.
- **Retention rationale**: Attempt history shows the retry lifecycle, failure classification, and decision path for each execution.
- **Dependencies**: 
  - `job_attempt.run_id` => `job_run.id` (NOT NULL, no cascade)
  - `job_attempt.worker_id` => `workers.id` (nullable)
- **Effects of deletion**: 
  - Loses the retry decision trail for a specific run.
  - Failure category distribution and retry decision analytics would be incomplete.
  - Dead-letter records (`failure_category`, `dead_letter_reason`) would be lost, which is valuable for root-cause analysis.
- **Consideration**: Like job_run, grows indefinitely; retention period should be aligned with job_run.

### 4. `audit_events` table

- **Nature**: Durable audit trail. Every mutation that changes business state is recorded.
- **Immutability**: Once written, audit rows are never updated; only queried.
- **Retention rationale**: The audit trail is the primary evidence of what happened, when, and by whom. The javadoc for AuditService explicitly states: "if the audit row cannot be persisted, the mutation fails too — an action that cannot be recorded does not happen."
- **Dependencies**: None significant (standalone trail).
- **Effects of deletion**: 
  - Cannot delete audit events that correspond to mutations without also rolling back those mutations (transaction guarantee).
  - Selective deletion would break the "same-transaction" durability contract and create gaps in the audit trail.
  - Legal/compliance requirements may mandate keeping audit records for a minimum period.
- **Consideration**: The audit trail is the **most critical** record category for compliance and integrity. No automatic deletion is appropriate.

### 5. `workers` table

- **Nature**: Worker liveness and capacity metadata. heartbeats update `last_heartbeat` and `status`.
- **Immutability**: Individual rows are updated in-place; the row history is not preserved.
- **Retention rationale**: Current worker status is operationally critical; historical heartbeat data is less valuable but still useful for incident investigation.
- **Dependencies**: 
  - `workers.enabled`, `workers.draining`, `workers.liveness` checked by selection service.
  - `job_run.owner_worker_id` => `workers.id` (nullable).
- **Effects of deletion**: 
  - Losing a worker row would affect FK-referencing runs (but owner_worker_id is nullable).
  - Historical heartbeat patterns would be lost, limiting offline forensic analysis.
- **Consideration**: The `last_heartbeat` column is used for stale/offline detection; very old records are less relevant if the worker is no longer in service.

### 6. `app_users` / `auth_tokens` tables

- **Nature**: Authentication and authorization data.
- **Immutability**: User records are updated (password reset, enable/disable); tokens are revoked rather than deleted.
- **Retention rationale**: Security auditing requires knowing when accounts were created, last logged in, and when tokens were issued/revoked.
- **Dependencies**: `auth_tokens.user_id` => `app_users.id` (NOT NULL).
- **Effects of deletion**: 
  - Deleting a user would violate the FK constraint on auth_tokens.
  - Losing auth token history would blindside security incident investigation.
- **Consideration**: These are security-critical records; retention should comply with organizational security policy.

## Operational vs. Historical Data

| Category | Operational (fresh) | Historical (aging) |
|---|---|---|
| `job_run` | Active in-flight runs, current QUEUED/RUNNING backlog | Completed runs older than retention period |
| `job_attempt` | Recent retry activity, failure investigation | Full retry lifecycle for completed runs |
| `audit_events` | Recent mutations, ongoing compliance | Full audit trail for legal/regulatory |
| `workers` | Current liveness/selection, capacity checks | Historical heartbeat patterns, incident analysis |
| `jobs` | Active scheduling configuration, dispatch decisions | Historical job definitions for auditing |

## Archival Alternatives

Since no automatic deletion is implemented, archival is the recommended approach for managing table growth:

1. **Schema-level archival**: Partition `job_run`, `job_attempt`, and `audit_events` by `created_at` into hot/warm/cold tablespaces.
2. **Export to cold storage**: Periodically `pg_dump` or `COPY` tables older than N days to compressed SQL/CSV files in object storage.
3. **Read-only backup**: Take a `pg_dump` custom-format backup of tables older than retention period, then truncate in the live DB (manual step, deliberate).
4. **Retention-configurable**: Expose retention period as an application configuration (`job_run.retention_days`, `job_attempt.retention_days`, `audit_events.retention_days`) so the operation team can set the policy without code changes.

**No default retention period is specified.** The operational team must evaluate data growth rates, compliance requirements, and storage costs to determine appropriate thresholds.

## Backup and Restore Implications

- **Backup frequency**: Must include `job_run`, `job_attempt`, and `audit_events` to preserve full execution history.
- **Restore**: After restoration, all records are re-available. The `validate-on-migrate: true` Flyway setting ensures schema consistency after restore.
- **Point-in-time recovery**: If using PostgreSQL WAL archival, point-in-time recovery can restore the DB to any moment within the WAL retention window, preserving all records up to that point.
- **Flyway history**: The `schema_version` table tracks applied migrations. After restore, Flyway `validate-on-migrate` will compare the DB schema against the Flyway history and abort if there's a mismatch — ensure the `schema_version` table is preserved in backups.

## Decision Required

The retention policy is **CLASSIFIED: PARTIAL**. A product/ops decision is required before implementation:

1. What retention period (in days) is acceptable for each table category?
2. Is there a legal/regulatory minimum for audit_events?
3. Should retention be configurable per-environment (dev/staging/prod)?
4. Should archival be automated (scheduled export) or manual (ops-initiated pg_dump)?
5. What is the impact of data loss on incident investigation and compliance?

Until these decisions are made, no destructive cleanup, scheduled jobs, or default retention periods should be introduced.

## Related Documentation

- `docs/DATABASE_BACKUP_AND_RECOVERY.md` — Backup and restore procedures
- `docs/FEATURE_11_AUDIT.md` — Full database architecture audit (V1–V17, gap matrix)
- `docs/FEATURE_11_IMPLEMENTATION_REPORT.md` — Phase A transaction boundary hardening report