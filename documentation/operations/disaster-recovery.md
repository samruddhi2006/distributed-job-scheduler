# Disaster Recovery

> Backup, restore, and recovery procedures for the Distributed Job Scheduler.

---

## 1. Backup Strategy

### 1.1 What to Back Up

| Component | Method | Frequency | Retention |
|---|---|---|---|
| PostgreSQL database | `pg_dump` / PITR (Point-in-Time Recovery) | Daily + WAL archiving | 30 days (daily), 1 year (monthly) |
| Application config | Git (`.env.example`, `docker-compose.yml`, `application.yaml`) | On change | Forever |
| Secrets | External secret manager (Vault, AWS Secrets Manager) | On rotation | Forever |

### 1.2 PostgreSQL Backup (Tier 2/3)

**Managed PG (RDS, Cloud SQL, Azure Database)**:
- Enable automated backups + PITR (7–35 days retention).
- Enable cross-region replication for DR.
- Test restore monthly.

**Self-Hosted PG (Patroni, bare metal)**:
```bash
# Daily base backup + WAL archiving
pg_basebackup -D /backup/base -Ft -z -P -U replicator
# WAL archive command in postgresql.conf:
# archive_command = 'cp %p /backup/wal/%f'
```

**Docker Compose (Tier 1/Dev)**:
```bash
docker compose exec postgres pg_dump -U postgres job_scheduler > backup_$(date +%F).sql
```

---

## 2. Restore Procedures

### 2.1 Full Database Restore (PITR)

**Managed PG**:
1. Stop scheduler/worker deployments (scale to 0).
2. Initiate point-in-time restore to new instance (target timestamp).
3. Update `DB_URL` to new instance.
4. Run Flyway `validate` (should pass — additive migrations only).
5. Restart scheduler/worker.

**Self-Hosted PG**:
```bash
# 1. Stop application
# 2. Restore base backup
pg_ctl stop -D /var/lib/postgresql/data
rm -rf /var/lib/postgresql/data/*
tar -xzf /backup/base_20261018.tar.gz -C /var/lib/postgresql/data/
# 3. Create recovery.signal + restore_command
echo "restore_command = 'cp /backup/wal/%f %p'" > /var/lib/postgresql/data/recovery.signal
# 4. Start PG (recovers to target time)
pg_ctl start -D /var/lib/postgresql/data/
# 5. Update DB_URL, restart app
```

### 2.2 Schema-Only Restore (Flyway Baseline)

If data is lost but schema must be recreated:

```bash
# 1. Create empty database
createdb job_scheduler
# 2. Baseline Flyway at current version
flyway baseline -baselineVersion=12 -url=jdbc:postgresql://.../job_scheduler
# 3. Validate
flyway validate
# 4. Data is gone — re-create jobs manually or from export
```

---

## 3. Recovery Scenarios

### 3.1 Scheduler Instance Failure

**Detection**: `/actuator/health` failing, scheduler pods not ready.
**Recovery**:
1. K8s/Compose restarts pod automatically (liveness probe).
2. On boot: Flyway validates schema, ShedLock acquires lock, polls resume.
3. No data loss — all state in PostgreSQL.
**RTO**: < 30s (container restart).
**RPO**: 0 (synchronous DB).

### 3.2 Worker Instance Failure

**Detection**: Heartbeat staleness → `INACTIVE` (90s), lease expiry → reconciler (30s).
**Recovery**:
1. In-flight RUNNING runs → lease expires → reconciler requeues.
2. Worker pod restarts → re-registers (upsert by `workerName`) → ACTIVE.
3. No manual intervention needed.
**RTO**: < 120s (lease 60s + reconciler 30s + re-reg).
**RPO**: 0 (state in DB).

### 3.3 PostgreSQL Primary Failure

**Tier 2 (Single Primary)**:
- **Detection**: Health check fails, connections error.
- **Recovery**: Promote standby (manual or automated) → update `DB_URL` → restart app.
- **RTO**: 2–10 min (depends on failover automation).
- **RPO**: 0 (synchronous replication) or < 1s (async).

**Tier 3 (HA Patroni/Multi-AZ)**:
- **Detection**: Patroni elects new leader automatically.
- **Recovery**: Application retries with new leader (HikariCP auto-reconnect).
- **RTO**: < 30s.
- **RPO**: 0 (synchronous replication).

### 3.4 Data Corruption / Bad Migration

**Detection**: Flyway `validate` fails, constraint violations, app errors.
**Recovery**:
1. Stop application.
2. Restore from last good backup (PITR to before corruption).
3. If migration caused issue: `flyway repair` (metadata only) + manual data fix.
4. Validate, restart.
**RTO**: 15–60 min.
**RPO**: Depends on backup frequency (daily = up to 24h data loss).

### 3.5 Accidental Job/Run Deletion

**Detection**: Operator reports missing job/run.
**Recovery**:
- Jobs: Cannot delete if history exists (FK constraint). If paused → resume.
- Runs: Soft delete not implemented. Restore from backup if critical.
- Audit trail (`audit_events`) shows who deleted what and when.

---

## 4. Runbook: PostgreSQL Outage

```
1. DETECT
   - Alert: scheduler_queue_oldest_due_age_seconds > 900
   - Logs: "HikariPool - Connection is not available"
   - Health: /actuator/health DOWN

2. DIAGNOSE
   - Check PG process: `systemctl status postgresql` / `docker ps`
   - Check disk: `df -h /var/lib/postgresql`
   - Check connections: `SELECT count(*) FROM pg_stat_activity;`
   - Check replication lag (if HA): `SELECT * FROM pg_stat_replication;`

3. REMEDIATE
   a) If PG down: restart service / failover to standby
   b) If disk full: purge old WAL / expand volume
   c) If connection exhaustion: increase pool / kill idle sessions
   d) If corruption: restore from PITR

4. VERIFY
   - /actuator/health UP
   - Scheduler polls resume (logs show "Scheduler started...")
   - Queue age decreases
   - No duplicate runs (check audit_events for job.create/run.trigger)

5. ESCALATE
   - If RTO > 15 min: page on-call DBA
   - If data loss suspected: engage security/privacy team
```

---

## 5. Runbook: Stuck Run / Lease

```
1. DETECT
   - Dashboard: Run stuck RUNNING > 2 min
   - Metric: scheduler_queue_oldest_due_age_seconds rising
   - Logs: "Lease reconciliation failed for run X"

2. DIAGNOSE
   - GET /runs/{id}/attempts — check for TIMED_OUT attempts
   - GET /workers/{ownerWorkerId} — check heartbeat, status
   - Logs: search for runId + "claim" / "dispatch" / "ack"

3. REMEDIATE
   a) If worker down: wait for reconciler (auto-recovers in ~90s)
   b) If worker alive but stalled: POST /runs/{id}/cancel (converges to CANCELLED)
   c) If ambiguous ack (fencing): wait for reconciler (inserts TIMED_OUT, requeues)
   d) NEVER manually UPDATE job_run status — breaks invariants

4. VERIFY
   - Run reaches terminal state (SUCCEEDED/FAILED/EXHAUSTED/CANCELLED)
   - No duplicate SUCCEEDED attempts for same run
   - Queue age returns to baseline
```

---

## 6. Runbook: Retry Storm

```
1. DETECT
   - Alert: rate(scheduler_attempts_outcome_failed[5m]) > 5
   - Dashboard: Failure rate spike, queue growing

2. DIAGNOSE
   - GET /runs?status=FAILED — identify failing job(s)
   - GET /runs/{id}/attempts — check error pattern
   - Check downstream: API endpoint, DB, script target

3. REMEDIATE
   a) PATCH /jobs/{id}/pause — stops new slots immediately
   b) Fix downstream (deploy hotfix, restart target service)
   c) For each stuck run: POST /runs/{id}/retry (or rerun)
   d) PATCH /jobs/{id}/resume — normal scheduling resumes

4. VERIFY
   - Failure rate returns to baseline
   - Queue depth stabilizes
   - No new FAILED runs for fixed job
```

---

## 7. RTO / RPO Targets

| Scenario | RTO (Recovery Time) | RPO (Recovery Point) |
|---|---|---|
| Scheduler pod crash | < 30s | 0 |
| Worker pod crash | < 120s | 0 |
| PostgreSQL primary (Tier 2) | 2–10 min | 0 (sync) / < 1s (async) |
| PostgreSQL primary (Tier 3) | < 30s | 0 |
| Full region loss (Tier 3) | < 1h | < 1s (cross-region sync) |
| Accidental data deletion | 15–60 min | Up to last backup (daily) |
| Bad migration deploy | 15–60 min | 0 (rollback code) |

---

## 8. Backup Validation Checklist (Monthly)

- [ ] `pg_dump` completes without error
- [ ] Restore to test DB succeeds (`pg_restore` or PITR)
- [ ] Flyway `validate` passes on restored DB
- [ ] Critical jobs can be triggered manually
- [ ] Audit trail intact (recent `audit_events` readable)
- [ ] Secrets rotation procedure tested (worker token, admin password)

---

*Updated 2026-10-18. See `operations.md` for daily runbooks and `scaling.md` for Tier 3 topology.*