# Known Issues & Deliberate Limitations

> Honest inventory as of 2026-12-14. Nothing here is hidden by the green test
> suite; each item states impact and mitigation/decision.

## 1. Functional limitations

| # | Issue | Impact | Status / decision |
|---|---|---|---|
| K1 | `jobs.priority` is stored and propagated but does **not** affect dispatch order | Operators cannot use it for fairness/SLO ordering | Documented non-goal; ordering is `next_attempt_at, id`. Do not claim priority fairness. |
| K2 | No time-range backfill | Cannot replay a historical window | Deferred; not required for this phase. |
| K3 | A `ONCE` job cannot be rescheduled | Editing a one-time job to a new time/cron is rejected | By design: its single run is already queued. Create a new job. Frontend disables the schedule-type control. |
| K4 | Job-level `publicStatus` filter supports only `PENDING`/`COMPLETED`/`FAILED`; `RUNNING`/`RETRYING`/`CANCELLED` select no job | A user filtering jobs by a run-only state sees an empty list | Intentional: job rows carry no execution state; use `/runs?publicStatus=…`. Documented in `api.md`. |
| K5 | `runAt` may be at most ~1 s in the past | Clients with significant clock skew get a 400 instead of an immediate run | Deliberate: silent "immediate" would hide scheduling bugs. Skew tolerance documented. |
| K6 | Timezone is not used to compute a `ONCE` run | `runAt` is an absolute UTC instant; `timezone` is informational for ONCE | Documented; UI converts local input to ISO-8601 UTC. |
| K7 | Legacy `job_execution` table and `/executions` API remain | Two execution concepts coexist | Read-only compatibility; durable `job_run` is authoritative. |

## 2. Observability / operations gaps

| # | Issue | Impact | Status |
|---|---|---|---|
| K8 | No OpenTelemetry/distributed tracing; only MDC `traceId` (business/request key) | Cross-service traces are manual | Deferred; documented in `observability.md`/`gap-analysis.md`. |
| K9 | No durable event outbox / external event contract | No push integration for downstream systems | Deliberate non-goal without a consumer requirement. |
| K10 | `/actuator/prometheus` metrics were not spot-checked in this phase | Metric wiring is only unit-tested | Run `curl /actuator/prometheus` before release; counters exist (`SchedulerMetricsTest`). |
| K11 | Worker-token rotation is a manual comma-list restart | Needs a coordinated deploy | Documented runbook; zero-downtime dual-accept verified previously. |
| K12 | No chaos/perf/soak run in this phase | Throughput/latency claims are not benchmarked | Not claimed. See `testing.md` §7 for the plan. |

## 3. Security / tenancy

| # | Issue | Impact | Status |
|---|---|---|---|
| K13 | Single-tenant; ADMIN/OPERATOR only | No per-team isolation | Deliberate decision (ADR-010). |
| K14 | Automation can use HTTP Basic with a human DB account | No scoped service accounts | Deferred; documented in `security.md`. |
| K15 | Signup is open by default (`ALLOW_SIGNUP=true`) | Anyone who can reach the API can create an OPERATOR | Set `ALLOW_SIGNUP=false` in production; invitation flow not implemented. |

## 4. Test coverage gaps

| # | Issue | Impact | Status |
|---|---|---|---|
| K16 | Playwright has 2 spec files / 7 tests | Thin browser coverage; the new ONCE form, job-cancel button, and Job Detail page CRON/ONCE displays are not browser-tested | Backend + slice/unit tests cover the endpoints; add E2E specs before a UI-heavy release. |
| K17 | Frontend has no dedicated unit tests for Runs list/filter logic | New Runs list and detail pages are compile-checked, not unit-tested beyond format/helpers | Add vitest tests for format functions, filter construction, and URL persistence before a UI-heavy release. |
| K18 | `npm run lint` emits pre-existing React-refresh/hook warnings | Noise, not failures | Warnings are non-blocking; no errors. |
| K19 | Multi-instance test is in-process concurrency against one PostgreSQL | Does not simulate separate JVMs/hosts | `RunClaimConcurrencyIT` covers DB races; true multi-host testing is a pre-prod activity. |

## 5. Documentation drift

| # | Issue | Impact | Status |
|---|---|---|---|
| K20 | `README.md` still contains a large legacy `JobExecution` tutorial | Readers may confuse legacy and durable paths | A prominent status block and updated Job/Scheduling sections were added; deletion of the legacy tutorial is left as a doc-cleanup task. |
| K21 | `docs/gap-analysis.md` originally described gaps already closed | Stale risk view | Resolved items are now marked RESOLVED with evidence. |

## 6. Operational notes

- In this Windows workspace, the Testcontainers gate must be quoted:
  `.\mvnw.cmd -B verify "-Dci.it=true"` (unquoted is split by PowerShell into
  `.it=true`).
- The Compose stack uses `DJS_PG_HOST_PORT=55432` here because host `5432` is
  occupied by a native PostgreSQL service.
