# Phase 2 Repository Reconciliation Report

Verified against the live repository on 2026-12-25.

## 1. Original repository state

- Branch: `release/flowops-deployment-ready`
- HEAD: `0bcab301c7a8353b92a82f896f1f0c5e9bacc701`
- Local branch matched `origin/release/flowops-deployment-ready`.
- Original worktree: 79 modified tracked files, 14 deleted tracked files,
  0 added tracked files, 256 untracked files, 0 staged files.
- V10-V17 migrations existed only as untracked files.
- The previous reports were stale: their counts did not match the live
  worktree.

## 2. Final repository state

- Branch and HEAD remained unchanged.
- No files were staged or committed.
- Final worktree: 81 modified tracked files, 14 deleted tracked files,
  0 added tracked files, 158 untracked files, 0 staged files.
- The two additional modified files are `.gitignore` and `.dockerignore`.
- The untracked count includes newly created Phase 2 documentation.
- 102 untracked entries were removed after inspection:
  - root generated `node_modules/` cache and empty root `package-lock.json`;
  - Maven/backend test logs;
  - frontend build/lint/test logs;
  - temporary test-output text files;
  - obsolete PowerShell test/compile/branch scripts;
  - secret-bearing/token-bearing test scripts.

## 3. File reconciliation

### Retained

- 79 pre-existing modified tracked source/test/frontend/Maven files.
- 14 deleted tracked documentation files, kept absent pending owner review.
- V10-V17 migrations and associated untracked Java/test/frontend files.
- Feature reports, deployment reports, and historical documentation.
- `documentation/PROJECT_INVENTORY.md` and
  `documentation/GIT_BRANCH_RECONCILIATION.md`, updated to live state.

### Removed

| Removed item | Justification |
|---|---|
| Root `node_modules/` | Generated cache only; no root `package.json` existed |
| Root `package-lock.json` | Empty generated lockfile with no root manifest |
| `test-promo.ps1`, `test-runs2.ps1`, `test-runs3.ps1`, `test-runs4.ps1`, `test-runid.ps1` | Obsolete scripts containing a reusable bearer token |
| `test-runs.ps1`, `compile.ps1`, `create_branch.ps1`, `frontend/run_vitest.ps1` | Obsolete development scripts with no active workflow reference |
| Backend/frontend test/build logs and temporary `test*.txt` files | Generated command output, not source or required documentation |

No unknown source file, migration, test, lockfile, or feature report was
removed.

## 4. Migration V1-V17 verification

Status: **PASS** for a fresh PostgreSQL 16 database.

An isolated disposable container was created with:

- PostgreSQL 16.15;
- database `flowops_phase2`;
- explicit test user `flowops_test`;
- no host volume;
- host port `55439`.

Results:

- `flyway:migrate`: successfully applied V1 through V17;
- `flyway:validate`: successfully validated 17 migrations;
- `flyway:info`: schema version 17, all versions Success;
- Hibernate context test: 1 test, 0 failures/errors/skips;
- application context started with Spring Boot 4.0.7;
- required tables existed;
- V17 indexes existed;
- job-run status check and occurrence-key unique constraint existed.

The migration files are sequential and uniquely versioned. V10-V17 are
untracked in Git but are required by current entities and were validated
from the live worktree.

## 5. V17 checksum evidence

Status: **UNVERIFIED** for the existing database history.

Fresh database evidence:

- Flyway history for V17: checksum `-504217556`;
- description: `execution history monitoring`;
- V17 state: Success.

This matches the checksum stated in prior reports. It does **not** prove that
the existing Compose database history was changed correctly. The existing
Compose database was not started because it may have a persistent volume and
the task forbids modifying or recreating existing database data.

Prior reports state that `flyway_schema_history` was updated directly for
V17. That evidence is insufficient for independent verification. No
`flyway repair`, direct history SQL, migration rewrite, or migration history
change was performed in Phase 2.

## 6. Database integrity findings

Status: **PARTIAL**

Verified:

- V1-V17 fresh migration success;
- entity/schema validation against PostgreSQL 16;
- required indexes and constraints;
- `next_retry_at` exists in V16, `JobAttempt`, DTOs, and retry scheduling;
- `JobRun.nextAttemptAt` is persisted and consumed by `RetryPoller`;
- `LeaseReconciler` uses a short `REQUIRES_NEW` transaction per run;
- `JobRunService.recordAttemptResult` is transactional and row-locks;
- `RunOpsService.retryRun` is transactional and row-locks.

Gap:

- `RunOpsService.triggerManual` is intentionally non-transactional for
  idempotency-race handling, but it calls `AuditService` after
  `saveAndFlush`. The run insert and audit insert are separate transactions.
- `RunOpsService.rerun` calls `triggerManual` and audits separately.
- Therefore, the documented same-transaction audit contract is not upheld
  for manual trigger/rerun. A run can survive if audit persistence fails.

The smallest safe correction requires a transaction boundary that preserves
the idempotency-race rollback behavior. It should be designed and tested
before changing production code.

## 7. Backend test results

Status: **PASS**

Command: `mvn clean test`

- Tests: 418
- Failures: 0
- Errors: 0
- Skipped: 19
- Build: SUCCESS

Command: `mvn package -DskipTests`

- Build: SUCCESS

The Docker-dependent context test is gated by Docker availability. It ran
against the isolated PostgreSQL database and passed. It is not skipped in
that environment.

## 8. Frontend test results

Status: **PASS** with dependency reproducibility caveat.

Command: `npm test -- --run`

- Test files: 18 passed
- Tests: 89 passed
- Failures: 0
- Errors: 0

The slow `RunsPage` interaction test was stabilized with an explicit
10-second timeout. The test still verifies the same behavior.

Command: `npm run build`

- Build: SUCCESS

Command: `npm run lint`

- Exit: 0
- Warnings only

`npm ci` was attempted twice but Windows denied unlinking the generated
Rolldown native file with `EPERM`. The dependency tree was restored with
`npm install --force --no-package-lock`; lockfile-exact clean-install
reproducibility remains UNVERIFIED.

## 9. Documentation changes

Status: **PARTIAL**

Created:

- `DOCUMENTATION_INDEX.md`
- `DOCUMENTATION_AUDIT_REPORT.md`
- `IMPLEMENTATION_STATUS.md`
- `PHASE_2_REPOSITORY_RECONCILIATION_REPORT.md`

Updated:

- `PROJECT_INVENTORY.md`
- `GIT_BRANCH_RECONCILIATION.md`
- `api.md` broken security-reference path

The canonical documentation location is `documentation/`. Historical
`documentation/api.md (current contract source; no OpenAPI artifact)` was not restored because its committed content is an older
Phase 7 contract and current `documentation/api.md` is the newer contract
source. Missing Feature 9, Feature 7 implementation, and Feature 8
implementation reports are documented as missing rather than fabricated.

## 10. Remaining technical debt

- Audit transaction gap for manual trigger/rerun.
- Existing database V17 history is unverified.
- `npm ci` clean-install reproducibility is blocked by a Windows file-lock
  permission issue.
- Full Docker image build and full Compose stack startup remain unverified.
- The old `documentation/api.md (current contract source; no OpenAPI artifact)` contract is deleted and no Boot-4-compatible
  generated OpenAPI artifact exists.
- Historical deployment reports contain claims that cannot be independently
  reproduced from the current worktree.
- Feature 9, Feature 7 implementation, and Feature 8 implementation reports
  are missing.

## 11. Security concerns

- Secret-bearing/token-bearing PowerShell scripts were removed.
- `.env` remains excluded by `.gitignore`.
- `.env.example` contains placeholders only.
- Test scripts contained a reusable bearer token and hardcoded default admin
  credentials. The token-bearing scripts were removed.
- `.gitignore` and `.dockerignore` now exclude generated dependencies,
  build output, logs, cache, and local secrets.
- `frontend/.dockerignore` was added.
- No secret was committed or staged.

## 12. Git branch synchronization

- Current branch: `release/flowops-deployment-ready`
- Current HEAD: `0bcab301c7a8353b92a82f896f1f0c5e9bacc701`
- Local and origin release branch matched.
- `master` is ahead of `origin/master` by 3 commits.
- `deployment-readiness-20261225` is an ancestor of the release branch.
- No branch merge, push, force-push, rebase, or commit was performed.

## 13. Exact remaining release blockers

| Blocker | Status |
|---|---|
| Existing database V17 history cannot be independently verified | UNVERIFIED |
| Manual-trigger/rerun audit is not same-transaction | FAIL |
| Clean `npm ci` reproducibility on Windows | UNVERIFIED |
| Full Docker image build and Compose stack startup | UNVERIFIED |
| Boot-4-compatible OpenAPI artifact | UNVERIFIED |
| 79 pre-existing modified tracked files remain uncommitted | PARTIAL |
| 14 deleted tracked documentation files remain unresolved | PARTIAL |
| Missing Feature 9 / Feature 7 implementation / Feature 8 implementation reports | PARTIAL |

This phase is complete as a reconciliation report. It does not authorize a
commit, push, merge, production deployment, or database history modification.

