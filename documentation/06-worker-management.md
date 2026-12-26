# Worker Management

## Worker Registration

Workers register themselves with the scheduler via `POST /workers`. The registration is an upsert operation keyed by `workerName`:

```json
{
  "workerName": "worker-1",
  "host": "localhost",
  "port": 8081
}
```

- On first registration: creates new worker record with status ACTIVE
- On subsequent registration: updates existing worker with new heartbeat data
- Worker name must be unique in the system

## Worker Health and Heartbeat

Workers periodically send heartbeat information to the scheduler. The scheduler tracks:

| Field | Description |
|---|---|
| `last_heartbeat` | Timestamp of last received heartbeat (freshness signal) |
| `liveness` | Observed health: ONLINE / STALE / OFFLINE / UNKNOWN (V15) |
| `status` | Derived compatibility status: ACTIVE / INACTIVE / OFFLINE / DRAINING |

### Heartbeat Configuration

| Configuration | Default | Description |
|---|---|---|
| `WORKER_HEARTBEAT_MS` | 30000 | Heartbeat interval in milliseconds |
| `WORKER_HEARTBEAT_TIMEOUT_S` | 90 | Timeout after which heartbeat is considered missed |
| `WORKER_OFFLINE_TIMEOUT_S` | 300 | Time after missed heartbeats before worker marked OFFLINE |

## Worker Lifecycle States

| State | Meaning | Transitions |
|---|---|---|
| **ACTIVE** | Enabled, online, receiving leases | → INACTIVE (heartbeat missed), → DRAINING (admin command) |
| **INACTIVE** | Disabled, no fresh heartbeat | → ACTIVE (re-registration or fresh heartbeat), → OFFLINE (admin disable) |
| **DRAINING** | Accepting in-flight only, no new leases | → ACTIVE (admin enable), → OFFLINE (admin deregister) |
| **OFFLINE** | Sticky disabled, heartbeats never revive | → ACTIVE (explicit re-registration only) |

### Enable/Disable

- **POST /workers/{id}/enable**: Admin enables worker, clears draining, converts OFFLINE liveness to UNKNOWN; stays INACTIVE until fresh heartbeat
- **POST /workers/{id}/disable**: Admin disables worker (sticky OFFLINE; in-flight leases expire via reconciler)

### Drain

- **POST /workers/{id}/drain**: Admin marks worker draining — stops receiving new leases, finishes in-flight work

## Worker Capabilities

Workers advertise their supported executor types via `capabilities` column (CSV, normalized):

- `API` - Can execute API job type (HTTP calls)
- `SCRIPT` - Can execute SCRIPT job type (disabled by default, not a sandbox)
- `DATABASE` - Can execute DATABASE job type (read-only, 1000-row cap, query timeout)

Blank capabilities = all types supported.

- `V10` additive column: existing rows backfilled from legacy status without changing observable availability
- `software_version` column: surface in UI/API for operational awareness

## Worker Selection

The `WorkerSelectionService` applies hard filters when selecting a worker for dispatch:

1. **enabled** must be `true` (administrative intent, default true V15)
2. **draining** must be `false` (acceptance intent, default false V15)
3. **liveness** must be `ONLINE` (observed heartbeat health V15)
4. **status** must be `ACTIVE`
5. **Fresh heartbeat**: `last_heartbeat` must be within acceptable timeout
6. **Capability match**: Worker must support the job's type (API/SCRIPT/DATABASE)
7. **Capacity check**: Current runs < `max_concurrency` per worker

No fallback: if no worker passes the filter, the run remains QUEUED until a suitable worker becomes available.

## Worker Deregistration

- **DELETE /workers/{id}**: Deregister → OFFLINE (sticky; heartbeats never revive)
- OFFLINE workers are permanently excluded unless re-registered
- Re-registration via POST /workers with same workerName → deliberate activation ACTIVE + ONLINE

## Worker-Aware Features

- **Exclude worker ID**: Dispatch can exclude a specific worker ID (failover)
- **Round-robin among fresh ACTIVE workers**: Distributes load across available workers
- **Capacity-aware selection**: Prevents overloading a single worker beyond its `max_concurrency`

## Observability

- **Prometheus metrics**: `workers_active`, `workers_inactive`, `workers_draining`, `workers_offline`, `workers_lease_expired`, `workers_heartbeat_age_seconds`
- **Dashboard**: Worker overview page lists all workers with status, capabilities, last heartbeat, and controls (enable, disable, drain)
- **Logs**: Worker logs carry `traceId` (`job-<id>-run-<id>-attempt-<n>`) for correlation with scheduler logs