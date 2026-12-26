# Cutover Runbook (`dispatch.mode`)

## Modes

| Mode | Cron path | Execution path | Use |
|---|---|---|---|
| `legacy` (opt-in fallback) | `isDue(lastExecutedAt)` | `JobExecutionOrchestrator` â†’ `job_execution`, immediate in-memory retry | Rollback / pre-cutover |
| `shadow` | legacy due-check + `SchedulingService.ensureDueRun` materializes runs/cursor | Legacy executes; runs only observed (`Shadow compare:` logs) | Staging validation |
| `durable` (default) | `ensureDueRun` per due job | `DueRunDispatcher` claim â†’ dispatch â†’ fenced ack; `RetryPoller` requeues via claims; legacy orchestrator idle | Current default |

Rollback is a one-line env change (`DISPATCH_MODE`) + restart. Downgrade keeps
all history tables; see `documentation/operations/operations-runbook.md` for DB-compatibility notes.

## Stage C â€” shadow validation checklist

1. Deploy staging with `DISPATCH_MODE=shadow`, production-like cron jobs.
2. For each due tick, confirm a `Shadow compare:` log with `runId/occurrenceKey`
   AND exactly one legacy `job_execution` row â€” never a durable attempt row
   (`job_attempt` stays empty; `job_run` rows exist but remain QUEUED).
3. Confirm occurrence stability: same slot across ticks maps to the same
   `occurrenceKey` (no duplicate `job_run` rows per slot).
4. Confirm no second live path: attempt count in `job_attempt` == 0 for the
   whole shadow window; scheduler/legacy success rates match baseline.
5. Soak â‰¥24h including one scheduler restart (cursor/misfire collapse logged).

## Stage D â€” durable cutover checklist

1. Back up the database; verify rollback instructions with the team.
2. Flip staging to `DISPATCH_MODE=durable`. Confirm within two poll intervals:
   - zero new `job_execution` rows;
   - `job_run` rows move QUEUED â†’ RUNNING â†’ SUCCEEDED/FAILED with exactly one
     valid lease each (fencing increments by 1 per claim);
   - `scheduler_acks_rejected` stays ~0; `scheduler_leases_recovered` ~0.
3. Failure drills (staging): kill a worker mid-run â†’ TIMED_OUT attempt +
   requeue + completion by second worker; pause scheduler 5 min â†’ single
   latest-only catch-up run; cancel a RUNNING run â†’ converges CANCELLED.
4. Monitor 48h: success/failure rates, queue age, lease recovery, worker
   health. Roll back on any duplicate-SUCCEEDED row for one logical run or any
   fencing gap; preserve run/attempt IDs for post-mortem.
5. Production: same sequence in a maintenance window; approve only when staging
   checks pass and alerts (`documentation/operations/operations-runbook.md`) are armed.

## In-flight runs during rollback

Runs QUEUED/RUNNING at rollback time stay in `job_run` as audit history; the
legacy path will not pick them up (it keys off its own tables). Either let
durable workers drain first (preferred: pause all jobs, wait for RUNNING â†’ 0,
then flip), or accept manual reconciliation of the leftover QUEUED runs via
`POST /runs/{id}/retry` after re-enabling durable mode.

## Phase 2 validation lessons (2026-10-14, applied to code)
- Exactly one loop may dispatch: `JobScheduler` (durable) only materializes runs;
  `RetryPoller` owns all claimâ†’dispatchâ†’ack. Two dispatching loops re-claim runs
  mid-flight and workers reject every attempt as stale (fencing still prevents
  duplicates â€” safe but wedged). Guarded by `JobSchedulerTest`.
- Poll/dispatch methods must not share one ambient `@Transactional`: claims stay
  invisible to workers until the outer loop commits â€” identical symptom. Claim,
  send, and ack each run in their own transaction. Guarded by
  `RetryPollerScopeTest` (reflection + behavior).
- After `docker compose build`, verify the running digest
  (`docker inspect <svc> --format {{.Image}}`) matches the fresh image before
  concluding anything about new behavior; `up -d` without changes does not
  recreate, and a stale image silently keeps old code live.

## Re-validation (independent audit, 2026-10-16)

Since the note below, these former blockers were fixed and proven: the legacy
retry poller re-dispatch loop (consume-on-dispatch), shadow-mode unbounded
`QUEUED` growth (per-job cap), the null-enum search 500s on PostgreSQL
(Specifications), the nginx stale-DNS 502s (runtime resolution), and an
overlap-claim mutual-deferral found by the new cross-instance IT (RUNNING-only
sibling check). New since then: brute-force throttle, V7 dispatcher indexes,
optimistic-locking 409s, consistent auth envelopes. What has NOT changed: no
48 h durable soak has been observed. The default is now `durable` (user-directed,
2026-10); the soak below remains a production-promotion prerequisite.

## Phase 4 recommendation: CONDITIONAL GO (2026-10-14)

Durable dispatch is validated end to end on this environment (first-try successes
with fencing=1, real failure recording, crash recovery via reconciler, cancel
convergence, fencing-guarded acks, per-job retry delays). All 130+ tests pass
including PostgreSQL-backed claim races and competing-poller simulations.

Conditions before promoting the durable default to production:
1. A measured staging soak (the required 48 h has NOT been observed; only
   minutes of durable runtime exist so far).
2. Operational sign-off with alerts armed (scheduler.queue.oldest_due_age_seconds,
   scheduler.leases.recovered, scheduler.acks.rejected).
3. TLS + generated secrets (still localhost defaults in this environment).

Not a NO-GO: no unresolved correctness or recovery defects remain open.
Not a production GO: soak time and prod secrets are outstanding.
Default is `durable` (2026-10, user-directed); the three conditions remain the
bar for production promotion.

