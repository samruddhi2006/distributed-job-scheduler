# Component Design

## Scheduler Internals

```mermaid
C4Component
    title Component Diagram — Scheduler Internals

    Component(scheduler_main, "DistributedJobSchedulerApplication", "Spring Boot", "Entry point, @EnableScheduling, profiles")

    Component(job_ctrl, "JobController", "Spring MVC", "POST/GET/PUT/DELETE /jobs, pause/resume")
    Component(run_ctrl, "RunController", "Spring MVC", "POST /runs/jobs/{id}/execute, retry, rerun, cancel, GET /runs")
    Component(worker_ctrl, "WorkerController", "Spring MVC", "POST/GET/DELETE /workers, heartbeat, drain, enable, disable")
    Component(auth_ctrl, "AuthController", "Spring MVC", "signup, login, logout, me, change-password")
    Component(audit_ctrl, "AuditController", "Spring MVC", "GET /audit (ADMIN)")
    Component(monitor_ctrl, "MonitoringController", "Spring MVC", "GET /monitoring/summary")
    Component(legacy_exec_ctrl, "JobExecutionController", "Spring MVC", "GET /executions (legacy read-only)")

    Component(job_svc, "JobService", "Service", "CRUD, validation, payload versioning")
    Component(run_ops_svc, "RunOpsService", "Service", "Manual trigger, retry, rerun, cancel, search")
    Component(sched_svc, "SchedulingService", "Service", "ensureDueRun, cron/interval eval, misfire policies, cursor + miss-age bounds")
    Component(lease_claim, "LeaseClaimService", "Service", "Atomic claim: lock job → lock worker → assignable/capacity re-check → lock run → fenced attempt")
    Component(run_svc, "JobRunService", "Service", "getOrCreateRun, recordAttemptResult (fenced), consumeLegacyDispatch")
    Component(retry_policy, "RetryPolicy", "Service", "Full-jitter exponential backoff: U(0, min(max, base·2ⁿ))")
    Component(worker_sel, "WorkerSelectionService", "Service", "Hard filter: enabled/ACTIVE/non-draining/ONLINE, fresh heartbeat, capability, capacity; no fallback")
    Component(worker_svc, "WorkerService", "Service", "Registration, heartbeat, deregistration")
    Component(dispatcher, "DueRunDispatcher", "Service", "Claim → dispatch → fenced ack (THE only dispatcher)")
    Component(lease_renewer, "LeaseRenewer", "Service", "Worker-side lease renewal every ~20s")

    Component(job_repo, "JobRepository", "Spring Data JPA", "findByIdForUpdate, findByStatus (paged)")
    Component(run_repo, "JobRunRepository", "Spring Data JPA", "findByIdForUpdate, findByStatusAndNextAttemptAtBefore, findByJobIdAndOccurrenceKey")
    Component(attempt_repo, "JobAttemptRepository", "Spring Data JPA", "findByRunIdAndAttemptNumber, findByRunIdOrderByAttemptNumberAsc")
    Component(worker_repo, "WorkerRepository", "Spring Data JPA", "findByLastHeartbeatBefore, selectable query, findByIdForUpdate, findByStatus")
    Component(user_repo, "AppUserRepository", "Spring Data JPA", "findByUsernameIgnoreCase")
    Component(audit_repo, "AuditEventRepository", "Spring Data JPA", "Audit trail queries")

    Component(audit_svc, "AuditService", "Service", "Same-TX audit writes, redaction")
    Component(auth_svc, "AuthService", "Service", "Signup, login, password change, session mgmt")
    Component(token_svc, "TokenService", "Service", "Opaque token issue/validate/revoke (SHA-256 at rest)")
    Component(metrics, "SchedulerMetrics", "Micrometer", "Bounded-cardinality counters/gauges")
    Component(tracer, "TracerService", "MDC", "traceId = job-<id>-run-<id>-attempt-<n>")

    Rel(job_ctrl, job_svc, "Calls")
    Rel(run_ctrl, run_ops_svc, "Calls")
    Rel(worker_ctrl, worker_svc, "Calls")
    Rel(auth_ctrl, auth_svc, "Calls")
    Rel(audit_ctrl, audit_svc, "Calls")
    Rel(monitor_ctrl, metrics, "Reads")

    Rel(job_svc, job_repo, "Uses")
    Rel(run_ops_svc, run_repo, "Uses")
    Rel(run_ops_svc, attempt_repo, "Uses")
    Rel(sched_svc, job_repo, "Uses")
    Rel(sched_svc, run_repo, "Uses")
    Rel(lease_claim, job_repo, "Locks job row (SELECT FOR UPDATE)")
    Rel(lease_claim, run_repo, "Locks run row (SELECT FOR UPDATE)")
    Rel(run_svc, run_repo, "Uses")
    Rel(run_svc, attempt_repo, "Uses")
    Rel(worker_sel, worker_repo, "Uses")
    Rel(worker_svc, worker_repo, "Uses")
    Rel(dispatcher, lease_claim, "Claims run")
    Rel(dispatcher, run_svc, "Records attempt result")
    Rel(dispatcher, worker_sel, "Selects worker")
    Rel(lease_renewer, run_repo, "Extends lease_expires_at")

    Rel(audit_svc, audit_repo, "Writes in same TX")
    Rel(auth_svc, user_repo, "Uses")
    Rel(auth_svc, token_svc, "Issues/revokes tokens")
    Rel(token_svc, db, "auth_tokens table")
```

## Worker Internals

```mermaid
C4Component
    title Component Diagram — Worker Internals

    Component(worker_main, "DistributedJobSchedulerApplication (worker profile)", "Spring Boot", "No scheduling loops, only worker ingress")

    Component(worker_exec_ctrl, "WorkerExecutionController", "Spring MVC", "POST /worker/executions (X-Worker-Token)")
    Component(worker_exec_svc, "WorkerExecutionService", "Service", "Validates lease, routes to executor, renews lease")
    Component(exec_factory, "JobExecutorFactory", "Strategy", "Maps JobType → JobExecutor")
    Component(api_exec, "ApiJobExecutor", "HttpClient + OutboundHttpPolicy", "SSRF protection")
    Component(script_exec, "ScriptJobExecutor", "ProcessBuilder", "Disabled by default, cwd + timeout jail")
    Component(db_exec, "DatabaseJobExecutor", "JdbcTemplate", "Read-only, 1000-row cap, query timeout")
    Component(lease_renewer, "LeaseRenewer", "Service", "Extends lease_expires_at while running")
    Component(outbound_policy, "OutboundHttpPolicy", "Security", "Resolution-based egress, metadata blocks, allowlist")

    Component(job_repo, "JobRepository", "JPA", "Read job definition")
    Component(attempt_repo, "JobAttemptRepository", "JPA", "Write attempt row")
    Component(run_repo, "JobRunRepository", "JPA", "Read run for lease validation")

    Rel(worker_exec_ctrl, worker_exec_svc, "Delegates")
    Rel(worker_exec_svc, exec_factory, "Gets executor")
    Rel(exec_factory, api_exec, "If API")
    Rel(exec_factory, script_exec, "If SCRIPT")
    Rel(exec_factory, db_exec, "If DATABASE")
    Rel(api_exec, outbound_policy, "Validates every request")
    Rel(worker_exec_svc, lease_renewer, "Renews lease during execution")
    Rel(worker_exec_svc, attempt_repo, "Writes CLAIMED→RUNNING→SUCCEEDED/FAILED/TIMED_OUT")
    Rel(worker_exec_svc, run_repo, "Validates lease token + fencing")
    Rel(worker_exec_svc, job_repo, "Reads job payload + config")
```