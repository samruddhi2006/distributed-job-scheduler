# Product audit â€” independent verification and backlog

> Method: every claim below was reproduced against the actual code, the live
> Docker deployment, or the test suites â€” never trusted from prior summaries.
> Baseline when this audit started: `master`, all work uncommitted, stack
> running from an image built ~1 h earlier. No secrets appear in this report.
> Status marks: **fixed** (this audit), **pre-existing fix** (verified
> present), **open** (accepted risk or future work, with reason).

## 1. Verified healthy (evidence, not trust)

| Area | Evidence |
|---|---|
| Build + unit tests | `./mvnw test`: 204 pass, 0 fail (was 198; +5 throttle, +1 shadow cap) |
| PG concurrency ITs | `./mvnw test -Dci.it=true`: 198 pass incl. 9/9 `RunClaimConcurrencyIT` on Testcontainers PG |
| Frontend | `npm run lint` (warnings only), vitest 25/25, `tsc` + `vite build` clean; **FlowOps** dark-first observability redesign (new `styles.css` token system, dependency-free `charts.tsx`/`icons.tsx`), image builds |
| Browser E2E | Playwright 7/7 through nginx `:3000` (login, createâ†’triggerâ†’inspect, validation, auth redirect, signup/promote/disable) against the rebuilt durable-mode stack |
| Live deployment matches tree | `/jobs?page&size` paged 200, `/runs/attempts` 200, `/monitoring/summary` reconciles with DB, `/users` 200, unauth 401, Flyway V1â€“V9 all `success`, `dispatch.mode=durable` default |
| Auth baseline (at audit time) | Basic-only single ADMIN (BCrypt), worker token constant-time + rotation, no user table. Superseded by the V9 accounts model â€” see Â§5 |
| No TODO/FIXME/placeholder code in `src/main`; no dead controller routes; openapi duplicate path key fixed |

## 2. Backlog â€” fixed in this audit

| # | Severity | Finding (evidence) | Root cause | Fix (files) | Tests | Remaining risk |
|---|---|---|---|---|---|---|
| A1 | High | `GET /runs*` 500 on real PG (`42P18` null enum bind) â€” caught by E2E, invisible to H2-style unit tests | `(:x is null or â€¦)` JPQL binds null enums PG can't type | Null-safe JPA Specifications for run/attempt/job/worker search | controller contracts + live curl 200 | None known; pattern banned going forward |
| A2 | High | Legacy manual triggers re-executed every 15 s (observed live: 1 trigger â†’ 3 `COMPLETED`) | RetryPoller dispatched without advancing the `JobRun` row | `consumeLegacyDispatch()` clears `nextAttemptAt` post-dispatch | 2 unit tests | Crash between dispatch and consume still re-fires once (documented at-least-once) |
| A3 | High | nginx cached scheduler IP â†’ 502s after container recreation (observed live) | static `proxy_pass` resolves once at startup | runtime Docker-DNS resolver + explicit `/api` rewrite (variables skip prefix rewriting â€” second live bug in the same file) | curl 200 + E2E 3/3 | None; CI smoke now covers `:3000/api` implicitly via E2E |
| A4 | Medium | Shadow mode grows unbounded `QUEUED` rows (code reading: never dispatched, one per slot) | no bound on shadow materialization | per-job cap `scheduler.shadow-max-queued:20` + warn log | new cap test | Cap is per-job; 10k jobs Ã— 20 rows is bounded but large â€” acceptable for a staging-only mode |
| A5 | Medium | `leaseToken` served in `GET /runs/{id}/attempts` (fencing secret in history API) | DTO carried the entity field | field + mapping removed (openapi.yaml already omitted it â€” code now matches docs) | contract suites green; frontend never consumed it | `JobRunResponse.fencing` still exposed deliberately (admin-only, documented) |
| A6 | Medium | No brute-force protection on Basic/worker-token endpoints | no throttle existed | `AuthThrottleFilter` + `LoginAttemptTracker` (typo-tolerant delays, 429 past 100 fails/5 min, loopback never banned, health probes exempt, XFF-aware) | 5 tracker unit tests | Determined distributed guessing still possible; revisit with WAF/fail2ban if exposed beyond trusted operators |
| A7 | High | Overlap-safe claim mutually deferred with â‰¥2 QUEUED runs (both claimants rolled back â€” nothing could ever dispatch; caught by the new cross-instance IT, logs showed twin "Overlap race lost") | Sibling check counted QUEUED rows as blockers | Check RUNNING holders only; QUEUED siblings wait their turn and serialize behind the winner | `competingSchedulersEnforceOverlapAcrossInstances` (exactly-one-RUNNING under race) | Loser spins per-tick until winner completes (correct serialization, visible in logs) |
| A8 | Medium | Audit page was an honest placeholder; audit events reached only the log stream (no durable trail, no API) | audit was log-only by original scope | V8 `audit_events` + same-transaction persistence in `AuditService` + `GET /audit` (paged, exact-match filters) + request-ID correlation (`RequestIdFilter`, log pattern) + real Audit page with filters and resource deep-links | 10 service + 4 controller + 3 filter tests; E2E asserts job.create/run.trigger rows | detail is redacted+truncated by design; heartbeat/read traffic is not audited (mutations only) |

## 3. Backlog â€” verified pre-existing fixes (kept, not re-broken)

Overlap-safe claim (job-row lock + self-excluding re-check), bounded reconciler
with exhaustion + backoff + per-run transactions, fencing-guarded
duplicate-safe acks, row-locked renewals, legacy poll bounds, stale-worker
exclusion, UTC-normalized `from`/`to`, envelope-consistent errors
(400/404/405/409, no phantom 503), worker upsert 201/200, V6 CHECKs, per-call
DB timeouts, hardened SQL validator, configurable schedulerâ†’worker scheme,
fail-closed secrets option, dead executor bean removed, short worker
transactions, sanitized `/monitoring/summary`, global `/runs/attempts`.

## 4. Backlog â€” open (conscious scope decisions)

| # | Severity | Item | Rationale / trigger to revisit |
|---|---|---|---|
| O1 | ~~Low~~ | ~~No public signup; single env-provisioned admin~~ **RESOLVED (user-directed):** V9 accounts â€” signup creates OPERATORs, first account is ADMIN, env admin seeded as root, `app.auth.allow-signup` toggle | Invitation flow / tenant isolation still future work if ever multi-tenant |
| O2 | ~~Low~~ | ~~HTTP Basic instead of session cookies~~ **RESOLVED (user-directed):** opaque Bearer session tokens (hashed at rest, TTL, revocable) alongside DB-backed Basic; no cookies, so no CSRF surface added | Revisit only for SSO/federation |
| O3 | ~~Low~~ | ~~Password change = env change + rolling restart~~ **RESOLVED (user-directed):** in-app change-password revokes other sessions; env value only seeds first boot + break-glass reset (`app.auth.admin-reset-on-boot`) | â€” |
| O4 | Medium | Script executor is NOT a sandbox (disabled by default) | Real isolation needs containers/gVisor; documented, never claimed otherwise |
| O5 | Medium | DNS-rebinding TOCTOU + redirect targets not re-validated | Documented residual; strict sites use tight allowlist + `Idempotency-Key` downstreams |
| O6 | Low | `GET /runs/{id}/attempts` unpaged | Bounded by `maxAttempts`; documented |
| O8 | ~~Low~~ | ~~Durable is not the default (no 48 h soak observed)~~ **RESOLVED (user-directed):** default `dispatch.mode` is now `durable` (opt out with `DISPATCH_MODE=legacy`); durable-mode executors, heartbeats, monitoring and audit verified live. Still no 48 h soak â€” `documentation/cutover.md` checklists stand for production promotion |
| O9 | Low | Per-run attempt list in `JobDetail` shows latest 10, no pager | Minor UX; attempts page covers global paging |

## 5. Authentication & account model (decision record â€” updated)

> Last updated by the user-directed signup/auth/authorization work (V9,
> `AuthFlowIT`, `e2e/auth.spec.ts`). The earlier single-admin record is kept in
> the resolved O1â€“O3 rows above.

- **Mechanism today:** DB accounts (`app_users`, V9) with BCrypt hashes and
  roles `ADMIN`/`OPERATOR`; HTTP Basic resolved against the DB for scripts;
  opaque Bearer tokens (256-bit, SHA-256 at rest, TTL default 12 h, revoked on
  logout/password change/disable) for the dashboard; worker shared token
  unchanged. Stateless, no cookies, no CSRF surface.
- **How a user gets access:** signup (`app.auth.allow-signup`, default true)
  creates OPERATORs; the FIRST account on an empty DB becomes ADMIN so a fresh
  deployment is never locked out; the env admin
  (`APP_ADMIN_USER`/`APP_ADMIN_PASS`) is seeded as root ADMIN by
  `AuthBootstrap`. Admins manage roles/enablement in Users or via
  `PATCH /users/{id}` (self-demote/self-disable â†’ 409).
- **Authorization:** enforced per request in `SecurityConfig` and proven by
  `AuthFlowIT`: reads + run operations (trigger/retry/rerun/cancel) for both
  roles; job mutations, worker mutations, `/users`, `/audit` for ADMIN. The
  dashboard mirrors this cosmetically (hidden buttons, AdminOnly routes) â€”
  never as the control.
- **Failure/edge behavior:** wrong credentials â†’ uniform 401 envelope (timing-
  equalized for unknown users, never which half was wrong); disabled account â†’
  403 with reason at login / instant 401 on existing sessions; throttled
  guessing â†’ delays then 429 (loopback exempt); refresh requires re-login
  (tokens are memory-only in the browser â€” never localStorage); password
  recovery = break-glass `app.auth.admin-reset-on-boot=true` + restart (no
  reset-email infrastructure to attack).
- **Auditability:** user.signup/login/password_change/role_change/enable/
  disable/admin_reset/seed are all durable audit rows, same-transaction.

