# Feature 5 Audit — Distributed Job Execution and Queue Management

Date: 2026-12-19
Scope: durable queue model, atomic claiming, worker capacity/backpressure,
leases/renewal/recovery, attempt history, retry/cancellation/idempotency
semantics, queue APIs/monitoring, frontend queue management, tests and docs.

The audit reviewed `DueRunDispatcher`, `RetryPoller`, `LeaseClaimService`,
`JobRunService`, `RunOpsService`, `RunController`, `MonitoringService`,
`WorkerSelectionService`, `WorkerExecutionService`, `LeaseRenewer`,
`LeaseReconciler`, `SchedulerMetrics`, `WorkerClient`, the run/attempt/worker
entities and repositories, migrations V1–V15, `application.yaml`, frontend run,
monitoring and worker pages, and the run/dispatcher/lease tests.

The existing durable run/attempt/claim model is the right architecture and is
preserved. This audit focuses on correctness, fairness, backpressure,
observability, management APIs and UI gaps within that model.

## Requirement Classification

| Area | Status | Evidence / Gap |
|---|---|---|
| Durable queue as source of truth | COMPLETE | `job_run` persists `QUEUED/RUNNING/terminal`, `next_attempt_at`, attempts, owner, lease token/expiry and fencing. `job_attempt` is append-only with `UNIQUE(run_id, attempt_number)`. No extra queue table is required. |
| Atomic claim / single owner | COMPLETE | `LeaseClaimService` locks job → worker → run, validates state/deadline/assignability/capacity, assigns a UUID lease, increments fencing and reserves attempt slot in one transaction. |
| Stale completion rejection | COMPLETE | `JobRunService.recordAttemptResult` validates token/fencing before inserting an attempt; stale/duplicate/terminal acks record nothing. |
| Bounded dispatch concurrency / backpressure | BROKEN | `RetryPoller` is a single scheduled loop that synchronously calls `dispatchDueRun`; a long worker HTTP call blocks all other due runs and can exceed the ShedLock window. There is no bounded in-flight dispatch pool, duplicate-submission guard, or overload metric. |
| Queue fairness with paused jobs | BROKEN | `dueRetries` selects the oldest due rows without filtering `job.status`; a large paused-job backlog can occupy every batch forever and starve newer runs of active jobs. Orphaned queued recovery has the same issue. |
| Lease configuration and lifecycle | PARTIAL | Lease duration is hard-coded to 60 s. Lease expiry is not cleared on ack, release, retry, cancel or reconciliation, so terminal/queued rows retain stale lease metadata. |
| Lease renewal and cancellation | PARTIAL | `renewLease` validates ownership but ignores `cancelRequested`, contradicting the documented "renewals revoked" behavior. The worker still cannot forcibly stop an external side effect, which must remain explicit. |
| Concurrent cancel/retry safety | BROKEN | `RunOpsService.cancelRun` and `retryRun` use plain reads and can race with a concurrent claim: a QUEUED cancel can read before a claim commits and overwrite RUNNING, reporting `sideEffectMayContinue=false` while work is in flight. Mutations need row locks. |
| Unsent/ambiguous dispatch taxonomy | COMPLETE | Proven-unsent transport failures release the reserved slot; timeouts/5xx/unknown outcomes remain RUNNING for the reconciler to mark TIMED_OUT. |
| Retry/backoff/exhaustion | COMPLETE | Full-jitter persisted backoff, per-job delay, and `EXHAUSTED` terminal state are implemented. Retry mutation needs lease cleanup and row lock. |
| Idempotent manual trigger/rerun | PARTIAL | Unique idempotency key replay works, but a replay with the same key for a different job or different payload silently returns the original run. Key length is unvalidated (DB limit 128). |
| Attempt history and run metadata | PARTIAL | Attempts are append-only, but `JobRunResponse` never populates `startedAt`, `endedAt`, `jobName`, lease expiry/age or owner worker name. Queue metadata is not exposed. |
| Queue APIs / monitoring | PARTIAL | `/runs` and `/monitoring/summary` exist, but there is no dedicated queue overview/ordered queue listing, per-job backlog, due/delayed/blocked split, or eligible/dispatchable metadata. Oldest due age currently includes paused jobs and future-delayed rows. |
| Frontend queue management | PARTIAL | Runs, run detail, monitoring and worker pages exist, but there is no queue-focused page with backlog KPIs, per-job backlog, dispatch order, lease/worker state and actions. |
| Observability | PARTIAL | Queue depth and oldest due age gauges exist, but there are no in-flight/queued dispatch-pool gauges or dispatch rejection and lease renewal/conflict counters. The oldest-due gauge is not filtered to runnable jobs. |
| Tests | PARTIAL | Claim/fencing/reconciler/retry basics are covered. Missing tests for bounded dispatch/rejection/duplicate guard, cancellation vs claim locking, renewal rejection after cancel, idempotency conflicts, paused backlog exclusion, lease metadata clearing, queue summary/listing and queue UI. Docker-backed ITs remain UNVERIFIED here. |
| Documentation | PARTIAL | Docs describe claim/lease/retry behavior but not the new bounded dispatch model, queue APIs/UI, queue fairness, cancellation renewal behavior, new metrics/configuration or remaining limitations. |

## Target Design (Within the Existing Architecture)

1. **Bounded dispatch pool**: add a bounded Spring-managed dispatch worker pool
   used by `RetryPoller`. The poller only submits run ids; a run id is never
   submitted twice concurrently. Pool full / duplicate / shutdown submissions
   leave the run QUEUED for a later tick. Claiming happens inside the worker
   task (never before queueing), so no lease sits idle in an executor queue.
2. **Runnable-only due selection**: due and orphaned queued queries filter to
   `job.status = ACTIVE`, preserving oldest-due-first with priority tie-break so
   paused backlogs cannot starve active jobs.
3. **Lease correctness**: make lease duration configurable (default 60 s, env
   override), clear `leaseExpiresAt` whenever a lease is released/converged,
   reject renewal for cancel-requested runs, and expose renewal/conflict
   metrics. Cooperative cancellation stays honest: side effects may continue,
   and the worker still checks supersession after execution.
4. **Locked run mutations**: `retryRun` and `cancelRun` lock the run row so they
   serialize with claim/ack/reconciler. Queued cancellation wins or loses
   atomically instead of overwriting a concurrent claim.
5. **Stronger idempotency**: validate key length; a replayed key must match the
   original job and payload override, otherwise return 409.
6. **Queue management surface**: add `GET /queue` (runnable/blocked/delayed/running
   summary plus per-job backlog) and `GET /queue/runs` (ordered queued/running
   listing with global position, eligibility/block reason and lease metadata).
   Enrich `JobRunResponse` (job name/status, owner worker name, lease expiry,
   started/ended timestamps, queue position/eligibility/block reason).
7. **Monitoring semantics**: oldest due age counts only ACTIVE-job due runs;
   summary exposes blocked queue depth separately from runnable depth.
8. **Frontend queue page**: add a Queue view with live backlog KPIs, per-job
   backlog, ordered runs, lease/worker details and cancel action, plus API
   types/tests.
9. **Observability/config**: document and expose dispatch concurrency/queue
   capacity/shutdown grace and lease duration; add dispatch in-flight/queued
   gauges, rejection counters and lease renewal counters.
10. **Tests and docs**: add backend unit/controller tests and PostgreSQL IT
    cases (unverified locally where Docker is unavailable), frontend API/page
    tests, and update all run/queue/operations documentation.

## Baseline / Verification Constraints

- Existing durable claim/reconcile/fencing behavior is preserved; no migration
  is required because all new metadata derives from existing columns.
- Docker/Testcontainers and Playwright are unavailable in this environment.
  Any new or existing PostgreSQL migration/concurrency IT or browser E2E
  remains **UNVERIFIED** and must be reported honestly.
