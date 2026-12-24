# Phase 2 Validation Report — End-to-End Execution

## 1. Baseline (Step 1)

- Date: 2026-10-14. Git tree clean at `c29a903`, no uncommitted changes.
- `mvn verify -Dci.it=true`: **80 tests, 0 failures, 0 errors** (16 suites incl. 4 Testcontainers ITs).
- Docker: postgres:16 healthy, scheduler :8080, worker-1 :8081, worker-2 :8082 — all Up ~18 min.
- `GET /actuator/health`: UP (db UP). Unauthenticated `/jobs` → 401 as designed.
- Dispatch mode: `legacy` (compose default `DISPATCH_MODE:-legacy`; scheduler logs `dispatch.mode=legacy` every 15 s poll).
- Flyway: 5 migrations validated, schema version 5 (V1 baseline as applied SQL on fresh volume + V2–V5; no BASELINE marker row on this instance).
- Database counts (read-only): jobs=0, workers=2 (worker-1, worker-2, ACTIVE, fresh heartbeats), job_execution=0, job_run=0, job_attempt=0, shedlock=4 locks.
- Prior HikariCP "connection closed" warnings root-caused in Phase 1: postgres container was recreated at 19:30:41, killing pooled connections; Hikari self-healed. No pool change warranted.

## 2. Execution path trace (Step 2)

Legacy (`dispatch.mode=legacy`), verified in source:
`JobScheduler` (15 s poll, ShedLock `jobPoll`, paged `findByStatus(ACTIVE)`)
→ `ScheduleEvaluator.isDue` (`cron.next(lastExecutedAt ?? createdAt) <= now`, system zone)
→ `WorkerSelectionService.selectWorker` (freshness filter + round-robin)
→ `JobDispatchService.dispatch` → `JobExecutionOrchestrator.execute`
→ `JobExecutionService.createExecution` (RUNNING row)
→ `WorkerClient` POST `{jobId, executionId}` + `X-Worker-Token` to `http://host:port/worker/executions`
→ `WorkerExecutionService` (ACTIVE check, lease checks skipped on legacy path, executor by type)
→ success: `markExecutionCompleted` + `lastExecutedAt=now`; failure: **immediate synchronous in-memory recursion** on the same worker until `retryCount == maxRetries`, then `markExecutionFailed`. `retryDelaySeconds` is not honored on this path (durable path honors it via `next_attempt_at`).

Gap noted: because legacy retries recurse synchronously, a live fail-then-succeed sequence cannot be staged by editing the job mid-retry; terminal-failure evidence below shows exhausted retries instead.

## 3. Legacy happy path (Step 3)

_To be filled with API responses and DB evidence._

## 3. Legacy happy path (Step 3)

Demo job `demo-healthcheck-001` (id 1, API GET `http://scheduler:8080/actuator/health`,
cron `0 * * * * *`, maxRetries 2, timeout 10 s — no external dependency, no secrets).
Created 201; invalid cron rejected with 400 (validation evidence).

First tick 19:56: execution 1 → COMPLETED, attempt 1/retry 0, ~4.8 s, worker row
id 2 (= `worker-1`; row IDs do not map ordinally to names — worker-2 registered first).
Worker log shows receipt → `ApiJobExecutor` → success; zero duplicate rows per tick.
Subsequent ticks alternated workers 1,2,1,2… (round-robin over DB-list positions).

## 4. Retries, failure, restarts (Step 4)

- `demo-fail-terminal-001` (id 2, deterministic 401 from `/actuator/nonexistent`,
  maxRetries 2): every poll creates one execution that fails instantly, retries twice
  **synchronously**, ends FAILED with `attemptNumber=3/retryCount=2` and the error
  persisted. Retrying the same slot every 15 s poll (not just per cron slot) is by
  design — `lastExecutedAt` advances only on success.
- Fail-then-succeed could not be staged live: legacy retries recurse in-memory with
  no delay, so no edit window exists. Covered by unit tests instead.
- `docker restart worker-1`: re-registered into the SAME row (upsert by name, no
  duplicate), ACTIVE, fresh heartbeat; dispatch continued on both workers.
- `docker restart scheduler`: resumed polling within ~40 s, found both ACTIVE jobs.
- `DELETE /jobs` with history would hit the `job_execution.job_id` FK (no cascade),
  so cleanup uses PAUSE (both demo jobs paused at end of validation).

## 5. Shadow mode (Step 5a)

`DISPATCH_MODE=shadow` (scheduler recreate, volume preserved): logs
`dispatch.mode=shadow` + `Shadow compare: job … run=2/cron:UTC:…` with stable keys
(same slot → same run, incl. idempotent re-logging). Result: 2 runs materialized,
**0 attempts**, legacy executions uninterrupted. Shadow never executes — confirmed.
Failing job showed `run=none` (overlap deferral: its QUEUED shadow run blocks new
slots while `allowOverlap=false`) — correct per policy.

## 6. Durable mode (Step 5b) — real defect found and fixed live

Initial durable run showed every attempt rejected as
`stale lease … (superseded…)` with fencing/attempts burning to terminal FAILED
without a single execution (runs 1–3, 6–21). Fencing correctly *prevented*
duplicate execution throughout (I2 held), but liveness was broken.

Root causes (two compounding issues):
1. **Dual dispatchers**: `JobScheduler` (durable branch) dispatched directly AND
   `RetryPoller` dispatched the same QUEUED runs → mid-flight re-claims → every
   worker check saw a superseded fencing. Fix: `JobScheduler` durable branch now
   only materializes (`SchedulingService.ensureDueRun`); `RetryPoller` owns all
   dispatch. Regression test `JobSchedulerTest` (3 tests) guards it.
2. **Oversized transaction**: `RetryPoller.poll()` was `@Transactional`, so claims
   stayed invisible to workers until the whole poll loop committed — same symptom
   even with a single dispatcher. Fix: no ambient tx on `poll()` (legacy branch
   reloads the job via fetch-join query); claim/send/ack keep separate
   transactions. Regression test `RetryPollerScopeTest` (4 tests, incl. reflection
   guards on both methods).

A temporary worker debug log pinpointed the exact mismatch (request fencing=3 vs
row fencing=2/QUEUED/null-token); it was reverted after diagnosis (no debug code
remains). A scratch reproduction IT passed and was deleted.

Post-fix durable evidence (fresh image digest-verified live): runs 22–28 —
first-try SUCCEEDED with fencing=1/attempt=1 and real health-check output; the
failing job recorded a genuine 401 attempt; attempt burn stopped; **zero stale
rejections since the fix took effect** (last at 20:42:58, pre-fix in-flight).
Run 22 (stale att1 under old image → success att2 under new) demonstrates
cross-version recovery. Leftover QUEUED runs cancelled via API (one 409 on an
already-terminal run — correct behavior).

## 7. Multi-worker (Step 6)

Both workers ACTIVE throughout (one restart test). Legacy alternating dispatch
w1,w2,w1,w2…; durable claims spread across workers with failover to the other
worker on reclaim. Caveat documented: rotation is over DB-list positions, and row
IDs do not correspond to worker names — no strict balance guarantee claimed.

## 8. State after validation

- Mode reverted to `legacy` (default); both demo jobs PAUSED (history preserved as
  evidence; delete would violate FK).
- Non-terminal leftover runs (13/14 already terminal → 409 as designed; 24)
  cancelled via API.
- No database reset, no volume deletion, no destructive SQL at any point.
- Known remaining risks: multi-scheduler claim race untestable with one scheduler;
  `dueRetries` loads an unbounded list (fine at current scale); OpenAPI still
  absent (Boot-4-compatible springdoc unavailable); frontend does not exist.
