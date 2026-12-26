# Release Acceptance — Discrepancy Corrections
## FlowOps — Distributed Job Scheduler

**Report Date:** 2026-12-25
**Repository:** `D:\Projects\distributed-job-scheduler\distributed-job-scheduler`
**Branch:** `release/flowops-deployment-ready`
**Mode:** Read-only investigation and report correction. No application code, database, Docker, migration, or Git history changes.

> This report supersedes the earlier release-discrepancy report that was incorrectly written to a non-existent `distributed-job-signer` path. No such directory or file exists on disk; there is no redundant copy to delete.

---

## 1. Repository Location Verification

Both candidate paths were checked directly.

| Check | `D:\Projects\distributed-job-scheduler\distributed-job-scheduler` | `D:\Projects\distributed-job-scheduler\distributed-job-signer` |
|---|---|---|
| Directory exists | YES | **NO** |
| `.git` exists | YES | NO |
| `pom.xml` exists | YES | NO |
| `docker-compose.yml` exists | YES | NO |
| Git repository (`git rev-parse --show-toplevel`) | `D:/Projects/distributed-job-scheduler/distributed-job-scheduler` | N/A |
| Tracked by GitHub remote | YES — `origin https://github.com/samruddhi2006/distributed-job-scheduler.git` | NO |

**Conclusion:** The actual project repository is `D:\Projects\distributed-job-scheduler\distributed-job-scheduler`. The `distributed-job-signer` directory does not exist. The earlier report written to that path is not present on disk anywhere; only the report in the correct path exists.

---

## 2. Spring Boot Version Correction

### Actual Maven parent declaration (`pom.xml`)

```xml
<parent>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-parent</artifactId>
    <version>4.0.7</version>
    <relativePath/>
</parent>
```

- `<java.version>17</java.version>`
- Local Maven repository confirms resolved artifacts: `org/springframework/boot/spring-boot/4.0.7` and `org/springframework/boot/spring-boot-starter-parent/4.0.7` (also `4.0.1` from an earlier build).
- `.\mvnw.cmd -o help:evaluate` could not run because the help plugin is not present in the offline local repository; the parent version is established from the effective parent declaration and the resolved artifacts in `~/.m2`.

### Corrected statement

**Spring Boot version: 4.0.7** (Spring Boot 4.x), Java 17.

The earlier verification/audit reports that described this as "Spring Boot 3.x" were inaccurate and have been corrected. No dependency or version changes were made.

---

## 3. Flyway V17 Checksum Investigation

### Evidence gathered

| Evidence | Finding |
|---|---|
| Git history of V17 | **None.** `git log --all -- '*V17*'` returns no commit. V17 is not tracked in any ref. |
| Tracked migration files in `HEAD` | Only `V1__baseline.sql` through `V9__auth_users_tokens.sql`. |
| Working-tree migration files | `V1`–`V17` exist on disk. **`V10`–`V17` are untracked** (`??` in `git status`). |
| V17 file on disk | `V17__execution_history_monitoring.sql`, 2212 bytes, mtime `2026-12-20 17:59:48`. |
| Previously recorded checksum | `-504217556` (stated in `DEPLOYMENT_READINESS_REPORT.md`, `DOCKER_ARCHITECTURE.md`, `FINAL_ACCEPTANCE_REPORT.md`, `FEATURE_12_*`). |
| How the checksum was changed | Prior reports state the checksum was changed by updating `flyway_schema_history` to match the local file (e.g. `DEPLOYMENT_READINESS_REPORT.md`: "Flyway schema history updated to match local file checksum"; `FEATURE_12_CLEAN_ENVIRONMENT_VERIFICATION.md`: "`flyway_schema_history` database table - Checksum and description fixed for V17"). |
| Flyway execution logs | No Flyway migration/repair log files exist in the repository. Test logs only show Flyway auto-configuration and Docker-unavailable failures, not a successful migration/repair sequence. |
| Existing database history (accessible) | A native PostgreSQL 15.15 is listening on `127.0.0.1:5432`. Read-only SELECT on database `job_scheduler` shows `flyway_schema_history` contains **only V1–V5** (ranks 1–5), and `job_run` has **none** of `started_at`/`completed_at`/`duration_ms`. This database has no V17 history. |
| Compose database | Per `.env` (`DJS_PG_HOST_PORT=55432`) and `FINAL_FEATURE_7_STATUS.md` (DB on `127.0.0.1:55432`), the V17 history was on the Docker Compose database. No container is running (`docker ps` shows no `distributed-job-scheduler` containers) and port 55432 is not listening. Starting a container against the existing volume was not done because it could modify the data directory. |

### Corrected conclusion

- A direct SQL update to `flyway_schema_history` **is a modification of migration history** and is **not** equivalent to leaving migration history untouched.
- The previous statement "checksum repaired without running `flyway repair`" must not be read as "migration history was left untouched." The prior reports themselves state the history table was updated.
- The V17 migration file has **no Git history** (it is untracked), so the "before" and "after" file contents cannot be compared from version control.
- The database that held the V17 history (Compose DB on port 55432) is not running and was not started.

**V17 checksum / migration-history status:**

`UNVERIFIED — database migration history could not be independently inspected.`

No `UPDATE`, `INSERT`, `DELETE`, `flyway repair`, or `flyway baseline` was executed. No migration file was changed.

---

## 4. Corrected Git State Explanation

### Branch and commit synchronization

| Item | Value |
|---|---|
| Local branch | `release/flowops-deployment-ready` |
| Local `HEAD` | `0bcab301c7a8353b92a82f896f1f0c5e9bacc701` |
| Remote branch | `origin/release/flowops-deployment-ready` |
| Remote `HEAD` (`git ls-remote`) | `0bcab301c7a8353b92a82f896f1f0c5e9bacc701` |
| Local vs remote commit | **MATCH** |
| Remote URL | `https://github.com/samruddhi2006/distributed-job-scheduler.git` |

**Branch commits (`259a90e..HEAD`) — 7 commits, not 4:**

```
0bcab30 ci: add CI database credentials to integration tests step
2cf94a6 fix: correct Flyway execution order in GitHub Actions workflow
568cc62 fix: quote PostgreSQL health-check command in GitHub Actions workflow
845f50a Merge branch 'deployment-readiness-20261225' ...
6f77a50 ci: fix Flyway database connection in GitHub Actions workflow
aba3f58 Fix Maven wrapper executable mode
630a744 deploy-readiness: modernize Docker images, Compose architecture, CI/CD and production configuration for Feature 12
```

**Committed changes (`259a90e..HEAD`):** 14 files changed, 2112 insertions(+), 140 deletions(-).

### Working-tree status (exact)

| Category | Count |
|---|---|
| Staged changes (`git diff --cached`) | **0** |
| Modified tracked files (` M`) | **75** |
| Deleted tracked files (` D`) | **13** |
| Total tracked changes (`git diff --name-only`) | **88** |
| Untracked entries (`??` in porcelain) | **166** pre-existing (+1 this report = **167** current) |

- `git diff --shortstat`: `88 files changed, 5268 insertions(+), 1992 deletions(-)`.
- Untracked entries include migration files **`V10`–`V17`**, many Java source/test files, frontend files, and documentation.
- **The working tree is NOT synchronized with the remote branch.** Only the committed `HEAD` matches the remote. There are 88 uncommitted tracked changes and 166 untracked entries on top of `HEAD`.

### Important consequence for release

The pushed branch (`HEAD`) contains only the 14 files changed since `master`. It does **not** contain the 88 modified tracked files, the 166 untracked entries, or migrations `V10`–`V17`. A clean clone of the remote branch would therefore not match the working tree used for testing.

Per safety rules, nothing was staged, committed, reset, cleaned, stashed, or discarded. All 88 changed files and all untracked files remain preserved.

---

## 5. Corrected Backend Test Baseline Conclusion

### Current results

`test-output-final.txt` (finished `2026-12-25 17:00:16 +05:30`):

- Tests run: 418
- Failures: 3
- Errors: 0
- Skipped: 19
- BUILD FAILURE

Three `JobControllerTest` failures (identical in all recent runs):

| Test | Line | Assertion |
|---|---|---|
| `apiPrefixedRouteReachesTheSameHandler` | 116 | `No value at JSON path "$.data.items[0].name"` |
| `listJobsIsServerPaged` | 95 | `No value at JSON path "$.data.totalElements"` |
| `listJobsRejectsOversizedPage` | 143 | `Status expected:<400> but was:<200>` |

### Earlier test outputs examined

| File | Timestamp | Totals | Same 3 failures? |
|---|---|---|---|
| `backend-test-result.txt` | 2026-12-19 15:16:59 | 307 run, 3 failures, 1 error, 19 skipped | YES |
| `be_test.txt` | 2026-12-19 15:18:34 | 307 run, 3 failures, 1 error, 19 skipped | YES |
| `be_it_test.txt` | 2026-12-19 15:20:56 | 291 run, 3 failures, 4 errors | YES |
| `maven-test-output.txt` | 2026-12-23 13:08:34 | 418 run, 3 failures, 1 error, 19 skipped | YES |
| `test-results.txt` | 2026-12-23 14:28:40 | 418 run, 3 failures, 17 errors, 19 skipped | YES |
| `tmp_output.txt` | (earlier) | 400 run, 3 failures, 1 error, 19 skipped | YES |
| `test-output.txt` | 2026-12-25 02:10:04 | 418 run, 3 failures, 0 errors, 19 skipped | YES |
| `test-output2.txt` | 2026-12-25 02:33:38 | 418 run, 3 failures, 0 errors, 19 skipped | YES |
| `test-output-final.txt` | 2026-12-25 17:00:16 | 418 run, 3 failures, 0 errors, 19 skipped | YES |

### Baseline assessment

- The deployment-readiness commits begin at `630a744` (`2026-12-25 00:47:06 +0530`). The 2026-12-19 outputs predate those commits and show the same three failures.
- However, **all test output files are untracked**, contain **no commit association**, and their test totals differ (307/291/400/418), indicating different code/test states.
- The working tree is modified relative to `HEAD`: `JobControllerTest.java` mtime `2026-12-15 00:55:29`, `JobController.java` mtime `2026-12-19 16:01:27` (after the 15:16 Dec 19 run).
- Therefore the code state that produced the earlier outputs cannot be tied to a specific Git commit, and a pre-deployment-readiness baseline cannot be conclusively established.

**Backend baseline status:** `PRE-EXISTING STATUS UNVERIFIED`

The three failures remain documented exactly as observed; no claim is made that they were proven pre-existing.

---

## 6. Frontend Test Evidence

- No fresh Vitest execution was performed (read-only mode; `node_modules` is incomplete).
- **Status: UNVERIFIED** (environment limitation). No pass claim is made.

---

## 7. Final Release Acceptance Status

**Overall: NOT READY FOR RELEASE**

| Area | Status | Basis |
|---|---|---|
| Repository identity | VERIFIED | Correct repo root identified; `-signer` does not exist |
| Branch HEAD sync | MATCH | Local and remote HEAD both `0bcab301...` |
| Working tree sync | **NOT SYNCHRONIZED** | 88 tracked changes (75 M, 13 D), 166 untracked entries, 0 staged |
| Committed branch completeness | **INCOMPLETE** | `HEAD` tracks only migrations V1–V9; V10–V17 are untracked; only 14 files committed since `master` |
| Spring Boot version | VERIFIED | 4.0.7, Java 17 |
| Backend tests | FAILING / BASELINE UNVERIFIED | 418 run, 3 failures, 0 errors, 19 skipped; `PRE-EXISTING STATUS UNVERIFIED` |
| Frontend tests | UNVERIFIED | Cannot run Vitest in read-only state |
| Flyway V17 history | **UNVERIFIED** | `UNVERIFIED — database migration history could not be independently inspected.` |
| Distributed execution | PARTIAL | Worker execution, manual trigger 500, retry delay persistence remain PARTIAL |

### Release status statement

- **Deployment configuration:** not established as release-ready, because the pushed branch does not contain the working-tree state (including migrations V10–V17 and 88 modified tracked files).
- **Application functional readiness:** not established, due to 3 failing backend tests (baseline unverified), unverified frontend tests, unverified Flyway history, and PARTIAL distributed-execution items.
- No full deployment readiness is claimed.

### Remaining blockers

1. Working tree has substantial uncommitted work; remote branch lacks migrations V10–V17 and 88 modified tracked files.
2. `flyway_schema_history` / V17 checksum history is unverified; prior reports indicate direct SQL update to the history table.
3. Three `JobControllerTest` failures; pre-existing status unverified.
4. Frontend Vitest suite unverified.
5. Three PARTIAL distributed-execution items remain documented.

---

## Safety Compliance

- No application source changes.
- No database changes (`SELECT` only).
- No Docker rebuilds, container starts, or volume deletions.
- No migration file changes.
- No Git history changes, branch creation, commits, pushes, staging, resets, cleans, stashes, or discards.
- All 88 modified tracked files and 166 pre-existing untracked entries preserved (167 untracked entries now, including this report).
