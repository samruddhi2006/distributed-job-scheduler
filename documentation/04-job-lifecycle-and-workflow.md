# Job Lifecycle and Workflow

## Job States and Transitions

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> QUEUED: Scheduler detects due job
    QUEUED --> RUNNING: Dispatcher claims run
    RUNNING --> SUCCEEDED: Worker executes successfully
    RUNNING --> FAILED: Worker execution fails
    RUNNING --> TIMED_OUT: Lease expires without ack
    RUNNING --> CANCELLED: Cooperative cancellation
    FAILED --> RETRYING: Retry available (attempts remain)
    FAILED --> EXHAUSTED: Max attempts reached
    FAILED --> CANCELLED: Cancel exhausted run (ADMIN override)
    EXHAUSTED --> RERUN: ADMIN rerun (terminal source only)
    RETRYING --> RUNNING: Next attempt dispatched
    CANCELLED --> [*]: Terminal
```

## Lifecycle States

| State | Description |
|---|---|
| **PENDING** | Initial state before scheduler materializes into a durable run |
| **QUEUED** | Run created, waiting for dispatcher to claim |
| **RUNNING** | Execution in progress, worker has claimed the run via lease |
| **SUCCEEDED** | Worker executed successfully, job completed |
| **FAILED** | Execution failed, retry available if attempts remain |
| **EXHAUSTED** | All retry attempts consumed, terminal state |
| **CANCELLED** | Operator or cooperative cancellation stopped the run |
| **TIMED_OUT** | Lease expired, no acknowledgment received |

## End-to-End Workflow: Scheduled Run

```mermaid
sequenceDiagram
    actor S as Scheduler
    participant DB as PostgreSQL
    participant DP as DueRunDispatcher
    participant W as Worker

    Note over S,DB: Every 15s (ShedLock: jobPoll)
    S->>DB: SELECT * FROM jobs WHERE status='ACTIVE' ORDER BY id LIMIT 200 (page 0..4)
    loop For each ACTIVE job
        S->>DB: SELECT FOR UPDATE job row (lock)
        S->>S: Compute next cron slot in job.timezone (DST-aware)
        S->>S: Collapse missed slots → latest only (misfire policy)
        S->>S: If allow_overlap=false, check for RUNNING sibling
        S->>DB: INSERT INTO job_run (job_id, occurrence_key, ...) ON CONFLICT DO NOTHING
        alt INSERT succeeded
            S->>DB: New JobRun created (QUEUED, next_attempt_at=now)
        else INSERT conflict (duplicate occurrence_key)
            S->>DB: SELECT existing JobRun
        end
    end

    Note over DP,DB: Every 15s (ShedLock: retryPoll) — SOLE DISPATCHER
    DP->>DB: SELECT * FROM job_run WHERE status='QUEUED' AND next_attempt_at <= now ORDER BY next_attempt_at, job.priority DESC, id LIMIT 50
    loop For each due run
        DP->>DB: SELECT FOR UPDATE job row (lock)
        DP->>DB: SELECT FOR UPDATE run row (lock)
        DP->>DP: Re-check job.status=ACTIVE, allow_overlap (no RUNNING sibling)
        DP->>DB: UPDATE job_run SET status='RUNNING', owner_worker_id=?, lease_token=uuid(), fencing=fencing+1, attempt_count=attempt_count+1, lease_expires_at=now()+60s
        DP->>W: POST /worker/executions {runId, attempt, leaseToken, fencing, payloadVersion, runPayload, idempotencyKey, traceId}
        alt Connection refused / DNS / No route
            DP->>DB: UPDATE job_run SET status='QUEUED', attempt_count=attempt_count-1, lease_token=NULL, owner_worker_id=NULL, next_attempt_at=now()
        else Timeout / 5xx / Empty response (AMBIGUOUS)
            DP-->>DB: Leave RUNNING (reconciler will handle)
        else Success response
            DP->>DB: INSERT INTO job_attempt (run_id, attempt_number, worker_id, lease_token, status='SUCCEEDED', output, error, ended_at)
            DP->>DB: UPDATE job_run SET status='SUCCEEDED', next_attempt_at=NULL, lease_token=NULL, owner_worker_id=NULL
        else Failure response
            DP->>DB: INSERT INTO job_attempt (..., status='FAILED', error, ended_at)
            DP->>DP: If attempt_count >= max_attempts → FAILED, else QUEUED + next_attempt_at = full_jitter_backoff(attempt_count)
    end
```

## End-to-End Workflow: Manual Trigger

```mermaid
sequenceDiagram
    actor Client
    participant API as Scheduler API
    participant DB as PostgreSQL

    Client->>API: POST /runs/jobs/42/execute {Idempotency-Key: "abc-123"}
    API->>DB: BEGIN TX
    API->>DB: SELECT * FROM job_run WHERE idempotency_key='abc-123'
    alt Found existing run
        API->>DB: COMMIT
        API-->>Client: 200 OK {run: existing_run, created: false}
    else Not found
        API->>DB: INSERT job_run (job_id=42, occurrence_key='manual:uuid', idempotency_key='abc-123', status='QUEUED', next_attempt_at=now())
        API->>DB: INSERT audit_events (actor='client', action='run.trigger', resource_type='run', resource_id=new_id, ...)
        API->>DB: COMMIT
        API-->>Client: 201 Created {run: new_run, created: true}
    end
```

## End-to-End Workflow: Cooperative Cancellation

```mermaid
sequenceDiagram
    actor Operator
    participant API as Scheduler API
    participant DB as PostgreSQL
    participant R as LeaseReconciler
    participant W as Worker

    Operator->>API: POST /runs/123/cancel
    API->>DB: BEGIN TX
    API->>DB: SELECT * FROM job_run WHERE id=123 FOR UPDATE
    alt Status = QUEUED
        API->>DB: UPDATE job_run SET status='CANCELLED', next_attempt_at=NULL
        API->>DB: COMMIT
        API-->>Operator: 200 {run: CANCELLED, sideEffectMayContinue: false}
    else Status = RUNNING
        API->>DB: UPDATE job_run SET cancel_requested=true
        API->>DB: COMMIT
        API-->>Operator: 200 {run: RUNNING, cancelRequested: true, sideEffectMayContinue: true}
    else Terminal
        API->>DB: ROLLBACK
        API-->>Operator: 409 Conflict
    end

    Note over W: Worker checks cancel_requested before/after each step
    W->>DB: SELECT * FROM job_run WHERE id=123 FOR UPDATE
    W->>W: See cancel_requested=true
    W->>DB: INSERT job_attempt (status='FAILED', error='Cancelled by operator')
    W->>DB: COMMIT

    Note over R: Reconciler also converges
    R->>DB: SELECT expired runs...
    R->>DB: See cancel_requested=true on RUNNING run
    R->>DB: UPDATE job_run SET status='CANCELLED' (if not already terminal)
    R->>DB: COMMIT
```

## End-to-End Workflow: Worker Crash Recovery

```mermaid
sequenceDiagram
    autonumber
    participant R as LeaseReconciler
    participant DB as PostgreSQL
    participant W2 as Worker 2 (healthy)

    Note over R,DB: Every 30s (ShedLock: leaseReconciler)
    R->>DB: SELECT id FROM job_run WHERE status='RUNNING' AND lease_expires_at < now() ORDER BY lease_expires_at LIMIT 50
    loop For each expired run (per-run REQUIRES_NEW TX)
        R->>DB: BEGIN TX
        R->>DB: SELECT * FROM job_run WHERE id=? FOR UPDATE
        alt Run no longer RUNNING or lease extended
            R->>DB: ROLLBACK (skip)
        else Cancel requested
            R->>DB: UPDATE job_run SET status='CANCELLED', next_attempt_at=NULL, lease_token=NULL, owner_worker_id=NULL
            R->>DB: COMMIT
        else Attempts remain (attempt_count < max_attempts)
            R->>DB: INSERT job_attempt (attempt_number=reserved, status='TIMED_OUT', error='Lease expired...', ended_at=now())
            R->>DB: UPDATE job_run SET status='QUEUED', next_attempt_at=full_jitter(attempt_count), lease_token=NULL, owner_worker_id=NULL
            R->>DB: COMMIT
            Note over R: Next retryPoll will dispatch to Worker 2
        else Budget exhausted (attempt_count >= max_attempts)
            R->>DB: UPDATE job_run SET status='EXHAUSTED', next_attempt_at=NULL, exhausted_at=now(), lease_token=NULL, owner_worker_id=NULL
            R->>DB: COMMIT
            Note over R: FAILED runs NEVER revived automatically
        end
    end
```

## Manual Trigger with Idempotency

- `POST /runs/jobs/{jobId}/execute` with `Idempotency-Key` header
- Idempotency key replay returns original run (HTTP 200) if already created
- Prevents duplicate manual triggers
- Key is stored and checked within the same transaction

## Cooperative Cancellation

- `POST /runs/{id}/cancel` 
- QUEUED runs: durably marked CANCELLED
- RUNNING runs: sets `cancel_requested=true`, side effects may continue
- Terminal runs (COMPLETED/FAILED/EXHAUSTED): returns 409 Conflict
- Worker checks `cancel_requested` before/after each execution step
- Reconciler converges RUNNING runs with cancel_requested

## Scheduler Restart Safety

- `next_attempt_at` and cursors (`last_slot_at`) are durable
- On boot the poller resumes; missed slots collapse to latest-only (logged + metered)
- No catch-up flood by default (misfire policy = LATEST_ONLY)
- Retry backoff (`next_attempt_at`) persists across restarts