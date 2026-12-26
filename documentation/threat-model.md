# Threat Model

> STRIDE-based threat model for the Distributed Job Scheduler + FlowOps.
> See `security.md` for current controls and `worker-protocol.md` for executor boundaries.

---

## 1. System Boundaries

```
┌─────────────────────────────────────────────────────────────────┐
│                        TRUST BOUNDARY                           │
│  ┌──────────┐    ┌──────────────┐    ┌────────────────────┐   │
│  │ Browser  │───▶│   FlowOps    │───▶│   Scheduler API    │   │
│  │ (User)   │    │  (React/TS)  │    │  (Spring Boot)     │   │
│  └──────────┘    └──────────────┘    └─────────┬──────────┘   │
│                                                │                │
│                          ┌─────────────────────┼────────────┐  │
│                          ▼                     ▼            ▼  │
│                   ┌─────────────┐        ┌──────────┐  ┌──────┐  │
│                   │ PostgreSQL  │        │ Worker 1 │  │ ...  │  │
│                   │   (DB)      │        │ (Spring) │  │      │  │
│                   └─────────────┘        └──────────┘  └──────┘  │
│                          ▲                     │                │
│                          │                     ▼                │
│                   ┌──────┴──────┐       ┌──────────────┐       │
│                   │  External   │       │  Downstream  │       │
│                   │  Services   │       │  (HTTP/DB)   │       │
│                   └─────────────┘       └──────────────┘       │
└─────────────────────────────────────────────────────────────────┘
```

**Trust Assumptions**:
- Browser ↔ Scheduler: TLS in prod, same-origin via nginx proxy.
- Scheduler ↔ PostgreSQL: Trusted network, password auth.
- Scheduler ↔ Worker: Shared secret (`X-Worker-Token`), TLS in prod.
- Worker ↔ Downstream: **Untrusted** — SSRF, DNS rebinding, redirect risks.

---

## 2. STRIDE Analysis

### 2.1 Spoofing

| Threat | Target | Mitigation | Residual |
|---|---|---|---|
| Fake scheduler to worker | Worker ingress | `X-Worker-Token` constant-time check | None if token secret |
| Fake worker to scheduler | Dispatch | Worker identity from DB registration | Registration race guarded |
| Fake user to API | `/auth/*`, `/jobs`, `/runs` | BCrypt + Bearer/Basic, timing-equalized | None |
| Fake admin via signup | `POST /auth/signup` | First account = ADMIN, rest OPERATOR; `ALLOW_SIGNUP=false` in prod | Social engineering |

### 2.2 Tampering

| Threat | Target | Mitigation | Residual |
|---|---|---|---|
| Modify job config | `PUT /jobs/{id}` | Optimistic locking (`version`), row version | Race = 409, not silent |
| Modify run state | `job_run` table | Fencing token + lease_token validation | Stale ack rejected |
| Modify attempt history | `job_attempt` table | Append-only, UNIQUE(run, attempt) | Duplicate = idempotent no-op |
| Inject malicious payload | Job `payload` field | Size limit (256KB), type-specific validation | XSS in dashboard (output as text) |
| SQL injection | Database executor | Read-only role, single statement, no params in query text | Defense-in-depth only |

### 2.3 Repudiation

| Threat | Target | Mitigation | Residual |
|---|---|---|---|
| Deny job creation | `POST /jobs` | Audit trail (`audit_events`) same-TX | None |
| Deny run trigger | `POST /runs/jobs/{id}/execute` | Audit trail + `Idempotency-Key` | None |
| Deny worker action | Worker dispatch | `X-Request-Id` correlation in logs + audit | None |

### 2.4 Information Disclosure

| Threat | Target | Mitigation | Residual |
|---|---|---|---|
| Leak passwords/tokens | Logs, API responses | `RedactionUtil` (key=value, bearer), never return secrets | None |
| Leak job payload | `GET /jobs/{id}` | Payload returned but secrets discouraged | Secrets in payload = operator error |
| Leak audit details | `GET /audit` | ADMIN only, redacted+truncated | None |
| DB credentials | Config/env | External secret manager, `REQUIRE_STRONG_SECRETS` | `.env` never committed |

### 2.5 Denial of Service

| Threat | Target | Mitigation | Residual |
|---|---|---|---|
| Brute-force login | `/auth/login`, `/auth/signup` | `AuthThrottleFilter` (delay → 429) | Distributed guessing possible |
| Worker token guessing | `/worker/executions` | Constant-time compare, same error for all | None |
| Runaway job creation | `POST /jobs` | Auth required, rate limit via auth throttle | Authenticated DoS possible |
| Runaway run triggers | `POST /runs/jobs/{id}/execute` | Idempotency-Key, job must be ACTIVE | Operator error |
| DB connection exhaustion | Scheduler/Worker pools | HikariCP max-pool-size (default 10) | Tune for load |
| Script resource exhaustion | Script executor | Disabled by default, timeout, output cap | Not a sandbox |

### 2.6 Elevation of Privilege

| Threat | Target | Mitigation | Residual |
|---|---|---|---|
| OPERATOR → ADMIN | `PATCH /users/{id}` | Self-demote/self-disable → 409 | None |
| Worker → Scheduler admin | Worker token | Worker chain only accepts `ROLE_WORKER` | None |
| Script → host access | Script executor | Disabled by default, cwd jail | **Not a sandbox** — containers required |
| API → internal services | API executor | Resolution-based egress, metadata blocks | DNS rebinding TOCTOU |
| DB → write access | Database executor | Read-only role, string checks | Defense-in-depth only |

---

## 3. Attack Surface by Component

### 3.1 Scheduler API (`:8080`)

| Endpoint | Auth | Risk | Controls |
|---|---|---|---|
| `POST /auth/*` | None | Brute force | Throttle, timing-equalized |
| `GET/POST/PUT /jobs` | Bearer/Basic | Data tampering | Optimistic lock, validation |
| `POST /runs/**` | Bearer/Basic | Unauthorized trigger | Role matrix (ADMIN/OPERATOR) |
| `POST /workers/**` | Bearer/Basic | Fake worker reg | ADMIN only |
| `GET /audit` | Bearer (ADMIN) | Info disclosure | ADMIN only, redacted |
| `GET /actuator/**` | Bearer (ADMIN) | Internal exposure | ADMIN only |
| `/worker/executions` | `X-Worker-Token` | Spoofing | Constant-time token check |

### 3.2 Worker Ingress (`:8081` `/worker/executions`)

| Check | Failure | Why |
|---|---|---|
| `X-Worker-Token` valid | 401 | Shared secret |
| `runId` exists | `success=false` | Unknown run |
| `leaseToken` matches | `success=false` | Stale lease |
| `fencing` matches | `success=false` | Stale generation |
| `status == RUNNING` | `success=false` | Cancelled/completed |
| `payloadVersion` matches | `success=false` | Job config changed |
| Duplicate `attemptNumber` | `success=false` | Idempotent |

### 3.3 Executors

| Executor | Input Validation | Output Limits | Network |
|---|---|---|---|
| API | URL scheme/host/port allowlist, SSRF blocks | 64KB, timeout | Resolution-based egress |
| Database | Read-only SQL, single statement, 1000 rows | 64KB, timeout | None (JDBC) |
| Script | Disabled by default, cwd jail | 64KB, timeout | None (local) |

---

## 4. Data Flow Threats

### 4.1 Job Creation → Execution

```
User → POST /jobs (Bearer) → Scheduler validates → DB (job)
                        ↓
                  Scheduler poll → creates JobRun (UNIQUE)
                        ↓
                  RetryPoller → LeaseClaimService (row lock)
                        ↓
                  Dispatch → Worker (X-Worker-Token)
                        ↓
                  Worker validates lease → Executor → Downstream
                        ↓
                  Worker acks → Scheduler fenced record → DB (attempt)
```

**Threats at each hop** — see STRIDE table above.

### 4.2 Credential Flow

```
Admin → .env (APP_ADMIN_PASS) → AuthBootstrap → DB (BCrypt)
User → POST /auth/login → TokenService → DB (SHA-256 hash) → Bearer token
Worker → .env (WORKER_TOKEN) → WorkerTokenFilter (constant-time)
Downstream → Job payload (discouraged) → Executor → TLS
```

---

## 5. Residual Risks (Accepted with Rationale)

| Risk | Likelihood | Impact | Rationale |
|---|---|---|---|
| DNS rebinding TOCTOU | Medium | Medium | Mitigated by tight allowlist + idempotency keys; full fix = dedicated egress proxy |
| Redirect target not re-validated | Medium | Medium | Same as above; redirect chain followed with re-validation at each hop |
| Script executor sandbox escape | Low | Critical | Disabled by default; documented as NOT a sandbox |
| Distributed auth guessing | Low | Medium | Throttle per-client (XFF-aware); WAF/fail2ban if exposed |
| Clock skew breaking leases | Low | Medium | NTP required; lease 60s > typical skew |
| Priority starvation | Low | Low | Priority only breaks ties; age is primary ordering |

---

## 6. Security Testing Coverage

| Test | Coverage |
|---|---|
| `AuthFlowIT` | Full auth matrix, brute force, session revocation, role matrix |
| `ExecutorGuardTest` | SSRF blocks (private, metadata, decimal/hex, DNS), redirect limits |
| `ApiJobExecutorTest` | Idempotency-Key propagation, timeout, SSRF |
| `OutboundHttpPolicyTest` | Resolution-based egress, allowlist, metadata blocks |
| `AuthThrottleFilterTest` | Delay progression, 429 threshold, loopback exempt |

---

## 7. Security Operations

### 7.1 Incident Response

| Incident | Detection | Response |
|---|---|---|
| Compromised worker token | `scheduler.acks.rejected` spike + logs | Rotate `WORKER_TOKEN` (comma list), revoke sessions |
| Compromised admin password | Audit `user.login` from unknown IP | `POST /auth/change-password` (revokes other sessions) |
| SSRF successful | `ExecutorGuardTest` alerts + downstream logs | Tighten allowlist, rotate downstream creds |
| Script escape | N/A (disabled) | Keep disabled; containerize if needed |

### 7.2 Rotation Procedures

| Secret | Rotation Method | Downtime |
|---|---|---|
| Admin password | `POST /auth/change-password` (revokes other sessions) | None |
| Worker token | Comma list: deploy new alongside old → verify → remove old | None |
| DB password | Update `.env` + restart (or secret manager) | Rolling restart |
| TLS certs | Cert-manager / ACME | None (hot reload) |

---

## 8. Compliance Notes

- **No PII stored** except usernames (auth) and audit actor names.
- **No payment/data-processing** — generic job scheduler.
- **Audit trail** — immutable, same-TX, redacted.
- **Secrets** — never in code, `.env` gitignored, `REQUIRE_STRONG_SECRETS` for prod.

---

*Updated 2026-10-18. Review annually or after security incidents.*