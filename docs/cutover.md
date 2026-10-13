# Cutover Runbook (`dispatch.mode`)

## Modes

| Mode | Cron path | Execution path | Use |
|---|---|---|---|
| `legacy` (default) | `isDue(lastExecutedAt)` | `JobExecutionOrchestrator` → `job_execution`, immediate in-memory retry | Production today |
| `shadow` | legacy due-check + `SchedulingService.ensureDueRun` materializes runs/cursor | Legacy executes; runs only observed (`Shadow compare:` logs) | Staging validation |
| `durable` | `ensureDueRun` per due job | `DueRunDispatcher` claim → dispatch → fenced ack; `RetryPoller` requeues via claims; legacy orchestrator idle | Target |

Rollback is a one-line env change (`DISPATCH_MODE`) + restart. Downgrade keeps
all history tables; see `docs/operations.md` for DB-compatibility notes.

## Stage C — shadow validation checklist

1. Deploy staging with `DISPATCH_MODE=shadow`, production-like cron jobs.
2. For each due tick, confirm a `Shadow compare:` log with `runId/occurrenceKey`
   AND exactly one legacy `job_execution` row — never a durable attempt row
   (`job_attempt` stays empty; `job_run` rows exist but remain QUEUED).
3. Confirm occurrence stability: same slot across ticks maps to the same
   `occurrenceKey` (no duplicate `job_run` rows per slot).
4. Confirm no second live path: attempt count in `job_attempt` == 0 for the
   whole shadow window; scheduler/legacy success rates match baseline.
5. Soak ≥24h including one scheduler restart (cursor/misfire collapse logged).

## Stage D — durable cutover checklist

1. Back up the database; verify rollback instructions with the team.
2. Flip staging to `DISPATCH_MODE=durable`. Confirm within two poll intervals:
   - zero new `job_execution` rows;
   - `job_run` rows move QUEUED → RUNNING → SUCCEEDED/FAILED with exactly one
     valid lease each (fencing increments by 1 per claim);
   - `scheduler_acks_rejected` stays ~0; `scheduler_leases_recovered` ~0.
3. Failure drills (staging): kill a worker mid-run → TIMED_OUT attempt +
   requeue + completion by second worker; pause scheduler 5 min → single
   latest-only catch-up run; cancel a RUNNING run → converges CANCELLED.
4. Monitor 48h: success/failure rates, queue age, lease recovery, worker
   health. Roll back on any duplicate-SUCCEEDED row for one logical run or any
   fencing gap; preserve run/attempt IDs for post-mortem.
5. Production: same sequence in a maintenance window; approve only when staging
   checks pass and alerts (`docs/operations.md`) are armed.

## In-flight runs during rollback

Runs QUEUED/RUNNING at rollback time stay in `job_run` as audit history; the
legacy path will not pick them up (it keys off its own tables). Either let
durable workers drain first (preferred: pause all jobs, wait for RUNNING → 0,
then flip), or accept manual reconciliation of the leftover QUEUED runs via
`POST /runs/{id}/retry` after re-enabling durable mode.
