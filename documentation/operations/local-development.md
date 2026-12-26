# Local Development Runbook

## Start / stop

```powershell
Copy-Item .env.example .env   # once; set real secrets, never commit .env
docker compose up -d --build
docker compose ps             # postgres healthy, scheduler + 2 workers Up
docker compose logs -f scheduler worker-1 worker-2
```

URLs: scheduler http://localhost:8080, worker-1 http://localhost:8081,
worker-2 http://localhost:8082, postgres localhost:5432 — unless a native
PostgreSQL service already owns 5432 on your machine: set `DJS_PG_HOST_PORT`
(e.g. `55432`, as in this repo's `.env`) and connect on that host port instead.
All host ports bind to `127.0.0.1` only; containers talk to each other over the
compose network and are unaffected by host-port changes.
Health: `GET /actuator/health` (open). Authenticated APIs accept Bearer tokens
(`POST /auth/login` → `{token}`) or DB-backed Basic — `APP_ADMIN_USER` /
`APP_ADMIN_PASS` (defaults `admin` / `<REDACTED>` — local dev only) is seeded as
the root ADMIN on first boot; open signup adds OPERATOR accounts (`/signup` in
the UI, `POST /auth/signup`).

## Create and inspect a demo job

```powershell
$auth = @{Authorization = "Basic " + [Convert]::ToBase64String(
  [Text.Encoding]::ASCII.GetBytes("admin:<REDACTED>"))}
$body = @{name="demo-health-001"; type="API"; scheduleExpression="0 * * * * *"
  status="ACTIVE"; maxRetries=2; timeoutSeconds=10; timezone="UTC"
  payload='{"url":"http://scheduler:8080/actuator/health","method":"GET"}'} | ConvertTo-Json
Invoke-RestMethod http://localhost:8080/jobs -Method Post `
  -Headers ($auth + @{"Content-Type"="application/json"}) -Body $body
# wait ~75 s for the next minute tick, then:
Invoke-RestMethod http://localhost:8080/executions/job/1 -Headers $auth
```

Cron uses 6 fields (seconds first). Row IDs do not map ordinally to worker
names — check `GET /workers` for the id↔name mapping.

## Runs, attempts, modes

- `GET /runs?jobId=1&page=0&size=20`, `GET /runs/{id}/attempts`.
- `dispatch.mode`: `DISPATCH_MODE=legacy|shadow|durable docker compose up -d scheduler`
  (recreates scheduler only; volume preserved). Default `legacy`.
- Pause jobs before stopping experiments: `PATCH /jobs/{id}/pause`.
  Do NOT `DELETE` jobs that have history (FK has no cascade — pause instead).

## Known operational notes

- A postgres container *recreate* (not volume delete) kills pooled connections;
  HikariCP logs validation warnings once and self-heals. No pool tuning needed.
- Failing legacy jobs refire every 15 s poll (not just per cron slot) because
  `lastExecutedAt` advances only on success.
- Round-robin rotates over DB-list positions; expect alternation, not strict balance.

