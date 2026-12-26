# Distributed Coordination

## Coordination Backbone: PostgreSQL

The Distributed Job Scheduler uses PostgreSQL 16 as the sole coordination backbone, eliminating the need for external queue or lock services. Correctness is guaranteed by ACID transactions, row-level locks, and UNIQUE constraints.

### Key Coordination Mechanisms

#### 1. Atomic Job Row Locking (`SELECT FOR UPDATE`)
- When the scheduler claims a job, it acquires a row-level lock on the `jobs` table
- Prevents two scheduler instances from simultaneously claiming the same job
- Lock released when transaction completes (commit/rollback)

#### 2. Atomic Run Row Locking (`SELECT FOR UPDATE`)
- When dispatching a run, the `job_run` row is locked exclusively
- Ensures only one dispatcher (scheduler or reconciler) processes a given run
- Combined with fencing token for additional safety

#### 3. Fencing Token (Monotonic Per Claim)
- Each claim increments a `fencing` counter on the `job_run` row
- New claim must present matching fencing token to succeed
- Stale claims (with old fencing) are rejected immediately
- Protects against two schedulers or a scheduler and worker racing on the same run

#### 4. UNIQUE Constraints
- `UNIQUE (job_id, occurrence_key)` — one logical run per occurrence
- `UNIQUE (idempotency_key) WHERE idempotency_key IS NOT NULL` — manual replay prevention
- `UNIQUE (run_id, attempt_number)` — duplicate dispatch idempotent at attempt level

#### 5. ShedLock (Efficiency Only)
- `shedlock` table tracks which instances are holding locks on named resources
- Used to prevent duplicate polling across scheduler instances
- **Correctness never depends on ShedLock**: DB constraints are the authority
- If ShedLock is disabled or missing, DB-level locks still provide correctness

#### 6. Per-Run REQUIRES_NEW Transaction (Reconciler)
- Lease reconciler uses separate REQUIRES_NEW TX for each run it processes
- Ensures reconciler actions are atomic and survive crashes
- Prevents partial updates from leaving data in inconsistent state

## Leader Election (If Implemented)

While the current design relies on DB-level locks for coordination, leader election can be implemented using:

- **ShedLock with DB lock table**: Named locks with `lock_until` timeout
- **PostgreSQL pg_try_advisory_lock**: Lightweight distributed lock
- **Consensus pattern**: One scheduler instance wins the "leader" role and serves as sole dispatcher

**Note**: The current implementation uses DB row locks + ShedLock for efficiency (reducing unnecessary polling), not for correctness. Any scheduler instance can perform scheduling; the DB ensures only one processes a given job/run at a time.

## Inter-Scheduler Coordination

Two scheduler instances running simultaneously:

1. Both poll for due jobs every 15 seconds (ShedLock serializes poll access)
2. When claiming a job, both attempt `SELECT * FROM jobs WHERE id=? FOR UPDATE`
3. One succeeds (acquires lock), the other blocks waits for lock, then sees `status='RUNNING'` or finds no available job
4. The losing scheduler's transaction rolls back, returns empty Optional, defers to the winning instance

## Scheduler-to-Worker Dispatch Coordination

1. **DueRunDispatcher** claims a RUNNING run via `SELECT FOR UPDATE` on `job_run`
2. Increments `fencing` counter and generates new `lease_token`
3. Posts `/worker/executions` with `leaseToken` and `fencing` context
4. Worker validates `lease_token` AND `fencing` match before proceeding
5. Worker acknowledges success; scheduler records attempt result
6. If worker fails to respond (timeout, connection refused), dispatcher leaves run as RUNNING
7. **LeaseReconciler** later recovers expired leases (every 30s)
8. Ambiguous outcomes (timeout/5xx) are handled by leaving run as RUNNING for reconciler to resolve

## Distributed Claim Concurrency

The durable run/attempt model explicitly handles concurrent claims:

```
Scheduler 1: BEGIN TX
Scheduler 1: SELECT * FROM job_run WHERE id=? FOR UPDATE  → sees status=QUEUED
Scheduler 1: UPDATE job_run SET status='RUNNING', fencing=1, lease_token='t1'

Scheduler 2: BEGIN TX (waits for S1's lock)
Scheduler 2: SELECT * FROM job_run WHERE id=? FOR UPDATE  → sees status='RUNNING'
Scheduler 2: ROLLBACK (returns empty Optional)

Scheduler 1: POST /worker/executions {leaseToken='t1', fencing=1, ...}
Worker: Validates token+fencing → success
```

If S2 later attempts to claim the same run, it sees the run is already RUNNING and defers.

## Crash Recovery Coordination

### Scheduler Crash Mid-Claim
- Lease expires after 60 seconds (configurable via `SCHEDULER_LEASE_SECONDS`)
- **LeaseReconciler** detects expired leases every 30s
- Re-running the poller resumes; missed slots collapse to latest-only (LATEST_ONLY policy)
- No catch-up flood by default
- At-least-once duplicate possible if scheduler claimed but crashed before completing dispatch

### Worker Crash Mid-Execution
- Lease expires if worker stops heartbeating (`WORKER_HEARTBEAT_TIMEOUT_S` = 90s default, 3× heartbeat interval)
- **LeaseReconciler** marks run TIMED_OUT, requeues with full-jitter backoff
- In-flight side effects may have completed; idempotency key prevents duplicate execution for API calls
- Attempt recorded with `TIMED_OUT` status and `LEASE_EXPIRED` diagnostic

### Network Partition (Scheduler↔Worker)
- Dispatch timeout → outcome AMBIGUOUS
- Scheduler leaves run as RUNNING, reconciler handles recovery
- Potential duplicate execution if worker actually succeeded but response didn't reach scheduler
- Mitigated by downstream idempotency (Idempotency-Key propagated automatically for HTTP calls)

## Distributed Locking Approach

The system uses PostgreSQL-native mechanisms for distributed coordination:

| Mechanism | Purpose | Correctness Dependency |
|---|---|---|
| `SELECT FOR UPDATE` | Row-level locking for claims | Yes (DB constraints) |
| `UNIQUE constraints` | Prevent duplicate runs/attempts | Yes (DB constraints) |
| `shedlock` table | Polling efficiency only | No (optional, correctness independent) |
| `fencing token` | Stale owner detection | Yes (integral to claim protocol) |
| ` REQUIRES_NEW TX` | Reconciler atomicity | Yes (integral to recovery) |

**Design Decision (ADR-001)**: PostgreSQL as coordination backbone. No external queue/lock service is required; ACID + row locks + UNIQUE constraints provide sufficient correctness for the product's throughput.

**Design Decision (ADR-002)**: ShedLock for efficiency only. Correctness never depends on ShedLock; DB constraints are the authority.