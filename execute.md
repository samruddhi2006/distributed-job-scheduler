# Execute — run everything in order, step by step

This is the single ordered guide to build, test, run, verify, and operate the
whole system (backend + workers + database + frontend). Follow it top to
bottom on a fresh machine and everything works. Plain words, exact commands,
no assumed knowledge beyond "you can open a terminal".

> Repository root in every command below is the folder that contains
> `docker-compose.yml`, `pom.xml` and `frontend/`.

---

## 0. What you are about to run (30-second version)

```
You (browser :3000)
  → frontend (nginx: serves the UI, forwards /api/* to the scheduler)
  → scheduler (:8080: decides WHEN work runs, tracks every run in Postgres)
  → workers (:8081/:8082: do the actual work: HTTP calls, SQL, scripts)
  → PostgreSQL (:5432: the single source of truth both profiles share)
```

One Docker image, two personalities: the same jar runs as **scheduler**
(`SPRING_PROFILES_ACTIVE=scheduler`) or **worker** (`...=worker`).
Compose runs 1 database + 1 scheduler + 2 workers + 1 frontend.

---

## 1. Prerequisites (install once)

| Tool | Version used | Check |
|---|---|---|
| Docker Desktop (Compose v2) | 29.x | `docker compose version` |
| Java (only for local backend dev) | 17 (Temurin) | `java -version` |
| Node.js (only for local frontend dev) | 24 | `node --version` |
| curl | any | `curl --version` |

No paid services. No cloud accounts. Everything runs on localhost.

---

## 2. First boot with Docker (the normal way to run it)

**Step 1 — secrets and the first admin account.** Accounts live in the
database (V9 `app_users`): BCrypt hashes, two roles (`ADMIN`, `OPERATOR`).
The environment admin below is seeded as the first ADMIN on first boot; after
that the DB is authoritative. Signup is open by default
(`ALLOW_SIGNUP=false` to close it) and creates OPERATORs — and if signups
arrive before any account exists, the FIRST account becomes ADMIN so a fresh
deployment is never locked out. Never commit the real file (git-ignored).

```powershell
Copy-Item .env.example .env
# then edit .env with GENERATED values, e.g.:
#   DB_PASS=<32+ random chars>
#   APP_ADMIN_USER=ops-admin            # seeded root admin (first boot only)
#   APP_ADMIN_PASS=<20+ random chars>   # never admin123 outside localhost
#   WORKER_TOKEN=<32+ random chars>     # never change-me-worker-token
#   REQUIRE_STRONG_SECRETS=true         # fail startup on shipped defaults
# optional: DISPATCH_MODE (legacy|shadow|durable, default durable),
#   WORKER_HTTP_SCHEME (http|https — https in production),
#   ALLOW_SIGNUP (default true), AUTH_TOKEN_TTL_HOURS (default 12),
#   ADMIN_RESET_ON_BOOT (default false — break-glass, see below)
```

First login: open http://localhost:3000, sign in with those values. Wrong
credentials give a plain 401 (never hints which half was wrong); hammering
the login is first delayed, then answered 429 (see §8 throttling note).
**Change the password** in the app (Settings → Change password, or
`POST /auth/change-password`) — every other session is revoked, the current
one keeps working; the `APP_ADMIN_PASS` env value only matters for first-boot
seeding. **Locked out?** Set `ADMIN_RESET_ON_BOOT=true` in `.env`, restart the
scheduler once (it resets the env admin's password and revokes its sessions,
audited as `user.admin_reset`), sign in, change the password, then set the
flag back to false. There is no reset-email backdoor by design.

**Step 2 — build and start everything.**

```powershell
docker compose up -d --build
```

**Step 3 — wait for healthy, then prove it.**

```powershell
# scheduler API (200 = alive; DB migrated V1-V14 automatically by Flyway)
curl.exe http://localhost:8080/actuator/health
# dashboard (HTML page)
curl.exe http://localhost:3000/
```

**Step 4 — open the product.**

- Dashboard: http://localhost:3000 → sign in with your `APP_ADMIN_*` values
  (defaults `admin` / `admin123` only if you left them).
- Scheduler API: http://localhost:8080 (same credentials, HTTP Basic).

**Step 5 — run your first job end to end (copy-paste).**

```powershell
$b64 = [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes("admin:admin123"))
$h = @{ Authorization = "Basic $b64" }

# 1. create an API job that calls the scheduler's own health endpoint
$job = Invoke-RestMethod http://localhost:8080/jobs -Method Post -Headers $h `
  -ContentType application/json `
  -Body '{"name":"health-check","type":"API","scheduleExpression":"0 0 12 25 12 *","status":"ACTIVE","payload":"{\"url\":\"http://scheduler:8080/actuator/health\",\"method\":\"GET\"}"}'
$job.data.id   # remember this number, e.g. 7

# 1b. one-time / delayed job: fires exactly once, run is persisted immediately
$once = Invoke-RestMethod http://localhost:8080/jobs -Method Post -Headers $h `
  -ContentType application/json `
  -Body '{"name":"one-shot","type":"API","status":"ACTIVE","scheduleType":"ONCE","delay":60,"payload":"{\"url\":\"http://scheduler:8080/actuator/health\",\"method\":\"GET\"}"}'
$once.data.id; $once.data.runAt; $once.data.publicStatus   # PENDING (fires in ~60 s)
# cancel it before it fires:
Invoke-RestMethod "http://localhost:8080/jobs/$($once.data.id)/cancel" -Method Post -Headers $h

# 2. trigger it now (outside its yearly schedule)
$run = Invoke-RestMethod http://localhost:8080/runs/jobs/7/execute -Method Post -Headers $h `
  -ContentType application/json -Body '{}'
$run.data.id   # e.g. 109, status QUEUED

# 3. wait one poll tick (~15 s + dispatch), then look at history
Start-Sleep -Seconds 40
(Invoke-RestMethod http://localhost:8080/executions/job/7 -Headers $h).data |
  Select-Object id, status, attemptNumber

# 4. dashboard numbers (queue depth, workers, dispatch mode)
(Invoke-RestMethod http://localhost:8080/monitoring/summary -Headers $h).data |
  Select-Object jobsTotal, queuedRuns, runningRuns, workersActive, dispatchMode
```

Expected: one `COMPLETED` execution, `workersActive = 2`, your run visible at
`http://localhost:3000/runs/<id>`.

**Step 6 — stop (data stays in the `pgdata` volume) or wipe.**

```powershell
docker compose down        # stop, keep database
docker compose down -v     # stop AND delete all data (fresh next boot)
```

---

## 3. Backend development loop (no Docker needed except tests)

```powershell
./mvnw test                        # unit tests (integration ITs self-skip)
./mvnw test '-Dci.it=true'         # + PostgreSQL-backed concurrency ITs (needs Docker daemon)
./mvnw -q package -DskipTests       # build the jar → target/*.jar
```

Run one profile locally (needs a Postgres at `DB_URL`, e.g. the compose one):

```powershell
$env:SPRING_PROFILES_ACTIVE = 'scheduler'; ./mvnw spring-boot:run   # :8080
$env:SPRING_PROFILES_ACTIVE = 'worker'; ./mvnw spring-boot:run      # :8081
```

---

## 4. Frontend development loop

```powershell
cd frontend
npm install          # first time only
npm run dev          # UI at http://localhost:5173, /api proxied to :8080
npm run lint         # oxlint, must be error-free
npm test             # vitest unit/component tests
npm run build        # tsc + production bundle into dist/
npx playwright test  # browser E2E (needs the compose stack UP; see §6)
```

Production image is built from `frontend/` (`node:24 build → nginx serve +
`/api` proxy). No `.env` values are baked in — the browser uses same-origin
`/api`, so credentials never cross origins.

---

## 5. What runs where (ports and profiles)

| Service | URL | Profile / image | Notes |
|---|---|---|---|
| PostgreSQL 16 | `localhost:5432` (override: `DJS_PG_HOST_PORT` in `.env`, e.g. `55432` when a native service owns 5432) | `postgres:16`, volume `pgdata` | Flyway migrates V1-V13 on boot |
| scheduler | `localhost:8080` | same jar, `scheduler` | REST API + polls + reconciler |
| worker-1 | `localhost:8081` | same jar, `worker` | executes jobs |
| worker-2 | `localhost:8082`→8081 | same jar, `worker` | second capacity + failover target |
| frontend | `localhost:3000` | nginx + static bundle | `/api/*` → `scheduler:8080` |

Health: `GET /actuator/health` (open), `GET /monitoring/summary` (any signed-in
role — what the dashboard polls), `GET /actuator/prometheus` (admin, raw
metrics), `GET /audit` (admin, durable audit trail).

---

## 6. Full verification before you call it done (the release gate)

Run in this order; every line must pass:

```powershell
# 1. backend: units + Postgres concurrency ITs (claim races, reconciler,
#    backoff, cancel convergence, lease renewal, pagination contracts)
./mvnw test '-Dci.it=true'

# 2. frontend: lint + unit + production build
cd frontend; npm run lint; npm test; npm run build; cd ..

# 3. whole system fresh (also proves V1-V13 migrations on an empty DB)
docker compose down -v
docker compose up -d --build
# wait for: curl.exe http://localhost:8080/actuator/health  → 200
#    (if 5432 is taken by a native PostgreSQL service, set DJS_PG_HOST_PORT in
#     .env — containers talk over the compose network either way)

# 4. browser E2E through the real nginx topology
cd frontend; npx playwright test; cd ..

# 5. live spot-checks (job → trigger → COMPLETED, cancel converges,
#    /monitoring/summary reconciles with the DB) — see §2 Step 5
#    GET /audit shows the mutations from step 5 with actor=admin and a
#    requestId that also appears in the scheduler logs
```

CI (`.github/workflows/ci.yml`) runs the same gates: backend `verify`,
frontend lint/test/build, compose smoke, then Playwright E2E, then teardown.

---

## 7. Switching execution modes (cutover, in order)

Default is `dispatch.mode=durable` (the run/attempt engine executes work; set
`DISPATCH_MODE=legacy` to fall back to the old `job_execution` table).

1. **Observe first:** `DISPATCH_MODE=shadow` — the new engine materializes
   `job_run` rows and logs `Shadow compare:` lines but never executes.
   `job_attempt` must stay empty for the whole window (check with
   `GET /runs/{id}/attempts`).
2. **Soak ≥24 h** including one scheduler restart; watch
   `scheduler.queue.oldest_due_age_seconds`, `scheduler.leases.recovered`,
   `scheduler.acks.rejected` (all ~0 expected).
3. **Cut over:** `DISPATCH_MODE=durable` — only the run/attempt model
   dispatches. Within two poll ticks: zero new `job_execution` rows, runs move
   `QUEUED → RUNNING → SUCCEEDED/FAILED` with fencing +1 per claim.
4. **Drills (staging):** kill a worker mid-run (expect `TIMED_OUT` + requeue +
   completion by the other worker), pause the scheduler 5 min (expect a single
   latest-only catch-up, never a flood), cancel a `RUNNING` run (expect
   convergence to `CANCELLED`).
5. **Rollback any time:** set `DISPATCH_MODE` back and restart. History tables
   are never deleted. In-flight durable runs stay as audit rows; re-trigger or
   `POST /runs/{id}/retry` after re-enabling durable mode. Full checklist:
   `docs/cutover.md`.

---

## 8. Operating it (daily commands)

```powershell
# pause a misbehaving job (stops new slots; queued durable runs wait)
Invoke-RestMethod http://localhost:8080/jobs/<id>/pause -Method Patch -Headers $h

# retry one failed run (same logical run, new attempt)
Invoke-RestMethod http://localhost:8080/runs/<id>/retry -Method Post -Headers $h

# rerun as a brand-new logical run (source untouched)
Invoke-RestMethod http://localhost:8080/runs/<id>/rerun -Method Post -Headers $h

# cancel a whole job (pauses it, durably cancels QUEUED runs, signals RUNNING)
Invoke-RestMethod http://localhost:8080/jobs/<id>/cancel -Method Post -Headers $h

# cancel (QUEUED stops now; RUNNING converges — side effects may still finish)
Invoke-RestMethod http://localhost:8080/runs/<id>/cancel -Method Post -Headers $h

# rotate the worker token with zero downtime (comma = dual-accept):
# 1. set WORKER_TOKEN="<old>,<new>" everywhere, restart
# 2. verify dispatches succeed
# 3. set WORKER_TOKEN="<new>", restart again

# back up before every upgrade
docker compose exec postgres pg_dump -U postgres job_scheduler > backup.sql
```

Alert starting points and incident recipes (stuck leases, worker outage,
retry storms, duplicate-execution reports, scheduler restart, bad cron):
`docs/operations.md`. Security baseline (TLS, secrets, least privilege):
`docs/security.md`. Every endpoint with examples: `docs/api.md` +
`docs/openapi.yaml`.

---

## 9. When something looks wrong (fast triage, in order)

1. `docker compose ps` — is everything `Up`? Is postgres `Healthy`?
2. `curl.exe http://localhost:8080/actuator/health` — 200?
3. `docker logs distributed-job-scheduler-scheduler-1 --tail 50` — poll/claim
   lines? `ERROR` with `run <id>` = per-run containment (that run retries next
   tick; the loop survives one poisoned row by design).
4. Queue stuck? `GET /monitoring/summary` → `queuedRuns` + `oldestDueAgeSeconds`.
   Runs stuck `RUNNING` past lease (60 s)? The reconciler requeues within ~30 s
   automatically — do NOT flip statuses by hand; `POST /runs/{id}/cancel`
   converges safely.
5. Frontend shows login again after refresh? Normal: the session token lives
   in memory only — sign in again (nothing is ever stored in the browser).
   Users/roles misbehaving? `GET /users` (admin) or the `user.*` audit rows
   show who changed what; disabling a user kills their sessions instantly.
6. `GET /api/*` → 502 from `:3000`? The nginx→scheduler proxy re-resolves DNS
   per request; 502 means the scheduler container itself is down — go to step 1.

---

## 10. Design docs (read next, in this order)

1. `docs/architecture.md` — the whole system in plain words with diagrams.
2. `docs/invariants.md` — the guarantees that must always hold (I1–I4).
3. `docs/api.md` + `docs/openapi.yaml` — every endpoint and its contract.
4. `docs/cutover.md` — legacy/shadow/durable modes and the switch-over plan.
5. `docs/operations.md`, `docs/security.md` — runbook and threat baseline.
6. `README.md` (top) — project status and pointers.
