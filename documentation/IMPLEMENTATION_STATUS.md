# FlowOps Implementation Status

This status uses direct source/test evidence from the live repository.
Historical reports are not treated as proof by themselves.

## Verified status

| Area | Status | Evidence |
|---|---|---|
| Java 17 / Spring Boot 4.0.7 | PASS | `pom.xml`; backend package/test validation |
| PostgreSQL 16 migrations V1-V17 | PASS | Fresh PostgreSQL 16 container; Flyway migrate/validate/info through V17 |
| Hibernate schema validation | PASS | Spring context test against isolated PostgreSQL 16 database |
| Backend unit/controller tests | PASS | `mvn clean test`: 418 tests, 0 failures, 0 errors, 19 skipped |
| Backend package | PASS | `mvn package -DskipTests` |
| Frontend Vitest | PASS | 18 files, 89 tests passed |
| Frontend production build | PASS | `npm run build` |
| Frontend lint | PARTIAL | `npm run lint` passed with warnings only |
| Docker Compose syntax | PASS | `docker compose config --quiet` |
| Frontend dependency lock reproducibility | UNVERIFIED | `npm ci` failed because Windows denied unlinking a locked generated native file; dependency tree was restored with `npm install --force --no-package-lock` |
| Existing database V17 history | UNVERIFIED | The existing Compose database was not started; prior reports are insufficient to prove the historical checksum change |

## Persistence and transaction findings

- `next_retry_at` exists in V16, `JobAttempt`, DTOs, and retry scheduling.
- Persistent retry scheduling is implemented through `JobRun.nextAttemptAt`
  and `RetryPoller`.
- `LeaseReconciler` uses a short `REQUIRES_NEW` transaction per run.
- `JobRunService.recordAttemptResult` is transactional and row-locks the run.
- `RunOpsService.retryRun` is transactional and row-locks the run.
- `RunOpsService.triggerManual` is deliberately non-transactional to
  preserve idempotency-race rollback behavior.
- Audit gap: `triggerManual` saves the run and then calls `AuditService`
  without an outer transaction. The run can survive if audit persistence
  fails. This conflicts with the documented same-transaction audit contract.
- `rerun` calls `triggerManual` and then audits separately, so it has the
  same gap.

## Feature-report gaps

No report has been fabricated for missing Feature 9, Feature 7
implementation, or Feature 8 implementation content.
