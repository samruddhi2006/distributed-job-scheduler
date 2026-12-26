# Database Design

> Verified against a live PostgreSQL 16 instance on 2026-12-14 after Flyway
> migrated an empty database through V13 (`flyway_schema_history`: 13/13 rows
> `success = t`). V14 (interval scheduling) is additive SQL reviewed against
> the entity mappings; its live Flyway run is `UNVERIFIED` in this environment
> because Docker/Testcontainers are unavailable. Schema is managed **only** by
> Flyway; Hibernate runs with `ddl-auto=validate` in tests, so entity/schema
> drift fails the build.

---

## 1. Tables

| Table | Purpose | Growth |
|---|---|---|
| `jobs` | Job definitions and schedule configuration | Bounded by operator-created jobs |
| `job_run` | One row per logical occurrence (durable run) | Grows with executions; never deleted automatically |
| `job_attempt` | Append-only physical tries for a run | Grows with attempts; unique per `(run_id, attempt_number)` |
| `workers` | Registered workers, heartbeat and capacity | Bounded by fleet size |
| `job_execution` | Legacy execution table (pre-durable model) | Retained for read compatibility, not written by the durable path |
| `app_users` | ADMIN/OPERATOR accounts (BCrypt) | Bounded |
| `auth_tokens` | Revocable opaque Bearer sessions (SHA-256 at rest) | Bounded by sessions; expiry/revocation |
| `audit_events` | Durable audit trail written in the mutation transaction | Grows with mutations |
| `shedlock` | Cross-instance poller serialization (efficiency only) | Fixed rows |
| `flyway_schema_history` | Migration ledger | Fixed |

---

## 2. `jobs`

| Column | Type | Null | Default | Notes |
|---|---|---|---|---|
| `id` | bigint | no | identity | PK |
| `name` | varchar | no | | |
| `description` | varchar | yes | | |
| `type` | varchar | no | | CHECK `API\|SCRIPT\|DATABASE` |
| `schedule_type` | varchar | no | `'CRON'` | CHECK `CRON\|INTERVAL\|ONCE` (V14) |
| `schedule_expression` | varchar | yes | | cron for CRON; NULL for INTERVAL (V14); rejected for ONCE by app (V13 dropped NOT NULL) |
| `interval_value` | int | yes | | positive magnitude for INTERVAL; NULL otherwise (V14) |
| `interval_unit` | varchar | yes | | `SECONDS\|MINUTES\|HOURS\|DAYS` for INTERVAL; NULL otherwise (V14) |
| `run_at` | timestamp | yes | | UTC eligibility for ONCE; NULL for CRON/INTERVAL (V13/V14) |
| `status` | varchar | no | | CHECK `ACTIVE\|PAUSED\|COMPLETED\|FAILED` |
| `max_retries` | int | no | 3 | |
| `retry_delay_seconds` | int | no | 60 | full-jitter base |
| `timezone` | varchar | yes | `'UTC'` | IANA zone |
| `allow_overlap` | boolean | yes | false | |
| `payload` | text | yes | | type-specific JSON/command/SQL |
| `payload_version` | int | yes | 1 | bumped on payload edit |
| `timeout_seconds` | int | yes | 30 | |
| `priority` | int | yes | 5 | stored; not used for ordering (documented) |
| `version` | bigint | yes | | JPA optimistic lock |
| `last_slot_at` | timestamp | yes | | cron/interval cursor (UTC) |
| `next_run_at` | timestamp | yes | | next fire time (UTC); used by due-candidate query |
| `schedule_generation` | bigint | yes | 0 | bumped on recurring schedule/timezone edits and resume |
| `misfire_policy` | varchar | yes | | CHECK `SKIP\|LATEST_ONLY\|CATCH_UP` or NULL (V12); API alias `RUN_ONCE` normalized to `LATEST_ONLY` before persist |
| `created_at` / `updated_at` / `last_executed_at` | timestamp | yes | | lifecycle |

**Shape constraint (V14):**

```sql
CHECK (
  (schedule_type = 'CRON'
    AND schedule_expression IS NOT NULL
    AND run_at IS NULL AND interval_value IS NULL AND interval_unit IS NULL)
  OR
  (schedule_type = 'INTERVAL'
    AND schedule_expression IS NULL AND run_at IS NULL
    AND interval_value IS NOT NULL AND interval_value > 0
    AND interval_unit IN ('SECONDS', 'MINUTES', 'HOURS', 'DAYS'))
  OR
  (schedule_type = 'ONCE'
    AND run_at IS NOT NULL
    AND interval_value IS NULL AND interval_unit IS NULL)
)
```

This makes invalid CRON/INTERVAL/ONCE combinations unrepresentable (ONCE
schedule-expression emptiness is enforced by application validation for legacy
row compatibility). `chk_jobs_schedule_type` allows `CRON|INTERVAL|ONCE`.

Indexes: `idx_job_status (status)`, `idx_jobs_next_run (status, next_run_at)`,
`idx_jobs_schedule_type (schedule_type, status)`, and
`idx_jobs_due_schedule (status, schedule_type, next_run_at)` for due-candidate
selection (V14).

---

## 3. `job_run`

| Column | Type | Null | Default | Notes |
|---|---|---|---|---|
| `id` | bigint | no | identity | PK |
| `job_id` | bigint | no | | FK → `jobs(id)` |
| `occurrence_key` | varchar | no | | cron wall-clock slot, `once`, or `manual:<uuid>` |
| `status` | varchar | no | | CHECK `QUEUED\|RUNNING\|SUCCEEDED\|FAILED\|EXHAUSTED\|CANCELLED` |
| `attempt_count` | int | no | 0 | attempts consumed |
| `max_attempts` | int | no | | `1 + max_retries` |
| `next_attempt_at` | timestamp | yes | | durable retry/dispatch eligibility |
| `owner_worker_id` | bigint | yes | | FK → `workers(id)` |
| `lease_token` | uuid | yes | | fencing token holder marker |
| `fencing` | bigint | no | 0 | monotonic generation |
| `lease_expires_at` | timestamp | yes | | expiry trigger for reconciler |
| `cancel_requested` | boolean | yes | false | cooperative cancel signal |
| `run_payload` | text | yes | | per-run payload override |
| `idempotency_key` | varchar | yes | | unique when present |
| `exhausted_at` | timestamp | yes | | set with `EXHAUSTED` |
| `created_at` / `updated_at` | timestamp | yes | | |

Key constraints/indexes:

- `UNIQUE (job_id, occurrence_key)` — one logical run per occurrence (I1).
- `UNIQUE (idempotency_key) WHERE idempotency_key IS NOT NULL` — manual replay.
- FKs to `jobs` and `workers`.
- `(status, next_attempt_at)` for due selection;
  `(status, lease_expires_at, id)` for reconciliation;
  `(job_id, status)`, `(owner_worker_id, status)`, `(exhausted_at)`.

---

## 4. `job_attempt`

Append-only physical try.

| Column | Type | Null | Notes |
|---|---|---|---|
| `id` | bigint | no | PK |
| `run_id` | bigint | no | FK → `job_run(id)` |
| `attempt_number` | int | no | 1-based; UNIQUE with `run_id` |
| `worker_id` | bigint | yes | FK → `workers(id)` |
| `lease_token` | uuid | no | token presented for this try |
| `status` | varchar | no | CHECK `CLAIMED\|RUNNING\|SUCCEEDED\|FAILED\|TIMED_OUT` |
| `output` / `error` | text | yes | output capped at 64 KB in responses |
| `started_at` / `ended_at` | timestamp | yes | |

`UNIQUE (run_id, attempt_number)` makes duplicate dispatch idempotent at the
attempt level. Index `idx_attempt_run (run_id)` supports history reads.

---

## 5. `workers`

| Column | Type | Null | Notes |
|---|---|---|---|
| `id` | bigint | no | PK |
| `worker_name` | varchar | no | UNIQUE |
| `host` / `port` | varchar / int | no / yes | dispatch target |
| `status` | varchar | no | derived compatibility: `ACTIVE\|INACTIVE\|OFFLINE\|DRAINING` |
| `enabled` | boolean | no | admin intent, default true (V15); false is sticky OFFLINE |
| `draining` | boolean | no | acceptance intent, default false (V15) |
| `liveness` | varchar | no | observed health: `ONLINE\|STALE\|OFFLINE\|UNKNOWN` (V15) |
| `last_heartbeat` | timestamp | yes | freshness signal, not ownership |
| `capabilities` | varchar | yes | supported executor types (V10), normalized CSV |
| `software_version` | varchar | yes | (V10) |
| `max_concurrency` | int | yes | CHECK `>= 1` (V10) |
| `created_at` / `updated_at` | timestamp | yes | |

Indexes: `(status, last_heartbeat)` for health scans and the V15 selectable
worker index on `(enabled, draining, liveness, status)`. Liveness has a CHECK
constraint. V15 is additive; existing rows are backfilled from legacy status
without changing observable availability (`ACTIVE→enabled/ONLINE`,
`INACTIVE→enabled/UNKNOWN`, `DRAINING→enabled/draining/UNKNOWN`,
`OFFLINE→disabled/OFFLINE`).

---

## 6. Status vocabulary

| Layer | Values | Notes |
|---|---|---|
| Internal run status | `QUEUED, RUNNING, SUCCEEDED, FAILED, EXHAUSTED, CANCELLED` | persisted |
| Internal job status | `ACTIVE, PAUSED, COMPLETED, FAILED` | persisted |
| Public status (API) | `PENDING, RUNNING, RETRYING, COMPLETED, FAILED, CANCELLED` | derived by `StatusMapper`; never persisted |

Mapping: `QUEUED` with 0 attempts → `PENDING`, `QUEUED` with >0 attempts →
`RETRYING`, `RUNNING` → `RUNNING`, `SUCCEEDED` → `COMPLETED`, `FAILED`/
`EXHAUSTED` → `FAILED`, `CANCELLED` → `CANCELLED`; job `ACTIVE`/`PAUSED` →
`PENDING`, `COMPLETED` → `COMPLETED`, `FAILED` → `FAILED`.

---

## 7. Migration policy

- Additive-only after V9; V1–V9 are frozen history.
- V10 worker lifecycle, V11 `EXHAUSTED`, V12 misfire policy, V13 one-time
  scheduling, V14 recurring interval scheduling + due-candidate index.
- Every migration is exercised on an empty PostgreSQL 16 container during
  `mvn verify -Dci.it=true`; `OneTimeSchedulingIT.flywayV13AddsOneTimeColumns…`
  additionally asserts the V13 columns/nullability via `information_schema`.
  V14 runtime migration remains `UNVERIFIED` until Docker/Testcontainers are
  available.
- No destructive migration is applied to existing data: pre-V13 jobs default to
  `schedule_type='CRON'`, pre-V14 jobs keep NULL interval fields, preserving
  behaviour.
