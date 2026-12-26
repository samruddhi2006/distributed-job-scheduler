# Scaling & Capacity Planning

> Horizontal scaling limits, bottlenecks, and capacity assumptions for the
> Distributed Job Scheduler.

---

## 1. Current Scaling Model

```
                    ┌─────────────────┐
                    │  PostgreSQL 16  │ ◄── Single writer bottleneck
                    │  (single primary)│
                    └────────┬────────┘
                             │
        ┌────────────────────┼────────────────────┐
        │                    │                    │
        ▼                    ▼                    ▼
   ┌─────────┐         ┌─────────┐         ┌─────────┐
   │Scheduler│         │Scheduler│         │Scheduler│  (×N, ShedLock serializes)
   │   #1    │         │   #2    │         │   #3    │
   └────┬────┘         └────┬────┘         └────┬────┘
        │                   │                   │
        └───────────────────┼───────────────────┘
                            │ HTTP dispatch
                            ▼
                    ┌─────────────────┐
                    │  Workers (×M)   │  (independent scaling)
                    │  API/SCRIPT/DB  │
                    └─────────────────┘
```

**Key principle**: Schedulers coordinate through PostgreSQL (row locks, UNIQUE
constraints). Workers are stateless and scale independently.

---

## 2. Scaling Limits (Current Design)

| Dimension | Soft Limit | Hard Constraint | Scale Strategy |
|---|---|---|---|
| Active jobs | 100k | Poll scans 5×200/tick (15s) | Partition by tenant/queue (future) |
| Runs/sec | ~50 | RetryPoller batch=50, 15s | Increase batch, decrease interval |
| Concurrent executions | Workers × max_concurrency | Worker selection round-robin | Capacity-aware selection (W5) |
| History retention | Configurable | Manual cleanup / partition | Archival job + partition by date |
| Scheduler instances | 3–5 | ShedLock contention on single DB | Shard by job_id modulo (future) |

**Primary bottleneck**: Single PostgreSQL writer throughput under high contention
on `job_run` and `job_attempt` tables.

---

## 3. Capacity Assumptions (Initial Hypotheses)

| Parameter | Value | Rationale |
|---|---|---|
| Scheduler poll interval | 15s | Balance responsiveness vs DB load |
| Scheduler jobs per tick | 1000 (5 pages × 200) | Bounded work per ShedLock window |
| Retry poll interval | 5s | Fast retry dispatch for manual triggers |
| Retry batch size | 50 | Bounded work per tick |
| Reconciler interval | 30s | Lease = 60s; reconciler runs 2× per lease |
| Reconciler batch size | 50 | Per-run REQUIRES_NEW TX |
| Lease duration | 60s | > typical network RTT + GC pauses |
| Worker heartbeat interval | 30s | 3× timeout = 90s staleness detection |

---

## 4. Tuning Knobs

### 4.1 Scheduler (increase throughput)

| Property | Default | Increase For | Trade-off |
|---|---|---|---|
| `scheduler.poll-ms` | 15000 | Lower latency scheduling | More DB polls |
| `scheduler.retry-poller-ms` | 5000 | Faster retry dispatch | More DB polls |
| `scheduler.retry-batch-size` | 50 | Higher retry throughput | Longer TX, more contention |

### 4.2 Reconciler (faster recovery)

| Property | Default | Increase For | Trade-off |
|---|---|---|---|
| `scheduler.reconciler-ms` | 30000 | Faster leak detection | More DB load |
| `scheduler.reconciler-batch-size` | 50 | Larger backlog drain | More TXs per tick |

### 4.3 Workers (execution capacity)

| Property | Default | Increase For | Trade-off |
|---|---|---|---|
| `worker.max-concurrency` | 0 (unlimited) | Limit per-worker parallelism | Prevents overload |
| `worker.heartbeat.interval-ms` | 30000 | Faster liveness detection | More HTTP requests |

### 4.4 Database (writer throughput)

| Property | Default | Increase For | Trade-off |
|---|---|---|---|
| `spring.datasource.hikari.maximum-pool-size` | 10 | More concurrent DB sessions | More PG connections |
| `spring.datasource.hikari.minimum-idle` | 2 | Reduce connection latency | More idle connections |

---

## 5. Horizontal Scaling Strategies

### 5.1 Scheduler Scaling (Current: Active-Passive via ShedLock)

- **ShedLock** serializes pollers across instances (efficiency only).
- Correctness never depends on ShedLock — DB constraints are the authority.
- **Limit**: ~3–5 schedulers before ShedLock contention on `shedlock` table.
- **Future**: Shard jobs by `job_id % N` → each scheduler owns a partition.

### 5.2 Worker Scaling (Current: Independent)

- Workers are stateless; add/remove freely.
- Register via `POST /workers` (upsert by `workerName`).
- **Capacity-aware selection** respects `max_concurrency`.
- **Future**: AZ-aware scheduling, priority queues.

### 5.3 Database Scaling

| Tier | Topology | Scaling |
|---|---|---|
| Tier 1 (Dev) | Single PG (Docker) | N/A |
| Tier 2 (Prod Single) | Managed PG (RDS/Cloud SQL) | Vertical (instance class), read replicas for queries |
| Tier 3 (HA) | Patroni / Multi-AZ / Citus | Horizontal sharding, auto-failover |

---

## 6. Performance Targets (Hypotheses)

| Metric | Target | Measurement |
|---|---|---|
| Schedule → dispatch latency | < 5s | Cron poll (15s) + retry poll (5s) |
| Claim latency (p99) | < 200ms | `scheduler.claim.duration.seconds` |
| Dispatch → ack RTT | < 2s | Network + executor |
| Queue age (steady state) | < 30s | `scheduler.queue.oldest_due_age_seconds` |
| Lease recovery time | < 90s | Lease (60s) + reconciler (30s) |
| Scheduler failover | < 30s | ShedLock lease expiry |

---

## 7. Load Test Results (To Be Measured)

| Scenario | Configuration | Expected | Actual |
|---|---|---|---|
| 1k jobs, cron every 1min | 1 scheduler, 10 workers | 16 runs/s sustained | TBD |
| 10k jobs, cron every 5min | 3 schedulers, 20 workers | 33 runs/s sustained | TBD |
| Burst: 100 manual triggers | 1 scheduler, 5 workers | All dispatched < 5s | TBD |
| Worker crash (50% fleet) | 10 workers → 5 | Recovery < 90s | TBD |

**Hardware baseline** (for benchmark reports):
- Scheduler: 2 vCPU, 2GB RAM
- Worker: 2 vCPU, 2GB RAM
- PostgreSQL: 4 vCPU, 16GB RAM, SSD

---

## 8. Future Scaling Work (Not Implemented)

| Feature | Scope | Trigger |
|---|---|---|
| Job partitioning | Scheduler shards by `job_id % N` | >5 schedulers needed |
| Priority queues | Per-tenant/job priority with weighted fair queuing | Multi-tenant |
| Queue-based dispatch | Redis/RabbitMQ for decoupled dispatch | >100 runs/sec |
| Read replicas | Offload history queries to PG replicas | Dashboard latency |
| Citus / sharding | Horizontal PG sharding by `job_id` | >100k jobs |

---

*Updated 2026-10-18. Update with actual benchmark data when available.*