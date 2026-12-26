# Project Inventory

Generated from the live repository on 2026-12-25. This is a worktree audit, not approval to delete anything.

## Live counts

- Tracked cached files: **259**
- Modified tracked files: **81**
- Deleted tracked files: **14**
- Untracked files: **158**
- Staged files: **0**
- Files represented: **417**

## Reconciliation summary

- Current branch: `release/flowops-deployment-ready`.
- No files are staged.
- The previous inventory counts were stale; this file reflects the current live worktree.
- `documentation/api.md (current contract source; no OpenAPI artifact)` is deleted in the worktree; the committed HEAD version is an older Phase 7 contract and was not restored because current `documentation/api.md` is the newer contract source.
- V10-V17 migrations are untracked but required by current entities and fresh PostgreSQL validation.
- Root `node_modules/` and the empty root `package-lock.json` were verified as generated artifacts and removed.
- Secret-bearing `test-promo.ps1` and token-bearing test scripts were removed; they were not committed.
- Generated test/build logs and obsolete PowerShell test scripts were removed after inspection.

## File inventory

| Relative path | Git state | Classification | Purpose | Recommended action |
|---|---|---|---|---|
| `.dockerignore` | Modified tracked | Required configuration/deployment | Purpose requires review | Preserve; review against HEAD and verify tests/configuration |
| `.env.example` | Tracked | Required configuration/deployment | Non-secret environment template | Retain while required |
| `.gitattributes` | Tracked | Unknown - requires investigation | Purpose requires review | Retain while required |
| `.github/workflows/ci.yml` | Tracked | Deployment infrastructure | GitHub Actions CI/CD | Retain while required |
| `.gitignore` | Modified tracked | Required configuration/deployment | Purpose requires review | Preserve; review against HEAD and verify tests/configuration |
| `.mvn/wrapper/maven-wrapper.properties` | Tracked | Unknown - requires investigation | Purpose requires review | Retain while required |
| `docker-compose.yml` | Tracked | Required configuration/deployment | Container/reverse-proxy configuration | Retain while required |
| `Dockerfile` | Tracked | Required configuration/deployment | Container/reverse-proxy configuration | Retain while required |
| `documentation/api.md` | Deleted tracked | Documentation (deleted or legacy) | Legacy documentation path | Preserve absent; compare HEAD and canonical documentation before deciding restore |
| `documentation/architecture.md` | Deleted tracked | Documentation (deleted or legacy) | Legacy documentation path | Preserve absent; compare HEAD and canonical documentation before deciding restore |
| `documentation/cutover.md` | Deleted tracked | Documentation (deleted or legacy) | Legacy documentation path | Preserve absent; compare HEAD and canonical documentation before deciding restore |
| `documentation/invariants.md` | Deleted tracked | Documentation (deleted or legacy) | Legacy documentation path | Preserve absent; compare HEAD and canonical documentation before deciding restore |
| `documentation/operations/migration-runbook.md` | Deleted tracked | Documentation (deleted or legacy) | Legacy documentation path | Preserve absent; compare HEAD and canonical documentation before deciding restore |
| `documentation/api.md (current contract source; no OpenAPI artifact)` | Deleted tracked | Documentation (deleted or legacy) | Legacy documentation path | Preserve absent; compare HEAD and canonical documentation before deciding restore |
| `documentation/operations/operations-runbook.md` | Deleted tracked | Documentation (deleted or legacy) | Legacy documentation path | Preserve absent; compare HEAD and canonical documentation before deciding restore |
| `documentation/product-audit.md` | Deleted tracked | Documentation (deleted or legacy) | Legacy documentation path | Preserve absent; compare HEAD and canonical documentation before deciding restore |
| `documentation/operations/failure-recovery.md` | Deleted tracked | Documentation (deleted or legacy) | Legacy documentation path | Preserve absent; compare HEAD and canonical documentation before deciding restore |
| `documentation/operations/local-development.md` | Deleted tracked | Documentation (deleted or legacy) | Legacy documentation path | Preserve absent; compare HEAD and canonical documentation before deciding restore |
| `documentation/security.md` | Deleted tracked | Documentation (deleted or legacy) | Legacy documentation path | Preserve absent; compare HEAD and canonical documentation before deciding restore |
| `docs/validation/phase-2.md` | Deleted tracked | Documentation (deleted or legacy) | Legacy documentation path | Preserve absent; compare HEAD and canonical documentation before deciding restore |
| `documentation/operations/validation-phase-3.md` | Deleted tracked | Documentation (deleted or legacy) | Legacy documentation path | Preserve absent; compare HEAD and canonical documentation before deciding restore |
| `documentation/operations/validation-phase-4.md` | Deleted tracked | Documentation (deleted or legacy) | Legacy documentation path | Preserve absent; compare HEAD and canonical documentation before deciding restore |
| `documentation/00-project-overview.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/01-requirements.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/02-system-architecture.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/03-component-design.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/04-job-lifecycle-and-workflow.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/05-scheduling-algorithm.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/06-worker-management.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/07-distributed-coordination.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/08-fault-tolerance-and-recovery.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/09-database-and-data-model.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/10-api-and-communication.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/11-deployment-and-configuration.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/12-testing-and-performance.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/13-limitations-and-future-work.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/14-testing-strategy.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/15-references.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/api.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/architecture.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/CI_CD.md` | Tracked | Required documentation | Project documentation | Retain while required |
| `documentation/cutover.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/DEPLOYMENT_READINESS_REPORT.md` | Tracked | Required documentation | Project documentation | Retain while required |
| `documentation/DEPLOYMENT_VERIFICATION.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/DOCUMENTATION_INDEX.md` | Untracked | Required documentation | Canonical documentation index | Preserve; verify links |
| `documentation/DOCUMENTATION_AUDIT_REPORT.md` | Untracked | Required documentation | Documentation audit and gaps | Preserve; review against source |
| `documentation/GIT_BRANCH_RECONCILIATION.md` | Untracked | Required documentation | Live branch/worktree reconciliation | Preserve; update after branch changes |
| `documentation/IMPLEMENTATION_STATUS.md` | Untracked | Required documentation | Direct evidence implementation status | Preserve; update after code changes |
| `documentation/PHASE_2_REPOSITORY_RECONCILIATION_REPORT.md` | Untracked | Required documentation | Phase 2 reconciliation report | Preserve; review before commit |
| `documentation/PROJECT_INVENTORY.md` | Untracked | Required documentation | Live file inventory | Preserve; update after worktree changes |
| `documentation/DOCKER_ARCHITECTURE.md` | Tracked | Required documentation | Project documentation | Retain while required |
| `documentation/ENVIRONMENT_CONFIGURATION.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/FEATURE_12_AUDIT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/FEATURE_12_CLEAN_ENVIRONMENT_VERIFICATION.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/FEATURE_12_IMPLEMENTATION_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_1_AUDIT_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_1_BASELINE_RESULTS.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_1_IMPLEMENTATION_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_10_AUDIT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_10_IMPLEMENTATION_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_11_AUDIT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_11_IMPLEMENTATION_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_2_AUDIT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_2_IMPLEMENTATION_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_3_AUDIT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_3_IMPLEMENTATION_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_4_AUDIT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_4_IMPLEMENTATION_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_5_AUDIT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_5_IMPLEMENTATION_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_6_AUDIT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_6_IMPLEMENTATION_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_7_AUDIT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FEATURE_8_AUDIT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FINAL_PROJECT_STATUS.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/FRONTEND_IMPLEMENTATION_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/IMPLEMENTATION_STATUS.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/INITIAL_PROJECT_AUDIT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/KNOWN_ISSUES.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/PHASE_B_JOBS_IMPLEMENTATION_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/PHASE_C_RUNS_IMPLEMENTATION_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/feature-reports/PHASE_D_MONITORING_IMPLEMENTATION_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/FINAL_ACCEPTANCE_REPORT.md` | Tracked | Required documentation | Project documentation | Retain while required |
| `documentation/FINAL_PRODUCT_POLISH_REPORT.md` | Tracked | Required documentation | Project documentation | Retain while required |
| `documentation/FINAL_REPOSITORY_VERIFICATION_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/gap-analysis.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/invariants.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/observability.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/operations/backup-and-recovery.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/operations/disaster-recovery.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/operations/environment-configuration.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/operations/failure-recovery.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/operations/local-development.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/operations/migration-runbook.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/operations/operations-runbook.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/operations/retention-policy.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/operations/testing-guide.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/operations/validation-phase-2.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/operations/validation-phase-3.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/operations/validation-phase-4.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/product-audit.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/PRODUCTION_DEPLOYMENT.md` | Tracked | Required documentation | Project documentation | Retain while required |
| `documentation/production-readiness.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/production-readiness-assessment.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/production-roadmap.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/RELEASE_ACCEPTANCE_DISCREPANCIES.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/REPOSITORY_STRUCTURE_AUDIT_REPORT.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/retries-and-recovery.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/scaling.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/scheduling.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/security.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/testing.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/threat-model.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `documentation/worker-protocol.md` | Untracked | Required documentation | Project documentation | Preserve and review before commit; no blind add -A |
| `execute.md` | Tracked | Documentation or historical report | Markdown documentation/report | Retain while required |
| `FEATURE_7_AUDIT_FINAL.md` | Untracked | Documentation or historical report | Markdown documentation/report | Preserve and review before commit; no blind add -A |
| `FINAL_FEATURE_7_STATUS.md` | Untracked | Documentation or historical report | Markdown documentation/report | Preserve and review before commit; no blind add -A |
| `FINAL_SUMMARY.txt` | Untracked | Temporary/generated output | Generated test/build log or temporary artifact | Preserve and review before commit; no blind add -A |
| `frontend/.dockerignore` | Untracked | Required frontend configuration | Frontend build/configuration/tooling | Preserve and review before commit; no blind add -A |
| `frontend/.gitignore` | Tracked | Frontend tooling/build configuration | Frontend build/configuration/tooling | Retain while required |
| `frontend/.oxlintrc.json` | Tracked | Frontend tooling/build configuration | Frontend build/configuration/tooling | Retain while required |
| `frontend/Dockerfile` | Tracked | Required frontend configuration | Frontend build/configuration/tooling | Retain while required |
| `frontend/e2e/auth.spec.ts` | Tracked | Frontend tooling/build configuration | Frontend build/configuration/tooling | Retain while required |
| `frontend/e2e/scheduler.spec.ts` | Tracked | Frontend tooling/build configuration | Frontend build/configuration/tooling | Retain while required |
| `frontend/index.html` | Tracked | Frontend tooling/build configuration | Frontend build/configuration/tooling | Retain while required |
| `frontend/nginx.conf` | Tracked | Required frontend configuration | Frontend build/configuration/tooling | Retain while required |
| `frontend/package.json` | Tracked | Required frontend configuration | Frontend dependency/script manifest | Retain while required |
| `frontend/package-lock.json` | Tracked | Required frontend configuration | NPM lockfile | Retain while required |
| `frontend/playwright.config.ts` | Tracked | Frontend tooling/build configuration | Frontend build/configuration/tooling | Retain while required |
| `frontend/public/favicon.svg` | Tracked | Frontend tooling/build configuration | Frontend build/configuration/tooling | Retain while required |
| `frontend/public/icons.svg` | Tracked | Frontend tooling/build configuration | Frontend build/configuration/tooling | Retain while required |
| `frontend/README.md` | Tracked | Frontend tooling/build configuration | Frontend build/configuration/tooling | Retain while required |
| `frontend/src/app-router.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/components/charts.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/components/icons.tsx` | Modified tracked | Required frontend source | Frontend application source | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/components/layout.tsx` | Modified tracked | Required frontend source | Frontend application source | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/components/palette.test.tsx` | Tracked | Required test | Frontend unit test | Retain while required |
| `frontend/src/components/palette.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/components/ui.test.tsx` | Tracked | Required test | Frontend unit test | Retain while required |
| `frontend/src/components/ui.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/lib/api/client.ts` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/lib/api/resources.test.ts` | Untracked | Required test | Frontend unit test | Preserve and review before commit; no blind add -A |
| `frontend/src/lib/api/resources.ts` | Modified tracked | Required frontend source | Frontend application source | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/lib/api/types.ts` | Modified tracked | Required frontend source | Frontend application source | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/lib/auth.tsx` | Modified tracked | Required frontend source | Frontend application source | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/lib/cron.test.ts` | Tracked | Required test | Frontend unit test | Retain while required |
| `frontend/src/lib/cron.ts` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/lib/format.test.ts` | Tracked | Required test | Frontend unit test | Retain while required |
| `frontend/src/lib/format.ts` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/lib/prefs.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/lib/schedule.test.ts` | Untracked | Required test | Frontend unit test | Preserve and review before commit; no blind add -A |
| `frontend/src/lib/schedule.ts` | Untracked | Required frontend source | Frontend application source | Preserve and review before commit; no blind add -A |
| `frontend/src/lib/timeWindows.ts` | Untracked | Required frontend source | Frontend application source | Preserve and review before commit; no blind add -A |
| `frontend/src/main.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/pages/Attempts.test.tsx` | Untracked | Required test | Frontend unit test | Preserve and review before commit; no blind add -A |
| `frontend/src/pages/Attempts.tsx` | Modified tracked | Required frontend source | Frontend application source | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/pages/Audit.test.tsx` | Tracked | Required test | Frontend unit test | Retain while required |
| `frontend/src/pages/Audit.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/pages/ExecutionDetail.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/pages/Executions.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/pages/Failures.test.tsx` | Untracked | Required test | Frontend unit test | Preserve and review before commit; no blind add -A |
| `frontend/src/pages/Failures.tsx` | Untracked | Required frontend source | Frontend application source | Preserve and review before commit; no blind add -A |
| `frontend/src/pages/JobDetail.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/pages/JobForm.tsx` | Modified tracked | Required frontend source | Frontend application source | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/pages/Jobs.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/pages/Login.test.tsx` | Tracked | Required test | Frontend unit test | Retain while required |
| `frontend/src/pages/Login.tsx` | Modified tracked | Required frontend source | Frontend application source | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/pages/Monitoring.test.tsx` | Untracked | Required test | Frontend unit test | Preserve and review before commit; no blind add -A |
| `frontend/src/pages/Monitoring.tsx` | Modified tracked | Required frontend source | Frontend application source | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/pages/NotFound.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/pages/Overview.test.tsx` | Untracked | Required test | Frontend unit test | Preserve and review before commit; no blind add -A |
| `frontend/src/pages/Overview.tsx` | Modified tracked | Required frontend source | Frontend application source | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/pages/Queue.tsx` | Untracked | Required frontend source | Frontend application source | Preserve and review before commit; no blind add -A |
| `frontend/src/pages/RunDetail.test.tsx` | Untracked | Required test | Frontend unit test | Preserve and review before commit; no blind add -A |
| `frontend/src/pages/RunDetail.tsx` | Modified tracked | Required frontend source | Frontend application source | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/pages/Runs.test.ts` | Untracked | Required test | Frontend unit test | Preserve and review before commit; no blind add -A |
| `frontend/src/pages/Runs.tsx` | Modified tracked | Required frontend source | Frontend application source | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/pages/RunsPage.test.tsx` | Untracked | Required test | Frontend unit test | Preserve and review before commit; no blind add -A |
| `frontend/src/pages/Settings.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/pages/Signup.test.tsx` | Modified tracked | Required test | Frontend unit test | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/pages/Signup.tsx` | Modified tracked | Required frontend source | Frontend application source | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/pages/Users.test.tsx` | Tracked | Required test | Frontend unit test | Retain while required |
| `frontend/src/pages/Users.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/pages/WorkerDetail.tsx` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/pages/Workers.test.tsx` | Untracked | Required test | Frontend unit test | Preserve and review before commit; no blind add -A |
| `frontend/src/pages/Workers.tsx` | Modified tracked | Required frontend source | Frontend application source | Preserve; review against HEAD and verify tests/configuration |
| `frontend/src/styles.css` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/src/test/setup.ts` | Tracked | Required frontend source | Frontend application source | Retain while required |
| `frontend/tsconfig.app.json` | Tracked | Required frontend configuration | Frontend build/configuration/tooling | Retain while required |
| `frontend/tsconfig.json` | Tracked | Required frontend configuration | Frontend build/configuration/tooling | Retain while required |
| `frontend/tsconfig.node.json` | Tracked | Required frontend configuration | Frontend build/configuration/tooling | Retain while required |
| `frontend/vite.config.ts` | Tracked | Required frontend configuration | Frontend build/configuration/tooling | Retain while required |
| `implementation-summary.txt` | Untracked | Temporary/generated output | Generated test/build log or temporary artifact | Preserve and review before commit; no blind add -A |
| `mvnw` | Tracked | Required configuration/deployment | Purpose requires review | Retain while required |
| `mvnw.cmd` | Tracked | Required configuration/deployment | Purpose requires review | Retain while required |
| `pom.xml` | Modified tracked | Required configuration/deployment | Maven build/dependency configuration | Preserve; review against HEAD and verify tests/configuration |
| `README.md` | Tracked | Documentation or historical report | Markdown documentation/report | Retain while required |
| `README.md.new` | Untracked | Unknown - requires investigation | Purpose requires review | Preserve and review before commit; no blind add -A |
| `RunOps.txt` | Untracked | Temporary/generated output | Generated test/build log or temporary artifact | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/client/WorkerClient.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/config/ApiPathAliasFilter.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/config/AuthBootstrap.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/config/AuthThrottleFilter.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/config/CorrelationFilter.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/config/LoginAttemptTracker.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/config/RequestIdFilter.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/config/RestClientConfig.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/config/SecurityConfig.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/config/ShedLockConfig.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/config/StartupSecretsCheck.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/controller/AuditController.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/controller/AuthController.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/controller/JobController.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/controller/JobExecutionController.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/controller/MonitoringController.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/controller/QueueController.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/controller/RunController.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/controller/ScheduleController.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/controller/UserController.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/controller/WorkerController.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/controller/WorkerExecutionController.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/DistributedJobSchedulerApplication.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/ApiResponse.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/AuditEventResponse.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/AuthSessionResponse.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/CancelJobResponse.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/dto/CancelRunResponse.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/ChangePasswordRequest.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/CreateJobRequest.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/dto/CreateWorkerRequest.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/dto/ErrorResponse.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/ExecutionTrendBucketResponse.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/dto/FailureCategoryCount.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/dto/FailureSummaryResponse.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/dto/JobAttemptResponse.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/dto/JobAttemptSummary.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/dto/JobExecutionResponse.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/JobHealthSummaryResponse.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/dto/JobResponse.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/dto/JobRunResponse.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/dto/JobScheduleResponse.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/dto/LoginRequest.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/LongRunningRunResponse.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/dto/MonitoringSummaryResponse.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/dto/PaginatedResponse.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/QueueJobSummary.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/dto/QueueSummaryResponse.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/dto/RetryRunRequest.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/dto/SchedulePreviewRequest.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/dto/SchedulePreviewResponse.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/dto/SignupRequest.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/TriggerJobRequest.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/UpdateJobRequest.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/dto/UpdateUserRequest.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/UserResponse.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/WorkerJobExecutionRequest.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/WorkerJobExecutionResponse.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/dto/WorkerResponse.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/entity/AppRole.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/entity/AppUser.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/entity/AttemptStatus.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/entity/AuditEvent.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/entity/AuthToken.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/entity/ExecutionStatus.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/entity/FailureCategory.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/entity/IntervalUnit.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/entity/Job.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/entity/JobAttempt.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/entity/JobExecution.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/entity/JobRun.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/entity/JobStatus.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/entity/JobType.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/entity/PublicStatus.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/entity/RetryDecision.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/entity/RunStatus.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/entity/ScheduleType.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/entity/Worker.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/entity/WorkerLiveness.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/entity/WorkerStatus.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/exception/AccountDisabledException.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/exception/ConflictException.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/exception/GlobalExceptionHandler.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/exception/InvalidCredentialsException.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/exception/ResourceNotFoundException.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/exception/WorkerCommunicationException.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/exception/WorkerExecutionException.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/metrics/SchedulerMetrics.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/metrics/TracerService.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/repository/AppUserRepository.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/repository/AuditEventRepository.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/repository/AuthTokenRepository.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/repository/JobAttemptRepository.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/repository/JobExecutionRepository.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/repository/JobRepository.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/repository/JobRunRepository.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/repository/WorkerRepository.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/scheduler/DispatchWorkPool.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/scheduler/DueRunDispatcher.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/scheduler/JobScheduler.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/scheduler/LeaseReconciler.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/scheduler/OccurrenceKeyGenerator.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/scheduler/RetryPoller.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/scheduler/ScheduleEvaluator.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/scheduler/ScheduleValidator.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/scheduler/WorkerHealthMonitor.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/service/AuditService.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/service/AuthService.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/service/DbUserDetailsProvider.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/service/FailureClassification.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/service/FailureClassifier.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/service/JobDispatchService.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/service/JobExecutionOrchestrator.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/service/JobExecutionService.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/service/JobExecutorFactory.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/service/JobRunService.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/service/JobService.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/service/LeaseClaimService.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/service/LeaseRenewer.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/service/MonitoringService.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/service/QueueService.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/service/RetryPolicy.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/service/RetryService.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/service/RunOpsService.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/service/ScheduleService.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/service/SchedulingService.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/service/StatusMapper.java` | Untracked | Required application source | Backend application source | Preserve and review before commit; no blind add -A |
| `src/main/java/com/samruddhi/scheduler/service/TokenService.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/service/WorkerExecutionService.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/service/WorkerSelectionService.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/service/WorkerService.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/java/com/samruddhi/scheduler/util/RedactionUtil.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/worker/ApiJobExecutor.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/worker/DatabaseJobExecutor.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/worker/ExecutionContext.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/worker/JobExecutor.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/worker/OutboundHttpPolicy.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/worker/ScriptJobExecutor.java` | Tracked | Required application source | Backend application source | Retain while required |
| `src/main/java/com/samruddhi/scheduler/worker/WorkerHeartbeat.java` | Modified tracked | Required application source | Backend application source | Preserve; review against HEAD and verify tests/configuration |
| `src/main/resources/application.yaml` | Modified tracked | Required configuration | Runtime profile/configuration | Preserve; review against HEAD and verify tests/configuration |
| `src/main/resources/application-scheduler.yaml` | Tracked | Required configuration | Runtime profile/configuration | Retain while required |
| `src/main/resources/application-worker.yaml` | Tracked | Required configuration | Runtime profile/configuration | Retain while required |
| `src/main/resources/db/migration/V1__baseline.sql` | Tracked | Required migration | Flyway migration | Retain while required |
| `src/main/resources/db/migration/V10__worker_lifecycle.sql` | Untracked | Required migration | Flyway migration | Preserve and review before commit; no blind add -A |
| `src/main/resources/db/migration/V11__exhausted_status.sql` | Untracked | Required migration | Flyway migration | Preserve and review before commit; no blind add -A |
| `src/main/resources/db/migration/V12__job_misfire_policy.sql` | Untracked | Required migration | Flyway migration | Preserve and review before commit; no blind add -A |
| `src/main/resources/db/migration/V13__one_time_scheduling.sql` | Untracked | Required migration | Flyway migration | Preserve and review before commit; no blind add -A |
| `src/main/resources/db/migration/V14__interval_scheduling.sql` | Untracked | Required migration | Flyway migration | Preserve and review before commit; no blind add -A |
| `src/main/resources/db/migration/V15__worker_management.sql` | Untracked | Required migration | Flyway migration | Preserve and review before commit; no blind add -A |
| `src/main/resources/db/migration/V16__failure_recovery.sql` | Untracked | Required migration | Flyway migration | Preserve and review before commit; no blind add -A |
| `src/main/resources/db/migration/V17__execution_history_monitoring.sql` | Untracked | Required migration | Flyway migration | Preserve and review before commit; no blind add -A |
| `src/main/resources/db/migration/V2__run_attempt.sql` | Tracked | Required migration | Flyway migration | Retain while required |
| `src/main/resources/db/migration/V3__shedlock.sql` | Tracked | Required migration | Flyway migration | Retain while required |
| `src/main/resources/db/migration/V4__scheduling.sql` | Tracked | Required migration | Flyway migration | Retain while required |
| `src/main/resources/db/migration/V5__run_ops.sql` | Tracked | Required migration | Flyway migration | Retain while required |
| `src/main/resources/db/migration/V6__alignment.sql` | Tracked | Required migration | Flyway migration | Retain while required |
| `src/main/resources/db/migration/V7__dispatcher_indexes.sql` | Tracked | Required migration | Flyway migration | Retain while required |
| `src/main/resources/db/migration/V8__audit_events.sql` | Tracked | Required migration | Flyway migration | Retain while required |
| `src/main/resources/db/migration/V9__auth_users_tokens.sql` | Tracked | Required migration | Flyway migration | Retain while required |
| `src/main/resources/logback-spring.xml` | Untracked | Required configuration | Structured logging configuration | Preserve and review before commit; no blind add -A |
| `src/test/java/com/samruddhi/scheduler/AuthFlowIT.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/client/WorkerClientTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/config/ApiPathAliasFilterTest.java` | Untracked | Required test | Backend test | Preserve and review before commit; no blind add -A |
| `src/test/java/com/samruddhi/scheduler/config/AuthBootstrapTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/config/BearerTokenFilterTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/config/CorrelationFilterTest.java` | Untracked | Required test | Backend test | Preserve and review before commit; no blind add -A |
| `src/test/java/com/samruddhi/scheduler/config/JacksonAutoConfigurationTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/config/LoginAttemptTrackerTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/config/RequestIdFilterTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/config/StartupSecretsCheckTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/config/WorkerTokenFilterTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/controller/AuditControllerTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/controller/AuthControllerTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/controller/ControllerSecurityTestConfig.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/controller/JobControllerTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/controller/JobExecutionControllerTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/controller/MonitoringControllerTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/controller/RunControllerTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/controller/ScheduleControllerTest.java` | Untracked | Required test | Backend test | Preserve and review before commit; no blind add -A |
| `src/test/java/com/samruddhi/scheduler/controller/SecurityEnvelopeTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/controller/WorkerControllerTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/DistributedJobSchedulerApplicationTests.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/metrics/SchedulerMetricsTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/OneTimeSchedulingIT.java` | Untracked | Required test | Backend test | Preserve and review before commit; no blind add -A |
| `src/test/java/com/samruddhi/scheduler/RunClaimConcurrencyIT.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/scheduler/CronValidationTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/scheduler/DueRunDispatcherTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/scheduler/JobSchedulerTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/scheduler/LeaseReconcilerTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/scheduler/OccurrenceKeyGeneratorTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/scheduler/RetryPollerScopeTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/scheduler/ScheduleEvaluatorTest.java` | Untracked | Required test | Backend test | Preserve and review before commit; no blind add -A |
| `src/test/java/com/samruddhi/scheduler/scheduler/WorkerHealthMonitorTest.java` | Untracked | Required test | Backend test | Preserve and review before commit; no blind add -A |
| `src/test/java/com/samruddhi/scheduler/service/AuditServiceTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/service/AuthServiceTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/service/FailureClassifierTest.java` | Untracked | Required test | Backend test | Preserve and review before commit; no blind add -A |
| `src/test/java/com/samruddhi/scheduler/service/JobRunServiceTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/service/JobServiceSchedulingTest.java` | Untracked | Required test | Backend test | Preserve and review before commit; no blind add -A |
| `src/test/java/com/samruddhi/scheduler/service/JobServiceTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/service/LeaseClaimServiceTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/service/LeaseRenewerTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/service/MonitoringServiceTest.java` | Untracked | Required test | Backend test | Preserve and review before commit; no blind add -A |
| `src/test/java/com/samruddhi/scheduler/service/RetryPolicyTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/service/RetryServiceTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/service/RunOpsServiceTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/service/ScheduleServiceTest.java` | Untracked | Required test | Backend test | Preserve and review before commit; no blind add -A |
| `src/test/java/com/samruddhi/scheduler/service/SchedulingServiceTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/service/StatusMapperTest.java` | Untracked | Required test | Backend test | Preserve and review before commit; no blind add -A |
| `src/test/java/com/samruddhi/scheduler/service/TokenServiceTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/service/WorkerExecutionServiceTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/service/WorkerSelectionServiceTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/service/WorkerServiceTest.java` | Modified tracked | Required test | Backend test | Preserve; review against HEAD and verify tests/configuration |
| `src/test/java/com/samruddhi/scheduler/util/RedactionUtilTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/worker/ApiJobExecutorTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/worker/ExecutorGuardTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/java/com/samruddhi/scheduler/worker/OutboundHttpPolicyTest.java` | Tracked | Required test | Backend test | Retain while required |
| `src/test/resources/application-test.yaml` | Tracked | Required test | Backend test | Retain while required |
| `STATUS_FEATURE_7.md` | Untracked | Documentation or historical report | Markdown documentation/report | Preserve and review before commit; no blind add -A |

## Key conclusions

- Preserve the 81 modified tracked files until each change is reviewed and committed intentionally.
- Preserve the 14 deleted tracked documentation files unless canonical replacements are verified.
- Preserve the 154 untracked files except for verified generated artifacts already removed.
- V10-V17 migrations require review and are accounted for by current source.
- No destructive Git cleanup, database history change, or Flyway repair was performed.


