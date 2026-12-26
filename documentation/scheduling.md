# Scheduling Deep Dive

> Companion to `architecture.md` and `invariants.md`. This document details
> the scheduling engine internals: cron evaluation, one-time/delayed scheduling,
> misfire policies, cursor mechanics, and the materialization of logical runs.

---

## 0. Schedule Types (`jobs.schedule_type`, V13 + V14)

| Type | `schedule_expression` | `run_at` | interval fields | Behaviour |
|---|---|---|---|---|
| `CRON` | required | NULL | NULL | Wall-clock recurring; evaluated by the scheduler tick. Existing job rows default to `CRON`. |
| `INTERVAL` | NULL | NULL | required (`interval_value > 0`, `interval_unit`) | Fixed-rate recurring; elapsed-time advance from the previous scheduled slot (V14). |
| `ONCE` | NULL | required | NULL | One single run, created in the same transaction as the job. |

A `ONCE` job is submitted with **either** `runAt` (absolute ISO-8601 UTC
instant) **or** `delay` (seconds); the two are mutually exclusive. With neither,
the requested instant is "now" (immediate one-time run). A `runAt` more than
~1 s in the past is rejected as a client error rather than silently starting
immediately. The database CHECK `chk_jobs_schedule_type` restricts the
discriminator to `CRON|INTERVAL|ONCE`; `chk_jobs_schedule_shape` enforces the
matching non-null shape per type.

The single run uses `occurrence_key = 'once'` and `next_attempt_at = run_at`.
It is persisted **before** any dispatch, so delayed work survives process
restarts and never depends on an in-memory timer. Because it is a normal
`job_run` row, the existing claim/lease/fencing/retry/reconcile machinery
applies unchanged. When a `ONCE` run reaches a terminal state, the job itself
becomes `COMPLETED` on success or `FAILED` on exhaustion.

An `INTERVAL` job is submitted with `intervalValue` (positive integer) and
`intervalUnit` ∈ `SECONDS|MINUTES|HOURS|DAYS`; the total must not exceed 10
years (`10 * 365 * 86400` seconds). Intervals are elapsed-time based (UTC) and
anchored on the previous scheduled slot — **not** on execution completion —
so a slow run does not push future slots and overlapping runs stay governed by
`allowOverlap`. At creation the cursor is set to now and `next_run_at` to the
first slot; interval/timezone edits and resume rebase the cursor to now.

Edit semantics: schedule type is immutable after creation. `ONCE` cannot be
rescheduled (create a new job). `CRON` accepts expression/timezone edits;
`INTERVAL` accepts value/unit/timezone edits. Edits reset the recurring cursor
and bump `schedule_generation` so stale queued slots are not mistaken for the
new schedule.

---

## 1. Cron Evaluation & Time Zones

The scheduler uses Spring's `CronExpression` (6-field: second minute hour day month day-of-week).
Every job carries an IANA timezone (e.g. `America/New_York`, `Europe/Berlin`, `UTC`).
Occurrence keys are **wall-clock strings in that zone** (e.g. `2026-10-18T03:00:00`),
so DST transitions are handled naturally:

- **Spring forward (gap)**: the missing wall time is skipped; the next valid
  occurrence becomes the next due slot.
- **Fall back (overlap)**: the repeated wall time resolves to the **earlier**
  instant (`ZonedDateTime.ofLocal` preference) and fires once; comparison for
  progress always uses UTC instants so the second overlap cannot re-fire.

The cursor (`last_slot_at`, `next_run_at`) is stored as UTC `LocalDateTime`
in the `jobs` table. Cron matching converts the UTC cursor into the job zone's
wall clock; interval slots advance by elapsed UTC duration from the cursor.
This avoids DST ambiguity in the database while preserving operator intent.

---

## 2. Cursor Mechanics

Each active job tracks:

| Column | Meaning |
|---|---|
| `last_slot_at` | UTC instant of the last slot considered/materialized (the cursor) |
| `next_run_at` | UTC instant of the next known fire time; at creation/update/resume published without waiting for the first tick, and used by the due-candidate query |
| `schedule_generation` | Incremented on recurring schedule/timezone edits and resume; obsolete queued runs can be detected |

On every scheduler tick (default 15s), `JobScheduler` loads a bounded set of
due candidates (`ACTIVE`, `CRON`/`INTERVAL`, `next_run_at IS NULL OR <= now`,
5 pages × 200, ordered by id). For each candidate, `ensureDueRun`:

1. **Lock the job row** (`SELECT ... FOR UPDATE`).
2. **Compute next slot** strictly after `cursor = last_slot_at ?? created_at`
   using the schedule type (`nextSlot` for CRON, `nextIntervalSlot` for INTERVAL).
3. **If next slot > now**: publish `next_run_at` and return (nothing due).
4. **Collect all due slots** (bounded by `max-catchup-slots`, default 500).
5. **Apply backlog age bound + misfire policy** to decide which slots to materialize.
6. **Overlap check** (if `allow_overlap=false`): defer if a QUEUED or RUNNING run exists (cursor stays).
7. **Create JobRun(s)** via `INSERT ... ON CONFLICT DO NOTHING` (UNIQUE on `job_id, occurrence_key`).
8. **Advance cursor** to the latest due slot (even if policy materialized nothing).

---

## 3. Misfire Policies

Controlled by per-job `misfire_policy` (NULL = global `scheduler.misfire-policy`, default `LATEST_ONLY`).
Invalid policy values are rejected with 400 at create/update time.

| Policy | Behavior | Use Case |
|---|---|---|
| `SKIP` | Missed slots (older than `misfire-threshold-seconds`) are dropped; cursor advances past them. | Batch jobs where running late is worse than skipping. |
| `LATEST_ONLY` (alias `RUN_ONCE`) | All missed slots collapse into a single latest run; earlier slots counted as skipped. | Default. Idempotent work where only the latest state matters. |
| `CATCH_UP` | Every missed slot is materialized as a separate run (bounded by `max-catchup-slots`). | Audit/catch-up workloads; bounded to prevent run explosion. |

A slot is a "misfire" when it is older than `scheduler.misfire-threshold-seconds`
(default **60 s**). This separates "tick slightly late" (normal) from
"scheduler was down for hours" (true misfire). A threshold of 0 would classify
every late slot as a misfire; under `SKIP` that drops ordinary late ticks, so
60 s is the shipped default.

**Maximum missed-execution age:** `scheduler.max-missed-age-seconds` (default
**86400 s** = 24 h) is an absolute bound. Slots older than the cutoff are never
materialized under any policy and are counted in `metrics.misfireSlotsSkipped`.
If the whole backlog is stale (even the latest due slot), all slots are skipped
and the cursor resets to now. For collapsing policies (`SKIP`/`LATEST_ONLY`),
if scanning hits the per-tick slot cap before finding the latest slot, the
partial backlog is skipped and the cursor resets to now rather than guessing.
`CATCH_UP` materializes only slots inside the age cutoff and cap.

---

## 4. Occurrence Identity & Deduplication

The **occurrence key** is the stable identity of one logical firing:

- **Cron slots**: `cron:<zone>:YYYYMMDDTHHMMSS` in the job's timezone (wall clock).
- **Interval slots**: `interval:<zone>:YYYYMMDDTHHMMSS` using the UTC instant
  of the second-aligned slot, so every scheduler derives the same key.
- **One-time jobs**: the literal `once` (a `ONCE` job has exactly one run).
- **Manual triggers**: `manual:<uuid>` (generated by `OccurrenceKeyGenerator.manualKey()`).

The `UNIQUE(job_id, occurrence_key)` constraint on `job_run` guarantees
exactly-one run per logical occurrence. Concurrent schedulers racing to create
the same run will hit the constraint; losers read the winner's row and proceed
without duplicating work.

---

## 5. Manual Triggers

Manual runs (`POST /runs/jobs/{id}/execute`) bypass the cron evaluator:

1. Generate `manual:<uuid>` occurrence key.
2. `INSERT INTO job_run` with `QUEUED`, `next_attempt_at = now()`.
3. Idempotency via optional `Idempotency-Key` header (replays return existing run).
3. Retry poller picks it up on next tick (≤5s by default).

Reruns (`POST /runs/{id}/rerun`) create a fresh `manual:<uuid>` run copying the
source run's payload override; the source run is untouched.

---

## 6. Priority & Dispatch Ordering

The `jobs.priority` column (default 5, higher = more important) influences
**dispatch tie-breaking only**. The retry poller orders due runs by:

1. `next_attempt_at` ASC (oldest due first — nothing starves)
2. `job.priority` DESC (higher priority wins ties)
3. `id` ASC (deterministic tie-break)

Priority does **not** affect scheduling order or cron evaluation. It is a
soft signal for the dispatcher when multiple runs become due at the same
instant. Do not rely on it for strict fairness or tenant isolation.

---

## 7. Configuration Reference

| Property | Default | Description |
|---|---|---|
| `scheduler.poll-ms` | 15000 | Cron evaluation tick interval |
| `scheduler.retry-poller-ms` | 5000 | Retry dispatch tick interval |
| `scheduler.retry-batch-size` | 50 | Max runs dispatched per retry tick |
| `scheduler.misfire-policy` | LATEST_ONLY | Global misfire policy (`SKIP`, `LATEST_ONLY`/`RUN_ONCE`, `CATCH_UP`; `RUN_ONCE` normalizes to `LATEST_ONLY`) |
| `scheduler.misfire-threshold-seconds` | 60 | Age threshold for a slot to be considered a misfire |
| `scheduler.max-catchup-slots` | 500 | Cap on slots materialized per job per tick (CATCH_UP) |
| `scheduler.max-missed-age-seconds` | 86400 | Absolute max age of a missed slot; older slots are skipped and a stale backlog resets the cursor to now |
| `dispatch.mode` | durable | `legacy` \| `shadow` \| `durable` |

---

## 8. Failure Scenarios & Recovery

| Scenario | Behavior |
|---|---|
| Scheduler down 2h, job runs every 5m | On restart: `LATEST_ONLY` creates 1 run; `CATCH_UP` materializes due slots within `max-catchup-slots` and `max-missed-age-seconds`; `SKIP` creates 1 run (next future slot) |
| Backlog older than `max-missed-age-seconds` | Latest due slot is stale → all skipped (counted), cursor resets to now, no flood |
| Scheduler down past interval slot | `INTERVAL` next slots stay anchored on the scheduled cursor (elapsed-time), not on completion or restart time |
| Cron/interval edited or job resumed | Cursor rebased from now, `next_run_at` recalculated, `schedule_generation` increments; stale queued runs detected |
| Two schedulers race same job | ShedLock serializes ticks; job row `PESSIMISTIC_WRITE` lock and UNIQUE constraint back up correctness |
| Clock skew | All scheduling uses server JVM clock (UTC); NTP required |

---

*Updated 2026-12-19 (V14 interval scheduling + complete scheduling engine). See `invariants.md` for the formal guarantees (I1–I4).*