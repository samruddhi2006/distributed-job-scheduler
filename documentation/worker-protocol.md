# Worker Protocol

> The contract between the scheduler and workers. Covers registration,
> heartbeat, lease management, execution flow, and security boundaries.

---

## 1. Worker Registration

Workers register on startup and periodically thereafter via:

```
POST /workers
Content-Type: application/json

{
  "workerName": "worker-1",
  "host": "worker-host",
  "port": 8081,
  "capabilities": "API,SCRIPT,DATABASE",  // optional; blank = all types
  "softwareVersion": "1.2.3",            // optional; informational
  "maxConcurrency": 10                   // optional; 0 = unlimited
}
```

- **Upsert by `workerName`**: first registration → 201 Created; subsequent → 200 OK.
- Registration is deliberate re-activation: it sets `enabled=true`,
  `draining=false`, `liveness=ONLINE`, a fresh heartbeat, and derives `status=ACTIVE`.
- Capabilities, version, and max concurrency are refreshed only when supplied
  (heartbeat-only re-registrations don't wipe them). `capabilities` values are
  trimmed, uppercased, validated against `API|SCRIPT|DATABASE`, deduplicated,
  and blank/null means all types.
- Registration body fields are validated; malformed/conflicting input is `400`.
  Concurrent first registrations are still bounded by the unique `workerName`
  constraint.

---

## 2. Heartbeat

Workers send heartbeats every `worker.heartbeat.interval-ms` (default 30s):

```
POST /workers/{id}/heartbeat
```

- Updates `last_heartbeat` to now and sets `liveness=ONLINE`.
- A disabled worker (`enabled=false`) and one with `liveness=OFFLINE` are
  no-ops for heartbeats; they require explicit admin enable or re-registration.
- **Never clears `DRAINING`**: draining workers keep heartbeat freshness but
  remain excluded from dispatch selection.
- Admin `enable` clears `draining` and converts `OFFLINE` liveness (disabled or
  long-stale) to `UNKNOWN`; the worker stays `INACTIVE` until the next heartbeat
  proves liveness.
- `status` is derived by `Worker.refreshStatus()`: disabled → `OFFLINE`;
  draining → `DRAINING`; enabled/non-draining/`ONLINE` → `ACTIVE`; otherwise `INACTIVE`.

---

## 3. Dispatch (Scheduler → Worker)

The scheduler dispatches work via:

```
POST /worker/executions
X-Worker-Token: <shared-secret>
Content-Type: application/json

{
  "jobId": 42,
  "runId": 109,
  "attemptNumber": 1,
  "leaseToken": "uuid-v4",
  "fencing": 1,
  "payloadVersion": 5,
  "runPayload": "{\"url\": \"...\"}",  // per-run override; optional
  "idempotencyKey": "job-42-run-109-attempt-1",
  "traceId": "job-42-run-109-attempt-1"
}
```

### 3.1 Validation (Worker Side)

The worker **rejects** the request (returns `success=false`) if any check fails:

| Check | Failure Response |
|---|---|
| Invalid/unknown `X-Worker-Token` | HTTP 401 |
| Unknown `runId` | `success=false` |
| `leaseToken` mismatch | `success=false` (stale) |
| `fencing` mismatch | `success=false` (stale) |
| `status != RUNNING` | `success=false` (cancelled/completed) |
| `payloadVersion` mismatch | `success=false` (job config changed) |
| Duplicate `attemptNumber` for this `runId` | `success=false` (idempotent) |

All rejections return HTTP 200 with `success=false` — the scheduler treats
this as a failed attempt and enters the retry path.

### 3.2 Execution Flow

1. **Validate lease** (checks above).
2. **Insert attempt row** with `CLAIMED` status.
3. **Select executor** via `JobExecutorFactory` based on `JobType`.
4. **Update attempt** to `RUNNING`.
5. **Execute** the job (API call, script, or SQL).
6. **Insert attempt result** (`SUCCEEDED` or `FAILED` with output/error).
7. **Return** `{success, message, output}` to scheduler.

---

## 4. Lease Management

### 4.1 Claim (Scheduler Side)

When the dispatcher selects a worker for a QUEUED run:

1. Lock job row (`FOR UPDATE`), then worker row (`FOR UPDATE`).
2. Re-validate the locked worker is assignable: enabled, not draining,
   `ACTIVE`, `liveness=ONLINE`, supports the job type, and has capacity
   (`running attempts < maxConcurrency`, or unlimited when null).
3. Lock run row (`FOR UPDATE`).
4. Re-check overlap policy (if `allow_overlap=false`, ensure no RUNNING sibling).
5. **Atomically update run**:
   - `status = RUNNING`
   - `owner_worker_id = <selected>`
   - `lease_token = UUID.randomUUID()`
   - `fencing = fencing + 1`
   - `lease_expires_at = now() + 60s`
    - `attempt_count = attempt_count + 1` (reserves the attempt slot)
6. Dispatch with the exact claim context.

If any guard fails the run stays `QUEUED`; the dispatcher does not fall back
to an unhealthy, draining, disabled, incompatible, or saturated worker.

### 4.2 Renewal (Worker Side)

During execution, the worker renews its lease every ~20s:

```
PUT /worker/leases/{runId}?token=<leaseToken>
```

- Validates token + fencing + `status = RUNNING`.
- Extends `lease_expires_at` by 60s.
- Returns `false` if superseded (another claim won) → worker aborts.

### 4.3 Expiry & Reconciliation

If the worker dies or stalls, the lease expires. The **LeaseReconciler** runs
every 30s (bounded batch of 50) and for each expired RUNNING run:

| Condition | Action |
|---|---|
| `cancel_requested = true` | Converge to `CANCELLED` |
| No attempt row for reserved slot | Insert `TIMED_OUT` attempt (ambiguous outcome) |
| Attempts exhausted (`attempt_count >= max_attempts`) | Mark run `EXHAUSTED` (never revived) |
| Attempts remain | Requeue: `QUEUED` + `next_attempt_at = full_jitter_backoff` |

**Key invariant**: the reconciler runs in a **separate transaction per run**
(`REQUIRES_NEW`), so one poisoned run cannot block recovery of others.

---

## 5. Cancellation Semantics

### 5.1 QUEUED Runs
`POST /runs/{id}/cancel` → durably sets `status = CANCELLED`. Never requeued.

### 5.2 RUNNING Runs
`POST /runs/{id}/cancel` → sets `cancel_requested = true`. The worker and
reconciler converge to `CANCELLED`, but **in-flight side effects may complete**.
The API honestly returns `sideEffectMayContinue: true`.

### 5.3 Worker-Side Cancellation Check
Before and after each execution step, the worker checks `cancel_requested`:
- If true, aborts execution, records attempt as `FAILED` with "Cancelled by operator".
- The reconciler also converges RUNNING + cancel_requested → CANCELLED.

---

## 6. Executor Security Boundaries

### 6.1 API Executor (`ApiJobExecutor`)

**Resolution-based egress policy** — every resolved IP must be globally routable:

- Blocks: private ranges (10/8, 172.16/12, 192.168/16, 127/8, 169.254/16), link-local, multicast, reserved.
- Blocks: cloud metadata endpoints (169.254.169.254, `[fd00:ec2::254]`).
- Rejects: decimal/hex IP encodings, DNS rebinding (re-resolved per request), redirects to blocked targets.
- **Allowlist**: in-cluster names (e.g. `scheduler`) via `WORKER_HTTP_ALLOWLIST`.
- **Redirects**: followed up to 5 hops; each hop re-validated.
- **Idempotency**: `Idempotency-Key` propagated to downstream HTTP calls.

**Residual risks**: DNS rebinding TOCTOU, redirect target not re-validated mid-chain.
Mitigation: tight allowlist + authenticated downstreams + idempotency keys.

### 6.2 Database Executor (`DatabaseJobExecutor`)

- **Read-only**: only `SELECT`, `WITH`, `EXPLAIN` allowed (string check + DB role).
- **Single statement**: multi-statement batches rejected.
- **Row cap**: 1000 rows max.
- **Timeout**: per-statement timeout (job `timeoutSeconds`).
- **Real control**: deploy with a read-only DB role; string checks are defense-in-depth.

### 6.3 Script Executor (`ScriptJobExecutor`)

- **Disabled by default** (`WORKER_SCRIPTS_ENABLED=false`).
- **Working directory jail**: `WORKER_SCRIPTS_BASE_DIR` (default `/tmp/job-scripts`).
- **Timeout**: `timeoutSeconds` enforced via `ProcessBuilder.destroyForcibly()`.
- **Output cap**: 64 KB truncation.
- **NOT a sandbox**: no CPU/memory/filesystem/network isolation. Real isolation
  requires containers (gVisor, Kata, Firecracker) or dedicated VMs.

---

## 7. Worker Status Lifecycle

Worker state has three independent persisted concepts:

- **`enabled`** — administrative intent. Disabling (`POST /workers/{id}/disable`
  or deregistration) sets `enabled=false`, `draining=false`, `liveness=OFFLINE`,
  derived `status=OFFLINE`, and is sticky until admin enable or deliberate
  re-registration.
- **`draining`** — acceptance intent. Drain sets `draining=true`; derived status
  is `DRAINING` regardless of liveness. Enable clears it.
- **`liveness`** — observed heartbeat health: `ONLINE` (fresh heartbeat),
  `STALE` (older than `worker.heartbeat.timeout-seconds`, default 90s), `OFFLINE`
  (older than `worker.heartbeat.offline-timeout-seconds`, default 300s), or
  `UNKNOWN` (never observed/legacy).

Derived `status` compatibility contract:

| enabled | draining | liveness | status |
|---|---|---|---|
| false | any | any | `OFFLINE` |
| true | true | any | `DRAINING` |
| true | false | `ONLINE` | `ACTIVE` |
| true | false | other | `INACTIVE` |

The ShedLock-guarded health monitor only worsens liveness (`ONLINE → STALE →
OFFLINE`), never mutates disabled workers, and preserves `DRAINING` in status.
A heartbeat revives `STALE/INACTIVE` to `ONLINE/ACTIVE`; it never revives a
disabled/`OFFLINE` worker. `OFFLINE` liveness is distinct from admin `OFFLINE`
status.

## 8. Capacity-Aware Selection

The dispatcher selects workers via `WorkerSelectionService` with **no fallback**:

1. **Hard filter**: enabled, not draining, derived `ACTIVE`, `liveness=ONLINE`.
2. **Hard filter**: persisted heartbeat exists and is fresh.
3. **Hard filter**: capabilities include the job type (blank/null = all).
4. **Hard filter**: `running attempts < maxConcurrency` (null = unlimited).
5. Exclusions (e.g. `excludeWorkerId`) remove candidates.
6. Throws `IllegalStateException` when the candidate pool is empty; the
   dispatcher leaves the run `QUEUED`. It never relaxes health or capacity to
   force dispatch. Round-robin among remaining candidates.

---

## 9. Graceful Shutdown

On `SIGTERM` (or Spring context close):

1. `@PreDestroy` hook in `WorkerHeartbeat` calls `drainWorker(id)`.
2. Sets `draining=true` (scheduler stops selecting it); heartbeat stays fresh.
3. Spring's graceful shutdown (`server.shutdown=graceful`) stops accepting new HTTP requests.
4. In-flight executions complete (worker renews lease during execution).
5. If worker process dies mid-execution, lease expires → reconciler recovers.
6. Administrators may instead disable for sticky `OFFLINE`.

---

## 10. Worker Token Rotation

Zero-downtime rotation via comma-separated list in `WORKER_TOKEN`:

```
# Phase 1: deploy new token alongside old
WORKER_TOKEN="old-token,new-token"
# All services accept both; verify dispatches succeed

# Phase 2: remove old token
WORKER_TOKEN="new-token"
# Old token rejected exactly like a wrong token
```

Constant-time comparison (`MessageDigest.isEqual`) prevents timing attacks.

---

*Updated for Feature 4 (worker lifecycle, liveness, and hard selection). See `architecture.md` for sequence diagrams.*