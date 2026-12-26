# Phase 4 Validation Record â€” Staging Soak, Failure Recovery, Cutover Readiness

Date: 2026-10-14. Baseline: `master@c29a903` + Phase 2/3 uncommitted work, 130/130 green.

## 4.1 Baseline (recorded, not modified)

- Branch `master`, clean except intentional Phase 2/3 work; `git diff --check` clean.
- `mvn verify -Dci.it=true`: 130/130. Docker: postgres healthy, scheduler + 2 workers
  Up, `dispatch.mode=legacy`.
- DB (read-only): 2 paused demo jobs, 2 ACTIVE workers, 72 legacy executions,
  28 runs, 67 attempts; Flyway V1â€“V5 applied. No data touched by inspection.

## 4.2 Lease/renewal audit â†’ implemented renewal (not a cap)

- Finding: `ApiJobExecutor` read `timeoutSeconds` but never applied it (fixed 10 s
  global read timeout), so per-job timeouts were fiction; and any timeout > 60 s
  lease risked reconciler duplication. Capping at 60 s would forbid legitimate
  long jobs, so renewal was implemented instead (ownership-safe by construction:
  token-gated `renewLease`, fencing-checked acks, reconciler backstop).
- `LeaseRenewer`: daemon ticker (lease/3 = 20 s), `REQUIRES_NEW` ticks visible
  despite the worker's open execution transaction, supersede flag stops the loop,
  errors log-and-continue (availability bias, documented), AutoCloseable always
  stops the thread. `WorkerExecutionService` wraps durable executions; superseded
  runs report failure (ack rejected anyway â€” belt and suspenders).
- Tests: 4 renewal unit tests (periodic, supersede-stop, error-recovery, close),
  3 worker-wiring tests, 2 ApiJobExecutor timeout tests (real JDK HttpServer).

## 4.3 Auth: constant-time + dual-accept, per-worker deferred with reason

- `WorkerTokenFilter` now constant-time (`MessageDigest.isEqual` per accepted
  token) with identical 401s; `WORKER_TOKEN` accepts comma-separated values for
  rotation (deploy new alongside old â†’ verify â†’ remove old). 7 filter tests.
- Per-worker credentials deferred: issuance would need a secret-distribution flow
  and plaintext availability at dispatch; rotating shared token meets the scope.
  Threat model + rotation procedure in `documentation/security.md`.

## 4.4â€“4.5 Smoke and drills (isolated jobs 3/4/6, deterministic local fixture)

- Fixture: containerized Python HTTP server (`p4-fixture`, /fast + 75 s /slow) on
  the compose network; removed afterwards. SSRF guard correctly blocked
  `host.docker.internal` first (evidence of enforcement), allowlisted via new
  compose `WORKER_HTTP_ALLOWLIST` passthrough.
- Durable smoke (job 3): slots â†’ runs SUCCEEDED fencing=1/attempt=1 with real
  health output across worker-1/2/1; zero new legacy rows.
- Failing job (job 4): terminal FAILED after maxAttempts with spaced attempts.
- **Crash drill (B):** killed worker-1 mid-75 s execution â†’ lease expiry â†’
  reconciler TIMED_OUT + requeue â†’ worker-2 completed â†’ SUCCEEDED; dead worker
  restarted cleanly (same-row upsert). Attempt history shows the full story.
- **Cancel drill (F):** QUEUED cancel â†’ CANCELLED, mayContinue=false; RUNNING
  cancel on 75 s job â†’ mayContinue=true, worker completed, run converged
  CANCELLED (attempt row SUCCEEDED â€” honesty preserved both ways).
- **Scheduler restart (C):** restarted mid-RUNNING â†’ response lost with the dead
  process â†’ reconciler requeued â†’ completed elsewhere â†’ SUCCEEDED (visible
  at-least-once duplicate of the side effect, as documented).
- **Retry/terminal (E):** per-job base delay now honored (see below).
- **DB interruption (D): SKIPPED live** â€” shared volume with demo/history data and
  no isolated standby; prior observed evidence stands (Phase 2 container recreate
  â†’ Hikari warnings â†’ self-heal, no intervention).
- **Multi-scheduler (G):** integration-level (8-way claim race = exactly one winner;
  competing-poller full cycles with fencing==1/attempt==1 everywhere; stale-ack
  rejection). No second live scheduler (port conflicts + demo stability); stated,
  not claimed.

## Defect found live during drills (fixed + tested)

Schedulerâ†’worker dispatch used a fixed 10 s read timeout, so every >10 s execution
looked like a transport failure: ambiguous â†’ reconciler loops burning attempts
(RUNNING att=5/fencing=6 pattern observed). Fix: per-dispatch timeout =
`max(60, jobTimeout + 30)` (`WorkerClient.readTimeoutForJob`, synchronized builder
use), covered by 4 unit tests and proven live (75 s execution acked first try).

## Retry-delay finding (fixed + tested)

Durable retries used the GLOBAL 60 s base; per-job `retryDelaySeconds` was ignored
(106 s gap observed on a 5 s job). `recordAttemptResult` now uses the job's base
with global fallback; global 1 h cap retained. 3 new tests; `documentation/api.md` updated.

## 4.6 Observability

- Prometheus live: all `scheduler_*` series present with bounded labels; new
  `poll.errors` counter wired into both pollers' outer catches; worker
  `active` + `max_heartbeat_age_seconds` gauges added with tests.
- `Lease renewal active for run N` INFO observed live on a 75 s execution.
- `documentation/operations/operations-runbook.md`: renewal semantics, timeout rule, queue-age metric;
  `documentation/security.md`: rotation + threat model. No new dashboards (APIs suffice).

## 4.7 Regression

- Final `mvn verify -Dci.it=true`: **155/155, 0 failures** (run after all changes;
  details in report). `git diff --check` clean. No secrets added (scan clean).
- Remote CI not observed (no access); local verify is the evidence.
- Legacy default untouched; legacy path untouched except shared infra it already used.

## 4.8 Cutover decision: CONDITIONAL GO

Technical checks pass; staging soak (48 h) and prod secrets/TLS remain outstanding.
Default stays `legacy`. See `documentation/cutover.md`.

## Data preservation

No reset, no `down -v`, no destructive SQL, no truncation at any point. Demo jobs
1/2/5 + drill jobs 3/4/6 paused (not deleted â€” FK + evidence). Fixture container
removed. Python host-server process from setup is dead (replaced by container).
Volume `pgdata` intact throughout (postgres uptime unbroken).

