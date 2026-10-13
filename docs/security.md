# Security Baseline

## Current controls (verified in code)

- Scheduler APIs (`/jobs`, `/workers`, `/runs`, `/executions`, actuator except
  health/info) require HTTP Basic `ADMIN` (`SecurityConfig` chain 2, stateless,
  CSRF off — API-only, no browsers).
- Worker ingress (`/worker/**`) requires static shared `X-Worker-Token`
  (`SecurityConfig` chain 1) sent by `WorkerClient` on every dispatch.
- Validation errors → 400 with field list; state violations → 409; worker
  transport failures → 502. `AUDIT` logger records job/worker/run mutations
  with secret redaction (`RedactionUtil`: key=value and bearer patterns +
  truncation).
- Executors: API allowlist + metadata/private-range SSRF blocks (payload
  `headers` cannot override identity headers); scripts disabled by default with
  base-dir jail + timeout kill; DB executor read-only (`SELECT/WITH/EXPLAIN`,
  1000-row cap, query timeout) — string checks are defense-in-depth only; the
  real control must be a read-only DB role (see below).

## Production requirements (before durable cutover)

1. **TLS everywhere.** Basic credentials and the worker token are bearer
   secrets — plaintext HTTP is not acceptable beyond localhost/dev.
2. **Strong generated secrets.** Replace all defaults (`admin/admin123`,
   `change-me-worker-token`) via `APP_ADMIN_USER/APP_ADMIN_PASS/WORKER_TOKEN`.
   Never commit `.env` (see `.env.example` + `.dockerignore`/gitignore).
3. **Read-only DB role for workers.** Deploy with a least-privilege role for
   worker profiles; writes stay scheduler-owned. Until per-profile credentials
   land, restrict network access to the database to cluster hosts.
4. **Rotation procedure.** Admin password: change env + rolling restart (one
   scheduler at a time; in-flight polls retry on 401 against the new secret —
   expect transient 401s in logs, no data impact). Worker token: dual-accept
   window is NOT yet implemented — rotation today requires coordinated restart
   of scheduler + workers (stop workers, rotate, start all). Schedule rotation
   in a maintenance window until dual-accept is built.

## Known gaps (deferred with reason)

- No JWT/OAuth2 or per-worker credentials: unjustified at single-tenant scale;
  revisit when multi-user or per-worker revocation is required.
- No rate limiting: add first on `POST /runs/jobs/*/execute` and auth endpoints
  if the API is exposed beyond trusted operators.
- Script sandboxing is cwd + timeout only: keep `worker.scripts.enabled=false`
  unless jobs run in isolated containers with CPU/mem/fs/net limits.
- Exactly-once is NOT promised for external side effects; downstream
  idempotency keys are propagated for HTTP — the reconciler + append-only
  history is the backstop, not prevention.
