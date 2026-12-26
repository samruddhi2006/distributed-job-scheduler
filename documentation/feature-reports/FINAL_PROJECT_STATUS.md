# Final Project Status

**Date:** 2026-12-14
**Scope:** the build phase covering correctness fixes, one-time/delayed
scheduling, `/api` aliases, normalized public status, job cancellation,
frontend integration, documentation, and acceptance verification.

## Verdict

> **COMPLETE AND VERIFIED for the implemented scope on a single-host Docker
> Compose deployment.**
>
> This verdict is backed by executed evidence below, not by intent. It does
> **not** claim multi-host production validation, chaos/soak benchmarks, or
> features listed as deliberate limitations in `KNOWN_ISSUES.md`.

## 1. Acceptance evidence (executed)

| # | Criterion | Evidence | Result |
|---|---|---|---|
| A1 | Backend compiles and all tests pass | `.\mvnw.cmd -B verify "-Dci.it=true"` | 307 tests, 0 failures/errors/skipped, BUILD SUCCESS |
| A2 | PostgreSQL/Flyway chain through V13 works on an empty DB | Testcontainers + `OneTimeSchedulingIT.flywayV13Adds…` | 13/13 migrations `success=t`; V13 columns/nullability asserted |
| A3 | One-time job created and executed | Live ONCE `delay=5` REST smoke | run `SUCCEEDED` 1/4, job `COMPLETED`, public `COMPLETED` |
| A4 | Delayed run survives a scheduler restart | `docker compose restart scheduler` | run stayed `QUEUED`, identical `nextAttemptAt`, same id |
| A5 | Job cancellation works | `POST /api/jobs/{id}/cancel` | `cancelledQueued=1`, job `PAUSED` |
| A6 | `/api` aliases reach the same handlers and stay protected | `JobControllerTest`, `ApiPathAliasFilterTest`, live alias smoke | 201 create, 200 cancel, unauthenticated → 401 |
| A7 | Normalized public status exposed | `StatusMapperTest`, `OneTimeSchedulingIT`, live smoke | `PENDING` → `COMPLETED` observed |
| A8 | Frontend builds and unit tests pass | `npm run build`, `npm test`, `npm run lint` | build OK, 28/28 vitest, 0 lint errors |
| A9 | Browser E2E works against the real topology | `npx playwright test` with Compose up | 7/7 pass |
| A10 | Full stack healthy | `docker compose up -d --build` | postgres/scheduler/worker-1/worker-2/frontend up; health/UP, frontend 200 |

## 2. What is verified vs. not

### Verified

- Durable run/attempt model, claim/lease/fencing, retries, reconciliation
  (unit + `RunClaimConcurrencyIT`).
- Auth/roles/tokens (`AuthFlowIT`).
- One-time and delayed scheduling end-to-end (IT + live smoke + restart).
- Job cancel, queued-run cancellation, RUNNING cancel signalling.
- `/api` aliases and auth parity.
- Public status mapping for jobs and runs.
- Frontend type integration, production build, unit tests, browser E2E.
- V13 additive migration and schema shape CHECKs.

### Not verified in this phase

- `/actuator/prometheus` metric content spot-check (unit-tested only).
- Chaos, performance, soak, or multi-host/failure-injection runs.
- Browser E2E of the new ONCE form and job-cancel button (endpoints are
  covered; only 2 Playwright specs exist).
- Multi-tenant/service-account requirements (deferred by decision).

These are tracked in `docs/KNOWN_ISSUES.md`, not waved away.

## 3. Delivered changes

- **Scheduling:** `ScheduleType` (CRON/ONCE), V13 migration, `runAt`/`delay`
  validation, durable single run in the job transaction, ONCE skip in the cron
  evaluator, 60 s misfire default.
- **Status:** `PublicStatus` + `StatusMapper`; `publicStatus` on job/run
  responses and as a search filter.
- **Operations:** `POST /jobs/{id}/cancel` with `CancelJobResponse`;
  `EXHAUSTED` treated as first-class terminal/retryable state.
- **Routing:** `ApiPathAliasFilter` (pre-security `/api` → canonical) +
  `/api` security matchers.
- **Reliability fixes:** Logback `%wEx`, invalid JPA mapping, ONCE-safe update,
  heartbeat startup/synchronization.
- **Frontend:** ONCE scheduling UI, public-status badges/filters, job cancel
  action, updated API types.
- **Docs:** reconciled `scheduling`, `invariants`, `api`, `openapi`, `testing`,
  `architecture`, `gap-analysis`, `README`, `execute`; added
  `INITIAL_PROJECT_AUDIT`, `DATABASE_DESIGN`, `IMPLEMENTATION_STATUS`,
  `KNOWN_ISSUES`, and this report.

## 4. Residual risk statement

The highest remaining risks are operational rather than correctness-based:
thin browser coverage for the newest UI controls, absence of chaos/perf
evidence, and single-host-only validation. The durable correctness core is
covered by PostgreSQL-backed concurrency tests and a live restart test. No
claim of exactly-once external side effects is made; the system remains
at-least-once with idempotency support.

## 5. Reproduce the verdict

```powershell
# backend (Docker required for ITs)
.\mvnw.cmd -B test
.\mvnw.cmd -B verify "-Dci.it=true"

# frontend
cd frontend
npm run lint; npm test; npm run build
cd ..

# full stack + browser E2E
docker compose up -d --build
cd frontend; npx playwright test; cd ..
docker compose down -v
```
