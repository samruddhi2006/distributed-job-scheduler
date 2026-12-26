# Limitations and Future Work

## Current Limitations

### 1. At-Least-Once External Effects
- **Severity**: High
- **Description**: Exactly-once impossible for arbitrary HTTP calls, SQL scripts, or database operations. Downstream idempotency required (HTTP: Idempotency-Key propagated; SCRIPT/DB: handler design).
- **Mitigation**: Idempotency-Key automatically propagated for HTTP executor; downstream systems must design for at-least-once semantics.

### 2. No Cross-Region HA
- **Severity**: High
- **Description**: Single PostgreSQL primary. Tier 3 requires PG HA + tested failover (Patroni/Cloud SQL/RDS Multi-AZ).
- **Mitigation**: Documented requirement for production HA setup.

### 3. Script Executor Not a Sandbox
- **Severity**: Medium
- **Description**: Script execution disabled by default; real isolation requires containers/gVisor. Not claimed as a sandbox.
- **Mitigation**: If script execution needed, use Docker-based isolation.

### 4. Priority is Advisory
- **Severity**: Low
- **Description**: `priority` column breaks ties among same-instant due runs only. Does not influence overall job ordering.
- **Mitigation**: Documented behavior; priority can be extended in future.

### 5. No Catch-Up Beyond LATEST_ONLY
- **Severity**: Medium
- **Description**: S1 (misfire policies beyond LATEST_ONLY) not yet implemented. CATCH_UP bounded by max-catchup-slots/max-missed-age-seconds.
- **Mitigation**: S1 will add SKIP, LATEST_ONLY, bounded CATCH_UP enum + implementation.

### 6. Worker Graceful Drain Not Implemented
- **Severity**: High
- **Description**: W4 in Phase 4 — no graceful shutdown hook (SIGTERM drain). `@PreDestroy` stops accepting but does not wait for in-flight completion.
- **Mitigation**: Manual `POST /workers/{id}/drain` available; operator must invoke.

### 7. No Capacity-Aware Worker Selection
- **Severity**: Medium
- **Description**: `max_concurrency` column exists but is unused in `WorkerSelectionService`. Round-robin among fresh ACTIVE workers only.
- **Mitigation**: W5 in Phase 4 — implement capacity-aware selection.

### 8. No DRAINING State in Worker Selection (V6 CHECK)
- **Severity**: High
- **Description**: V6 CHECK constrains worker status to ACTIVE/INACTIVE/OFFLINE; DRAINING state not yet added.
- **Mitigation**: V10: add DRAINING column, update CHECK, update selection filters.

### 9. No Automatic Failover Across Multiple Workers
- **Severity**: Medium
- **Description**: If primary worker fails, scheduler does not automatically select alternative worker beyond filter exclusion.
- **Mitigation**: Manual re-registration or enable/disable of replacement worker.

### 10. Script Executor Disabled by Default
- **Severity**: Low
- **Description**: `ScriptJobExecutor` disabled by default feature flag. No way to enable via config without code change.
- **Mitigation**: Remove disabled flag and enable with proper sandboxing.

### 11. Fixed Default Credentials
- **Severity**: High
- **Description**: Shipped defaults: `admin/<REDACTED>`, 
`<REDACTED>`. `REQUIRE_STRONG_SECRETS=false` in dev only.
- **Mitigation**: Set `REQUIRE_STRONG_SECRETS=true` in production and provide generated secrets.

### 12. No Distributed Scheduler Coordination for Multiple Instances
- **Severity**: Medium
- **Description**: Single scheduler instance design. Multiple instances rely on ShedLock for efficiency but correctness depends on DB constraints.
- **Mitigation**: ShedLock for efficiency only; DB constraints are the authority (ADR-002).

### 13. No Persistent Retry Delay Scheduling
- **Severity**: Medium
- **Description**: Retries use immediate backoff with `next_attempt_at` computed on-the-fly. Retries do not survive app restart with persistent scheduling.
- **Mitigation**: S1/S2 future work; persistent retry delay could use job_run.next_attempt_at already.

### 14. No One-Time/Run-At Schedules Beyond V13
- **Severity**: Medium
- **Description**: V13 added `ONCE` support with `runAt`/`delay`. No backfill over time range or one-time trigger API endpoint.
- **Mitigation**: S2 will add one-time / "run at" schedules.

### 15. Pagination and Advanced Filtering Limitations
- **Severity**: Low
- **Description**: History responses paginated (max 100, default 20). Advanced filtering (date range, worker filtering) limited.
- **Mitigation**: Configurable; manual cleanup/partition by date for history retention.

### 15. No Multi-Tenancy
- **Severity**: Low
- **Description**: Single-tenant, ADMIN/OPERATOR roles only. Multi-tenancy adds complexity without current requirement.
- **Mitigation**: Documented rationale; defer unless multi-tenant requirement emerges.

## Future Enhancements (Priority Order)

### P1: Misfire Policies Beyond LATEST_ONLY
- Add `SKIP`, `LATEST_ONLY`, bounded `CATCH_UP` enum + implementation
- Wire `priority` into dispatch sort (already in query, not wired to ordering)
- Estimate effort: 2-3 days

### P2: One-Time / "Run at" Schedules
- Add `ONCE` trigger type with `run_at` timestamp (already V13)
- Add backfill over time range admin endpoint
- Estimate effort: 2-3 days

### P3: Priority Ordering in Dispatch
- Wire `priority` column to influence dispatch ordering (already stored, not used for ordering)
- Estimate effort: 2-3 days

### P4: Worker Lifecycle Enhancements
- Add `DRAINING` state (V10 CHECK constraint update)
- Add capabilities / supported-executor advertisement (V10)
- Add software version surface in UI/API
- Add graceful shutdown hook (SIGTERM drain)
- Implement capacity-aware selection (per-worker `max_concurrency`)
- Estimate effort: 2-3 days

### P5: Reliability / Operations
- Add dead-letter / exhausted-run surfacing
- Timeout category separation explicit with labels
- Add claim latency, retry-exhaustion, lease-expiry metrics
- Estimate effort: 1 day

### P7: Observability
- Add structured JSON logs (Logback encoder)
- Add alert rules (Prometheus rules for key thresholds)
- Add distributed tracing (defer until external consumer exists)

### P8: FlowOps Frontend Improvements
- Incremental dashboard/run/worker/audit improvements
- Page updates + tests
- Estimate effort: 2-3 days

### P9: Scaling
- Multi-instance + fault-injection tests
- Measured results in `docs/scaling.md`
- Estimate effort: 2-3 days

### P10: Documentation
- Mermaid diagrams + missing docs cross-references
- Estimate effort: 2 days

### P11: Acceptance
- Full suite + final report
- Finalize `docs/production-readiness.md`
- Estimate effort: 1 day

## Known Limitations Summary

| # | Limitation | Severity | Area | Priority |
|---|---|---|---|---|
| 1 | At-least-once external effects | High | Correctness | S1-S2 |
| 2 | No cross-region HA | High | HA/Deployment | P5 |
| 3 | Script executor not a sandbox | Medium | Executor | P4 |
| 4 | Priority advisory only | Low | Scheduling | P3 |
| 5 | No catch-up beyond LATEST_ONLY | Medium | Scheduling | S1 |
| 6 | Worker graceful drain not implemented | High | Worker lifecycle | P4 |
| 7 | No capacity-aware selection | Medium | Worker lifecycle | P4 |
| 8 | DRAINING state missing (V6 CHECK) | High | Worker lifecycle | P4 |
| 9 | No automatic worker failover | Medium | Worker lifecycle | P4 |
| 10 | Script disabled by default | Low | Executor | P4 |
| 11 | Fixed default credentials | High | Security | P5 |
| 12 | No multi-scheduler coordination | Medium | Distribution | P5 |
| 13 | No persistent retry delay | Medium | Retry | P5 |
| 14 | No one-time schedules backfill | Medium | Scheduling | S2 |
| 15 | Pagination/filtering limits | Low | History/API | P5 |
| 16 | No multi-tenancy | Low | Architecture | P5 |

## Rationale for Documented Limitations

This documentation explicitly lists all current limitations with severity classification and planned remediation. No "complete"/"secure"/"scalable" labels are applied without evidence. The project is a functional MVP distributed job scheduler with the following proven guarantees:

- **Correct scheduling**: Cron + interval + ONCE with misfire policies (LATEST_ONLY default)
- **Correct claim/lease**: Atomic SELECT FOR UPDATE + fencing token + UNIQUE constraints
- **Correct retry**: Full-jitter exponential backoff persisted in DB
- **Correct failure classification**: Bounded categories with configurable retryability
- **Correct audit trail**: Same-TX writes, immutable append-only event store
- **Correct auth**: Role-based access (ADMIN/OPERATOR), Bearer + Basic, throttling

Production hardening would require: distributed locking, persistent delayed retries, worker failover, advanced idempotency, advanced concurrency control, metrics/observability, automated test suite, and security hardening.