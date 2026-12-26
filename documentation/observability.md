# Observability

> Metrics, logging, tracing, and alerting for the Distributed Job Scheduler.
> See `operations.md` for runbooks and `architecture.md` for diagrams.

---

## 1. Metrics (Prometheus / Micrometer)

All metrics use **bounded cardinality** — labels are limited to outcome/status
classes. Job/run/worker IDs belong in logs and traces, never in metric labels.

### 1.1 Business Metrics

| Metric | Type | Labels | Description |
|---|---|---|---|
| `scheduler.runs.created` | Counter | — | Logical runs materialized |
| `scheduler.runs.claimed` | Counter | — | Runs claimed by workers |
| `scheduler.attempts` | Counter | `outcome` (succeeded/failed/timed_out) | Terminal attempts by outcome |
| `scheduler.acks.rejected` | Counter | — | Stale/duplicate acks rejected (fencing) |
| `scheduler.retries.exhausted` | Counter | — | Runs that exhausted retry budget |
| `scheduler.failures` | Counter | `category` (`FailureCategory`) | Failed attempts by bounded failure category |
| `scheduler.retries.scheduled` | Counter | — | Retries scheduled with persisted backoff |
| `scheduler.retries.succeeded` | Counter | — | Retried attempts that eventually succeeded |
| `scheduler.dead_letters` | Counter | `category`, `reason` (`non_retryable`/`exhausted`) | Runs dead-lettered by category/reason |
| `scheduler.manual.retries` | Counter | — | Manual retry requests accepted |
| `scheduler.manual.retry_overrides` | Counter | — | ADMIN overrides extending exhausted budgets |
| `scheduler.manual.reruns` | Counter | — | Terminal runs replayed as new manual runs |
| `scheduler.misfire.slots_skipped` | Counter | — | Cron slots collapsed by latest-only catch-up |
| `scheduler.dispatch.send_failures` | Counter | `classification` (unsent/ambiguous) | Worker dispatch failures |
| `scheduler.leases.recovered` | Counter | — | Expired leases requeued by reconciler |

### 1.2 Queue & Capacity Gauges

| Metric | Type | Description |
|---|---|---|
| `scheduler.queue.depth` | Gauge | QUEUED runs awaiting dispatch |
| `scheduler.workers.queued_runs` | Gauge | RUNNING runs holding leases |
| `scheduler.queue.oldest_due_age_seconds` | Gauge | Age of longest-waiting queued run (alert source) |
| `scheduler.workers.active` | Gauge | Workers currently ACTIVE |
| `scheduler.workers.max_heartbeat_age_seconds` | Gauge | Oldest heartbeat among ACTIVE workers (alert source) |
| `scheduler.dead_letters.count` | Gauge | Runs currently carrying dead-letter metadata (terminal FAILED/EXHAUSTED) |

### 1.3 Latency Timers

| Metric | Type | Percentiles | Description |
|---|---|---|---|
| `scheduler.claim.duration.seconds` | Timer | p50, p95, p99 | Atomic claim operation duration |

### 1.4 Error Metrics

| Metric | Type | Description |
|---|---|---|
| `scheduler.poll.errors` | Counter | Scheduler/retry poll cycles aborted by unexpected errors |
| `scheduler.recovery.errors` | Counter | Per-run reconciler failures contained for the next tick |

---

## 2. Structured Logging

### 2.1 JSON Format (Production)

Enabled via `SPRING_PROFILES_ACTIVE=prod` (logback-spring.xml). Fields:

```json
{
  "@timestamp": "2026-10-18T12:34:56.789Z",
  "level": "INFO",
  "thread": "scheduler-1",
  "logger": "com.samruddhi.scheduler.scheduler.DueRunDispatcher",
  "message": "Claimed run 109 for worker worker-1 (fencing=1, attempt=1)",
  "mdc": {
    "requestId": "abc-123",
    "traceId": "job-42-run-109-attempt-1",
    "jobId": "42",
    "runId": "109",
    "attemptNumber": "1",
    "workerId": "1"
  }
}
```

**MDC keys** (populated by `RequestIdFilter`, `TracerService`, and scheduler loops):
- `requestId` — correlates HTTP request → logs → audit row
- `traceId` — business key: `job-<id>-run-<id>-attempt-<n>`
- `jobId`, `runId`, `attemptNumber`, `workerId` — entity IDs for filtering

### 2.2 Human-Readable (Development)

Default console pattern:
```
%d{yyyy-MM-dd'T'HH:mm:ss.SSSXXX} %5p [%15.15t] [%X{requestId:-}] %-40.40logger{39} : %m%n%wEx
```

### 2.3 Audit Logger

Separate `AUDIT` logger (in `logback-spring.xml`) for mutation events:
- Never JSON (human review in ops console)
- Redacted via `RedactionUtil` (key=value, bearer tokens, truncation)
- Same transaction as the mutation → no audit row without the change

---

## 3. Distributed Tracing

**Current**: MDC-based `traceId` correlation (business key). No OpenTelemetry SDK.

**Future** (when external consumer exists):
- OpenTelemetry Java agent for auto-instrumentation
- Propagate `traceparent` across scheduler→worker HTTP
- Export to Tempo/Jaeger
- Span attributes: `job.id`, `run.id`, `attempt.number`, `worker.id`

---

## 4. Health Checks

| Endpoint | Purpose | Probes |
|---|---|---|
| `GET /actuator/health` | Liveness | K8s livenessProbe — **never fails on transient DB outage** |
| `GET /actuator/health/readiness` | Readiness | K8s readinessProbe — fails if DB unavailable or no ACTIVE workers |
| `GET /actuator/health/liveness` | Liveness (explicit) | Separate from readiness |

**Liveness** = process is alive and not deadlocked.
**Readiness** = can serve traffic (DB reachable, worker pool non-empty).

---

## 5. Alert Rules (PrometheusRule)

### 5.1 Critical (Page Immediately)

```yaml
- alert: SchedulerQueueStalled
  expr: scheduler_queue_oldest_due_age_seconds > 900
  for: 5m
  labels:
    severity: critical
  annotations:
    summary: "Oldest queued run > 15min — dispatcher stalled or no workers"
    runbook: "https://.../runbooks/queue-backlog.md"

- alert: SchedulerLeaseRecoverySpike
  expr: rate(scheduler_leases_recovered[5m]) > 0.2
  for: 2m
  labels:
    severity: critical
  annotations:
    summary: "Lease recovery rate > 12/min — worker crashes or clock skew"
    runbook: "https://.../runbooks/stuck-lease.md"
```

### 5.2 Warning (Ticket/Investigate)

```yaml
- alert: SchedulerRetryStorm
  expr: rate(scheduler_attempts_outcome_failed[5m]) > 5
  for: 5m
  labels:
    severity: warning
  annotations:
    summary: "Failed attempts rate > 5/s — systemic downstream failure"
    runbook: "https://.../runbooks/retry-storm.md"

- alert: SchedulerDeadLetters
  expr: increase(scheduler_dead_letters_total{reason="non_retryable"}[10m]) > 0
  for: 5m
  labels:
    severity: warning
  annotations:
    summary: "Non-retryable failures dead-lettered — fix config/payload/downstream"
    runbook: "https://.../runbooks/dead-letters.md"

- alert: SchedulerRecoveryErrors
  expr: increase(scheduler_recovery_errors_total[5m]) > 0
  for: 2m
  labels:
    severity: warning
  annotations:
    summary: "Reconciler failed to recover runs — check DB/logs"
    runbook: "https://.../runbooks/retry-recovery.md"

- alert: WorkerHeartbeatStale
  expr: scheduler_workers_max_heartbeat_age_seconds > 270
  for: 5m
  labels:
    severity: warning
  annotations:
    summary: "Worker heartbeat > 4.5min — worker likely down"
    runbook: "https://.../runbooks/worker-outage.md"

- alert: SchedulerAckRejectionRate
  expr: rate(scheduler_acks_rejected[5m]) > 0.1
  for: 5m
  labels:
    severity: warning
  annotations:
    summary: "Stale ack rejections > 0.1/s — fencing churn or clock skew"
    runbook: "https://.../runbooks/stuck-lease.md"
```

### 5.3 Info (Dashboard Only)

```yaml
- alert: SchedulerMisfireSlotsSkipped
  expr: increase(scheduler_misfire_slots_skipped[1h]) > 0
  labels:
    severity: info
  annotations:
    summary: "Misfire slots collapsed — scheduler was down or late"
```

---

## 6. Dashboard Panels (Grafana)

### 6.1 Queue Health
- Queue depth over time (`scheduler_queue_depth`)
- Oldest due age (`scheduler_queue_oldest_due_age_seconds`)
- Runs by status (`scheduler_runs_by_status`)

### 6.2 Execution Outcomes
- Attempts by outcome (`scheduler_attempts`)
- Dispatch failure classification (`scheduler_dispatch_send_failures`)
- Lease recoveries (`scheduler_leases_recovered`)

### 6.3 Worker Fleet
- Active workers (`scheduler_workers_active`)
- Max heartbeat age (`scheduler_workers_max_heartbeat_age_seconds`)
- Capacity utilization (running / max_concurrency)

### 6.4 Latency
- Claim duration p50/p95/p99 (`scheduler_claim_duration_seconds`)

---

## 7. Log Aggregation (Loki)

**Labels** (bounded):
- `service` = scheduler | worker
- `level` = error | warn | info | debug
- `component` = scheduler | dispatcher | reconciler | worker-execution

**Filter examples**:
```logql
{service="scheduler"} |= "ERROR"
{service="worker"} |~ "Stale lease"
{service="scheduler", component="reconciler"} |= "EXHAUSTED"
```

---

## 8. Correlation IDs

Every HTTP response carries `X-Request-Id` (generated by `RequestIdFilter`).
Safe incoming `X-Request-Id` values are propagated. The same ID appears in:
- Server logs (MDC)
- Audit events (`audit_events.request_id`)
- Downstream API calls (if executor propagates)

---

*Updated 2026-10-18. See `operations.md` for runbooks and `retries-and-recovery.md` for retry details.*