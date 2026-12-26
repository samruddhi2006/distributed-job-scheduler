# Initial Project Audit (baseline before this build phase)

> Audit performed at the start of the 2026-12-14 build phase, before any code
> changes in this phase. Purpose: record what was actually broken versus what
> was merely missing, so later claims can be tied to evidence.

## 1. Environment

| Item | Value |
|---|---|
| OS / shell | Windows 10/11, PowerShell 5.1 |
| JDK | 17 (Maven toolchain) |
| App | Spring Boot 4.0.7, Java 17 |
| Database | PostgreSQL 16 (Docker) |
| Migration state at audit | Flyway V1–V12 present, V13 absent |
| Frontend | React 19 + TypeScript 6 + Vite 8 |
| VCS state | Dirty working tree (pre-existing user changes preserved) |

## 2. Baseline build/test result

`.\mvnw.cmd -B test` compiled successfully but reported **278 tests, 49 errors,
1 failure** (ITs skipped). Two independent root causes explained all 50:

1. **Invalid Logback conversion word `%wEx`** in
   `src/main/resources/logback-spring.xml` (and a second occurrence in
   `application.yaml`). Logback treats `%w` as an unknown conversion word, so
   the logging subsystem failed to initialise; every test that started a Spring
   web context errored during bootstrap (48 of the errors), not because of
   business logic.
2. **Status-semantics mismatch** — `LeaseReconcilerTest` expected a
   reconciled-exhausted run to be `FAILED`, while the reconciler now writes
   `EXHAUSTED`. This was the single failure.

## 3. Defects found and fixed in this phase

| # | Severity | Defect | Why it mattered | Fix |
|---|---|---|---|---|
| D1 | Blocker | Logback `%wEx` conversion word | Logging init failed; every web-context test errored | Rewrote `logback-spring.xml`; `%wEx` → `%ex`; fixed the same pattern in `application.yaml` |
| D2 | High | `@Enumerated(EnumType.STRING)` on `Job.misfirePolicy` (a `String`) | Invalid JPA mapping; startup/schema validation risk | Removed the annotation |
| D3 | Low | `JobRun.onCreate` had a no-op `exhaustedAt = null` write and missing defensive defaults for `fencing`/`attemptCount`/`status` | Could mask intent and rely on DB defaults | Removed the no-op; added guarded `if (x == null)` defaults |
| D4 | High | `JobRunService.recordAttemptResult` did not treat `EXHAUSTED` as terminal | Late acks could mutate a terminal run | Terminal check now includes `EXHAUSTED`; ONCE terminal hook added |
| D5 | High | `RunOpsService.retryRun` rejected `EXHAUSTED`; `cancelRun` treated it as non-terminal | Exhausted runs could neither be replayed nor safely cancelled | `EXHAUSTED` allowed for retry; treated as terminal for cancel |
| D6 | Low | `LeaseReconciler` docs/tests said `FAILED` for exhaustion | Broken test assumption + misleading docs | Docs/test aligned on `EXHAUSTED`; `exhaustedAt` asserted |
| D7 | Medium | `WorkerHeartbeat` never registered on startup and heartbeat was unsynchronized | Workers could appear stale until the first scheduled tick; racing sends | `ApplicationReadyEvent` registration (best-effort, logged) + `synchronized` send |
| D8 | High | Misfire threshold defaulted to **0** | Under `SKIP`, every slightly-late tick counted as a misfire and was dropped | Default 60 s in `SchedulingService` and `application.yaml` |

## 4. Missing capabilities (not defects, but required by the phase)

| Capability | Baseline |
|---|---|
| One-time / delayed schedules | Absent; cron only |
| Job-level cancel | Absent (only per-run cancel) |
| `/api` route aliases | Absent (frontend/proxies had to use unprefixed paths) |
| Normalized public status | Absent; clients saw internal enums (`QUEUED`, `EXHAUSTED`, …) |
| ONCE-aware update semantics | Absent; `UpdateJobRequest.scheduleExpression` was `@NotBlank` |

These were implemented after the audit; see `IMPLEMENTATION_STATUS.md`.

## 5. Pre-existing strengths observed

- Durable claim/lease/fencing path with `UNIQUE (job_id, occurrence_key)` and
  `UNIQUE (run_id, attempt_number)`.
- PostgreSQL-backed auth (ADMIN/OPERATOR), revocable opaque Bearer tokens,
  transactional audit trail.
- Testcontainers concurrency ITs (`RunClaimConcurrencyIT`) and auth ITs
  (`AuthFlowIT`).
- React/Vite FlowOps console with 28 vitest tests and Playwright specs.

## 6. Audit conclusion

The system was **functionally close but not green**: the suite could not run to
completion because of a logging configuration bug, and the exhaustion semantics
were inconsistent between code, tests, and documentation. The phase fixed
those, added the missing scheduling/status/cancel/alias capabilities, and
re-verified against a live Docker stack.
