# FlowOps Documentation Index

This index is the canonical entry point for the `documentation/` tree.
The detailed documents remain in place so their historical technical content
is preserved.

## Start here

- [Project README](../README.md)
- [Getting started](operations/local-development.md)
- [Production deployment](PRODUCTION_DEPLOYMENT.md)
- [Environment configuration](ENVIRONMENT_CONFIGURATION.md)

## Architecture and design

- [System architecture](02-system-architecture.md)
- [Component design](03-component-design.md)
- [Architecture notes](architecture.md)
- [Backend job lifecycle](04-job-lifecycle-and-workflow.md)
- [Distributed coordination](07-distributed-coordination.md)
- [Docker architecture](DOCKER_ARCHITECTURE.md)

## Backend and frontend

- [Backend API and communication](10-api-and-communication.md)
- [Frontend implementation report](feature-reports/FRONTEND_IMPLEMENTATION_REPORT.md)
- [Observability console](observability.md)
- [Worker protocol](worker-protocol.md)

## Scheduling, queue, workers, retries

- [Scheduling algorithm](05-scheduling-algorithm.md)
- [Scheduling notes](scheduling.md)
- [Worker management](06-worker-management.md)
- [Queue and worker lifecycle](worker-protocol.md)
- [Fault tolerance and recovery](08-fault-tolerance-and-recovery.md)
- [Retry and recovery notes](retries-and-recovery.md)

## Authentication, API, and schema

- [Authentication and authorization](security.md)
- [Threat model](threat-model.md)
- [API contract source](api.md)
- [Database and data model](09-database-and-data-model.md)
- [Migration runbook](operations/migration-runbook.md)
- [Backup and recovery](operations/backup-and-recovery.md)

OpenAPI status: the committed `documentation/api.md (current contract source; no OpenAPI artifact)` is an older Phase 7
contract and was deleted from the worktree. The current
[API contract source](api.md) is authoritative until a Boot-4-compatible
OpenAPI artifact is regenerated and verified.

## Testing, deployment, security, and operations

- [Testing and performance](12-testing-and-performance.md)
- [Testing strategy](14-testing-strategy.md)
- [Testing guide](operations/testing-guide.md)
- [Deployment readiness](DEPLOYMENT_READINESS_REPORT.md)
- [CI/CD](CI_CD.md)
- [Security](security.md)
- [Operations runbook](operations/operations-runbook.md)
- [Failure recovery](operations/failure-recovery.md)
- [Disaster recovery](operations/disaster-recovery.md)
- [Monitoring](observability.md)

## Feature implementation reports

The following reports exist in the repository:

- [Feature 1 audit](feature-reports/FEATURE_1_AUDIT_REPORT.md)
- [Feature 1 baseline](feature-reports/FEATURE_1_BASELINE_RESULTS.md)
- [Feature 1 implementation](feature-reports/FEATURE_1_IMPLEMENTATION_REPORT.md)
- [Feature 2 audit](feature-reports/FEATURE_2_AUDIT.md)
- [Feature 2 implementation](feature-reports/FEATURE_2_IMPLEMENTATION_REPORT.md)
- [Feature 3 audit](feature-reports/FEATURE_3_AUDIT.md)
- [Feature 3 implementation](feature-reports/FEATURE_3_IMPLEMENTATION_REPORT.md)
- [Feature 4 audit](feature-reports/FEATURE_4_AUDIT.md)
- [Feature 4 implementation](feature-reports/FEATURE_4_IMPLEMENTATION_REPORT.md)
- [Feature 5 audit](feature-reports/FEATURE_5_AUDIT.md)
- [Feature 5 implementation](feature-reports/FEATURE_5_IMPLEMENTATION_REPORT.md)
- [Feature 6 audit](feature-reports/FEATURE_6_AUDIT.md)
- [Feature 6 implementation](feature-reports/FEATURE_6_IMPLEMENTATION_REPORT.md)
- [Feature 7 audit](feature-reports/FEATURE_7_AUDIT.md)
- [Feature 8 audit](feature-reports/FEATURE_8_AUDIT.md)
- [Feature 10 audit](feature-reports/FEATURE_10_AUDIT.md)
- [Feature 10 implementation](feature-reports/FEATURE_10_IMPLEMENTATION_REPORT.md)
- [Feature 11 audit](feature-reports/FEATURE_11_AUDIT.md)
- [Feature 11 implementation](feature-reports/FEATURE_11_IMPLEMENTATION_REPORT.md)
- [Feature 12 audit](FEATURE_12_AUDIT.md)
- [Feature 12 implementation](FEATURE_12_IMPLEMENTATION_REPORT.md)
- [Feature 12 clean-environment verification](FEATURE_12_CLEAN_ENVIRONMENT_VERIFICATION.md)

Feature 9 report files are not present. Feature 7 and Feature 8
implementation reports are not present. No missing report has been fabricated.

