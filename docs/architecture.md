# Architecture — the whole system in plain words

> Companion to `execute.md` (how to run it) and `docs/invariants.md` (the
> guarantees). No jargon without an explanation. Diagrams are ASCII so they
> render everywhere.

---

## 1. The one-paragraph version

A user defines **jobs** ("call this URL every 5 minutes"). A **scheduler**
watches the clock, and when a job is due it hands the work to a **worker**
over HTTP. The worker does the work (HTTP call, SQL query, or script) and
reports back. Every handoff and every outcome is written to **PostgreSQL**,
so restarts, crashes, and duplicate messages are all recoverable. A **React +
TypeScript console (FlowOps)** shows jobs, runs, workers, and health — it only
ever reads what the database persisted, never guesses.

---

## 2. The boxes and wires

```
┌──────────┐      ┌───────────────────┐      ┌───────────────────┐
│ Browser  │─────▶│     frontend      │      │   PostgreSQL 16   │
│ :3000 UI │      │ nginx + static JS │      │  single source    │
└──────────┘      │  /api/* ──┐       │      │  of truth         │
                  └───────────┼───────┘      └─────────▲─────────┘
                              │                        │ (shared DB)
                              ▼                        │
                  ┌───────────────────┐      ┌─────────┴─────────┐
                  │    scheduler      │─────▶│   worker-1 :8081  │
                  │ :8080  decides    │ HTTP │   worker-2 :8082  │
                  │ WHEN + tracks     │ POST │   do the work     │
                  └───────────────────┘      └───────────────────┘
```

- **One jar, two personalities.** The same Java binary runs with
  `SPRING_PROFILES_ACTIVE=scheduler` (REST API, clock loops, reconciliation)
  or `=worker` (executes jobs, renews leases). Compose runs 1 scheduler + 2
  workers + 1 database + 1 frontend.
- **The database is the boss.** Schedulers coordinate through Postgres rows,
  locks, and unique constraints — never through in-memory agreement. Any
  scheduler or worker can die at any moment and the system recovers from the
  rows it left behind.
- **The frontend never touches the database or the workers.** Browser →
  same-origin `/api` (nginx forwards to the scheduler) → scheduler. The worker
  endpoint (`POST /worker/executions`) only accepts the worker token, which
  the browser never sees.

---

## 3. The data: five tables that matter

```
jobs  ──1───∞──▶  job_run  ──1───∞──▶  job_attempt
 (the recipe)      (one scheduled      (one physical try,
                    occurrence)         append-only history)

workers ──1───∞──▶ job_run.owner_worker_id   (who holds the lease)
workers ──1───∞──▶ job_attempt.worker_id     (who tried)

job_execution  (legacy history, read-only in durable mode)
shedlock       (which scheduler tick runs where — efficiency only)
audit_events   (durable trail: mutations + auth events, V8)
app_users ──1───∞──▶ auth_tokens   (accounts + revocable sessions, V9)
```

Key columns in plain words:

| Table | Important columns | Meaning |
|---|---|---|
| `jobs` | `schedule_expression`, `timezone`, `status` | cron + IANA zone + `ACTIVE`/`PAUSED` |
| | `max_retries`, `retry_delay_seconds` | retry budget + backoff base |
| | `allow_overlap`, `payload`, `payload_version`, `timeout_seconds` | one-at-a-time flag, job input, fencing input, per-try time limit |
| | `last_slot_at`, `next_run_at` | scheduling cursor (monotonic progress) |
| `job_run` | `occurrence_key` + `UNIQUE(job_id, occurrence_key)` | stable identity of one occurrence — duplicates are impossible |
| | `status`, `attempt_count`, `max_attempts`, `next_attempt_at` | `QUEUED/RUNNING/SUCCEEDED/FAILED/CANCELLED` + persisted retry plan |
| | `owner_worker_id`, `lease_token`, `fencing`, `lease_expires_at` | exactly one valid holder (single ownership) |
| | `idempotency_key`, `cancel_requested`, `run_payload` | safe manual triggers, cooperative cancel, per-run input |
| `job_attempt` | `UNIQUE(run_id, attempt_number)`, `status`, `output`, `error` | one row per try, never updated, 64 KB caps |
| `workers` | `worker_name` (unique), `status`, `last_heartbeat` | fleet + liveness signal |

State machines (short):

- Run: `QUEUED → RUNNING → SUCCEEDED`, or `→ FAILED` (budget spent), or `→
  CANCELLED` (directly from `QUEUED`; from `RUNNING` via the cancel flag).
  `FAILED/CANCELLED → QUEUED` only through an explicit retry. Terminal states
  never change again.
- Attempt: `CLAIMED/RUNNING → SUCCEEDED/FAILED/TIMED_OUT`, append-only.
- Worker: `ACTIVE ↔ INACTIVE` (heartbeat), `→ OFFLINE` (sticky; heartbeats
  never revive it).
- Job: `ACTIVE ↔ PAUSED`. Delete is refused (409) while history exists.

---

## 4. How a scheduled run flows (durable mode, the default)

```
tick (every 15 s, one scheduler at a time via ShedLock)
 │
 ├─ JobScheduler: for each ACTIVE job (bounded pages, id order)
 │    └─ SchedulingService.ensureDueRun  [locks the JOB row]
 │         ├─ compute next cron slot in the job's timezone (DST-aware)
 │         ├─ collapse missed slots to the latest one (bounded, counted)
 │         ├─ skip when overlap=false and a run is still active
 │         └─ getOrCreateRun(job, occurrence_key) → UNIQUE is the backstop
 │              (losers of a race read the winner's row — never duplicates)
 │
 └─ RetryPoller: for each QUEUED run whose next_attempt_at is due (bounded)
      └─ DueRunDispatcher.dispatchDueRun  [THE only dispatcher]
           ├─ skip when job paused
           ├─ pick a worker with a FRESH heartbeat (stale ones are skipped,
           │   never "tried just in case")
           ├─ LeaseClaimService.claimDueRunForJob  [locks JOB then RUN rows]
           │    → RUNNING + owner + fresh token + fencing+1 + reserved attempt
           │    → overlap re-checked under the lock (no check-then-act race)
           ├─ POST worker /worker/executions {runId, attempt, token, fencing…}
           │    ├─ provably-unsent (connection refused/DNS) → release the slot
           │    └─ anything else (timeout/5xx) → AMBIGUOUS: stay RUNNING,
           │       the reconciler will write a TIMED_OUT row for the slot
           └─ recordAttemptResult  [locked, fencing-checked, duplicate-safe]
                → SUCCEEDED | CANCELLED (cancel wins) | FAILED (budget spent)
                | QUEUED with persisted full-jitter backoff next_attempt_at
```

Retry math (same everywhere): attempt `n` (0-based) waits a random
`0 … min(maxDelay, base·2ⁿ)` — full jitter, persisted, survives restarts.

---

## 5. The three safety nets (what happens when things break)

```
Worker dies mid-run ──▶ renewals stop ──▶ lease expires ──▶ LeaseReconciler
   (bounded page, OWN transaction per run)
   ├─ cancel requested? → CANCELLED
   ├─ attempts left? → TIMED_OUT row + requeue with backoff
   └─ budget spent? → FAILED (never revived)

Slow worker finishes late ──▶ ack carries a STALE token/fencing ──▶ rejected,
  nothing recorded, history stays truthful.

Two schedulers race ──▶ row locks serialize them; UNIQUE constraints reject
  duplicates; fencing rejects stale writers. ShedLock only reduces wasted
  work — correctness never depends on it.
```

Cancellation is **cooperative and honest**: `QUEUED` stops durably;
`RUNNING` sets a flag (renewals revoked, reconciler converges to
`CANCELLED`), but an already-started HTTP/SQL/script effect may still finish
— the attempt row records what actually happened, and the API answers
`sideEffectMayContinue: true`. The system never claims it stopped something
it didn't.

---

## 6. The scheduler's background loops (all ShedLock-guarded, all bounded)

| Loop | Every | Does | Bound |
|---|---|---|---|
| `jobPoll` (JobScheduler) | 15 s | materialize due cron slots | 5×200 jobs, id order |
| `retryPoll` (RetryPoller) | 15 s | dispatch due runs (sole dispatcher) | 50 runs, oldest first |
| `leaseReconciler` | 30 s | recover expired leases | 50 runs, one TX each |
| `workerHealthMonitor` | 30 s | stale heartbeat → `INACTIVE` | heartbeat age query |

Legacy mode keeps the old behavior too: `job_execution` rows with immediate
in-memory retries — plus one hardening: a manually triggered run is
**consumed after its first legacy dispatch**, so the poller can never
re-fire the same logical run every tick.

---

## 7. The worker's side (security boundary)

```
POST /worker/executions  [X-Worker-Token, constant-time check]
  → reject: unknown run, stale token/fencing, duplicate attempt,
            cancelled run, payload-version mismatch
  → JobExecutorFactory picks API | SCRIPT | DATABASE by job type
  → renew the lease while running (lose it → report failure, don't orphan work)
  → always answer {success, message, output≤64KB} — never a stack trace party
```

- **API executor**: resolution-based egress policy — every resolved IP must be
  globally routable (kills decimal/hex/DNS dodges), metadata endpoints never
  allowlistable, userinfo and non-standard IP spellings rejected, ports
  optionally restricted, explicit allowlist for in-cluster names. Redirect and
  rebinding races are documented residual risks: strict sites use a tight
  allowlist + authenticated downstreams + the propagated `Idempotency-Key`.
- **DATABASE executor**: read-only statements only, single-statement,
  per-execution timeout on an isolated template, row cap; the real control is
  a read-only DB role.
- **SCRIPT executor**: disabled by default; working-directory + timeout +
  output caps only — documented as NOT a sandbox. Real isolation means
  containers with CPU/memory/filesystem/network limits.
- Secrets: boot warns on shipped defaults and can fail closed
  (`REQUIRE_STRONG_SECRETS=true`); Basic + worker token are bearer secrets,
  so production is HTTPS (`WORKER_HTTP_SCHEME=https` or TLS-terminating proxy).

---

## 8. The frontend (what the operator sees)

**FlowOps** is a dark-first observability console (light theme available): a
single CSS design system (`styles.css`) styles every page from shared tokens,
with dependency-free inline-SVG charts and icons (`components/charts.tsx`,
`components/icons.tsx`) so the bundle pulls in no charting or icon library.

```
Login / Signup (Bearer session token, memory-only) → Guard → AppShell
  ├─ sidebar (grouped: Operations / Administration / System) + topbar
  │  (connection pill, Ctrl+K hint, avatar + role chip) + alert ticker +
  │  command palette (Ctrl+K)
  ├─ Overview      KPI grid + throughput trend + outcomes donut + recent
  │                executions + queue/worker health meters
  ├─ Jobs          server-paged + search/status/type (backend filters)
  ├─ Job new/edit  validated form + live cron preview (next 5 fires in-zone)
  ├─ Job detail    tabs: overview / configuration (+payload) / runs / history
  ├─ Runs          server-paged + status/job/worker filters, shareable URLs
  ├─ Run detail    state-machine stepper + lease/fencing/next-attempt +
  │                attempt timeline + retry/rerun/cancel dialogs (409
  │                conflicts explained, toasts confirm)
  ├─ Attempts      global server-paged attempt history (lean rows)
  ├─ Workers       server-paged + freshness chips (stale ≠ healthy)
  ├─ Worker detail heartbeat math + recent runs + sticky deregister
  ├─ Executions    legacy per-job history, newest-first, paged, clearly labeled
  ├─ Monitoring    KPI grid + runs/jobs donuts + exact counts + thresholds
  ├─ Audit log     durable audit trail (V8 audit_events) + actor/action/
  │                resource filters, request-ID correlation          [admin]
  ├─ Users         accounts + roles (V9): promote/demote, enable/disable
  │                with self-lockout guard                            [admin]
  └─ Settings      theme/page-size/refresh prefs + change password +
                   backend connectivity
```

Role-gated UI (ADMIN-only routes/buttons) is cosmetic mirroring of the server
matrix — enforcement lives in `SecurityConfig`, never in the browser. A
signed-in OPERATOR sees reads and run operations; mutation buttons,
`/users`, and `/audit` are hidden and direct navigation is fenced.

Rules the UI lives by: server state wins (poll live runs, stop when terminal);
no optimistic claim-dependent updates; every mutation confirms first and
toasts only after the server answers; timestamps UTC-explicit; execution
output rendered as text, never HTML; the session token lives in memory only
(never localStorage), so a browser refresh requires re-login — 401 → re-login
(a quiet prompt when no session existed, a clear "expired" message when a live
session was cut off).

---

## 9. Failure cheat-sheet (symptom → mechanism → where to look)

| Symptom | Mechanism | Look at |
|---|---|---|
| Run stuck `RUNNING` | lease will expire → reconciler requeues | `lease_expires_at`, reconciler logs, `scheduler.leases.recovered` |
| Same run executes twice | at-least-once retry after ambiguous outcome | attempt rows + fencing; make downstream idempotent |
| `409` on retry/cancel | state already moved (operator/scheduler race) | run status + `GET /runs/{id}/attempts` |
| Queue growing, age rising | no eligible workers / dispatcher stalled | `queuedRuns`, `oldestDueAgeSeconds`, worker heartbeats |
| Stale `ACTIVE` worker | heartbeat older than timeout | `maxHeartbeatAgeSeconds`, monitor marks `INACTIVE` |
| `422/400` on trigger | job not `ACTIVE` | resume first, or rerun semantics |
| Login loops after refresh | session token is memory-only by design | sign in again (Settings explains) |
| `403` where `401` expected | role too low, account disabled, or signups off | `docs/security.md` role matrix; audit trail shows role changes |
| `502` from `:3000/api` | scheduler container down (proxy re-resolves DNS per request, so this is real) | `docker compose ps`, scheduler logs |

Exact commands for all of the above: `execute.md` §§8–9.
