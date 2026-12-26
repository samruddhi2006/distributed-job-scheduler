# Security Baseline

## Current controls (verified in code)

- **Human authentication is DB-backed** (`app_users`, V9): BCrypt password
  hashes, roles `ADMIN` / `OPERATOR`, accounts individually disableable.
  `SecurityConfig` chain 2 is stateless + CSRF-off (API-only, no browser
  sessions) and accepts two credential types:
  - **HTTP Basic** for scripts/back-compat — resolved against `app_users` by
    `DbUserDetailsProvider` (the env admin is seeded into the DB on first boot,
    so the DB is authoritative afterwards).
  - **Opaque Bearer session tokens** for the dashboard — 256-bit random, only
    the SHA-256 hash persisted (`auth_tokens`), TTL
    `app.auth.token-ttl-hours` (default 12 h), revoked on logout, password
    change (all other sessions) and account disable. A present-but-invalid
    Bearer token is a 401 envelope; raw tokens never touch logs or the DB.
- **Role matrix** (enforced per request; baseline matrix verified by
  `AuthFlowIT`): GET everywhere + `POST /runs/**` (trigger/retry/rerun/cancel)
  -> ADMIN or OPERATOR; job mutations, `/workers` mutations, `/users`, `/audit`
  -> ADMIN. **Exception (Feature 6):** `POST /runs/{id}/retry` with
  `overrideExhausted=true` (or extending any exhausted budget) is ADMIN-only;
  OPERATOR attempts return 403, enforced inside `RunOpsService` and mirrored
  with admin-only UI controls. The dashboard mirrors roles with role-gated UI,
  but the server is the enforcement point. `/auth/signup` + `/auth/login` are
  open; `/auth/me`, `/auth/logout`, `/auth/change-password` need any
  authenticated user.
- **Account lifecycle**: env admin (`APP_ADMIN_USER/APP_ADMIN_PASS`) is seeded
  as the first ADMIN when `app_users` is empty (`AuthBootstrap`). Signup
  (`app.auth.allow-signup`, default true) creates OPERATORs; if signups arrive
  before any account exists the FIRST account becomes ADMIN so the console is
  never locked out. Break-glass: `app.auth.admin-reset-on-boot=true` forces the
  env admin's password back on boot and revokes its sessions (leave off).
  Registration races are guarded by a unique lower(username) index (409).
  Login is timing-equalized for unknown usernames and every auth event
  (signup/login/password change/role change/enable/disable/admin reset/seed)
  lands on the durable audit trail.
- Worker ingress (`/worker/**`) requires `X-Worker-Token`
  (`SecurityConfig` chain 1) sent by `WorkerClient` on every dispatch.
  Comparison is constant-time (`MessageDigest.isEqual` per accepted token) and
  the rejection is identical for missing/wrong/retired tokens.
- Validation errors → 400 with field list; state violations → 409; worker
  transport failures → 502. Audited mutations (job create/update/delete/pause/
  resume/cancel, run trigger/retry/rerun/cancel, worker register/deregister/
  drain/enable/disable) are recorded to the durable `audit_events` table
  (`GET /audit`, V8) and the `AUDIT` logger with secret redaction
  (`RedactionUtil`: key=value and bearer patterns + truncation). Retry override
  reasons are additionally sanitized by `FailureClassifier` (stack frames
  stripped, token/password/secret/URL-userinfo redacted, max 300 chars) before
  audit/response. Attempt errors and dead-letter reasons stored/returned are
  similarly sanitized and bounded by `retry.max-error-length` (default 512);
  API responses never expose `leaseToken`, and metrics use only bounded
  category/decision labels. Durability: the row commits in the same transaction
  as the mutation — no audit row without the change, no change without the row.
  Every response carries `X-Request-Id` (safe inbound values propagated), which
  also appears in logs and on audit rows for correlation.
- Executors: API allowlist + metadata/private-range SSRF blocks (payload
  `headers` cannot override identity headers); scripts disabled by default with
  base-dir jail + timeout kill; DB executor read-only (`SELECT/WITH/EXPLAIN`,
  1000-row cap, query timeout) — string checks are defense-in-depth only; the
  real control must be a read-only DB role (see below).

## Production requirements (before durable cutover)

1. **TLS everywhere.** Basic credentials and the worker token are bearer
   secrets — plaintext HTTP is not acceptable beyond localhost/dev. Set
   `WORKER_HTTP_SCHEME=https` for scheduler→worker calls (unsupported values
   fail fast at startup); alternatively terminate TLS at a reverse proxy and
   document the cluster-internal HTTP boundary.
2. **Strong generated secrets.** Replace all defaults (`admin/admin123`,
   `change-me-worker-token`) via `APP_ADMIN_USER/APP_ADMIN_PASS/WORKER_TOKEN`.
   Never commit `.env` (see `.env.example` + `.dockerignore`/gitignore).
   Boot logs a warning for every default still in use; set
   `REQUIRE_STRONG_SECRETS=true` (`app.secrets.require-strong`) to fail
   startup instead — required in production.
3. **Read-only DB role for workers.** Deploy with a least-privilege role for
   worker profiles; writes stay scheduler-owned. Until per-profile credentials
   land, restrict network access to the database to cluster hosts. Compose
   already binds every published port to loopback (`127.0.0.1:port`) so
   PostgreSQL, workers, scheduler, and the dashboard are not LAN-reachable by
   default; remove the prefix only behind a firewall you control.
4. **Rotation procedure.** Admin password: change it in-app (Settings →
    Change password, or `POST /auth/change-password`) — every other session is
    revoked, the current one survives. The env `APP_ADMIN_PASS` only matters
    for first-boot seeding and the documented break-glass reset; changing it
    does NOT change a live account. Account offboarding: disable the user
    (`PATCH /users/{id}`) — sessions die immediately. Worker token: dual-accept is
    implemented — `WORKER_TOKEN` accepts a comma-separated list, so deploy the
    new token everywhere alongside the old one, verify dispatches succeed, then
    remove the old value and redeploy. A removed token is rejected exactly like
    a wrong one (tested). Per-worker credentials remain deferred: issuance
    would require a secret-distribution flow and plaintext availability at
    dispatch time; the rotating shared token meets the current single-tenant
    scope (see threat model below).

## Known gaps (deferred with reason)

- No JWT/OAuth2 or per-worker credentials: opaque revocable session tokens
  (V9) cover the multi-user case without a token-format dependency; revisit
  when SSO/federation or per-worker revocation is required.
- Brute-force throttle is implemented (`AuthThrottleFilter` +
  `LoginAttemptTracker`, unit-tested): typo-tolerant delays, then HTTP 429
  past 100 failures/5 min per client key (first `X-Forwarded-For` entry, else
  remote address — correct behind the bundled nginx). Loopback is never
  rejected; health probes are exempt. If exposed beyond trusted operators,
  add WAF/fail2ban in front rather than weakening this.
- Script sandboxing is cwd + timeout only: keep `worker.scripts.enabled=false`
  unless jobs run in isolated containers with CPU/mem/fs/net limits.
- Exactly-once is NOT promised for external side effects; downstream
  idempotency keys are propagated for HTTP — the reconciler + append-only
  history is the backstop, not prevention.
