# CI/CD Pipeline

## Overview

This project uses GitHub Actions for continuous integration. The CI workflow runs on every push to the `master` and `develop` branches, and on every pull request targeting those branches. **Note: No deployment job exists in the workflow yet** - the `pull-request` job is a placeholder (`echo "PR validation run"`).

## Workflow File

### Location

`.github/workflows/ci.yml`

### Triggers

- **Push** to branches: `master`, `develop`
- **Pull request** against branches: `master`, `develop`

## Job: Frontend Checks

### `frontend`

| Step | Command | Purpose |
|------|---------|---------|
| Checkout | `actions/checkout@v4` | Retrieve source code |
| Set up Node | `actions/setup-node@v4` | Node.js 22, npm cache |
| Install | `npm ci` | Lockfile-based clean install |
| TypeScript validation | `npx tsc --noEmit` | Type-check the source |
| Lint | `npm run lint` | Code linting |
| Unit tests | `npm test` | Vitest test suite |
| Production build | `npm run build` | Verify production bundle generates |
| Publish coverage | `actions/upload-artifact@v4` | Upload Vitest coverage report (30-day retention) |

### Artifacts

- `vitest-coverage`: Vitest HTML and coverage output (path: `frontend/coverage/`)

## Job: Backend Checks

### `backend`

| Step | Command | Purpose |
|------|---------|---------|
| Checkout | `actions/checkout@v4` | Retrieve source code |
| Set up Java 17 | `actions/setup-java@v4` | Temurin distribution, Maven cache at `~/.m2` |
| Compile | `./mvnw -B compile` | Compile production Java classes |
| Unit tests + ITs | `./mvnw -B test` | Run test suite (surefire includes `**/*IT.java`; ITs excluded by default via `-Dci.it=false`) |
| Flyway validate + info (PostgreSQL service) | `./mvnw -B flyway:validate -Dflyway.url=jdbc:postgresql://localhost:5432/job_scheduler_ci -Dflyway.user=ci_user -Dflyway.password=ci_test_password` <br> `./mvnw -B flyway:info -Dflyway.url=jdbc:postgresql://localhost:5432/job_scheduler_ci -Dflyway.user=ci_user -Dflyway.password=ci_test_password` | Verify checked-in migrations can be applied to a fresh CI database and report migration status. Uses disposable CI-only credentials; passwords are never printed in logs. |
| Check Docker Compose | `docker compose config --quiet` | Validate Compose config syntax |
| Build backend image | `./mvnw -B jib -DskipTests || docker build -t scheduler-image .` | Build scheduler Docker image |
| Publish reports | (no surefire artifact uploaded) | Backend CI does not upload Surefire reports; coverage artifacts are frontend-only |

### Test Selection

- `./mvnw -B test` runs the full test suite including unit tests and, when `-Dci.it=true` is set, integration tests (`*IT.java`).
- Integration tests are gated: by default `-Dci.it=false`, so only unit tests run on every PR. Set `‑Dci.it=true` to run integration tests (Testcontainers).
- Surefire includes `**/Test*.java`, `**/*Test.java`, `**/*Tests.java`, `**/*TestCase.java`, `**/*IT.java`.

### Artifacts

- `surefire-reports`: Test execution reports from `target/surefire-reports/` (30-day retention)

## Job: Docker Compose Validation

### `compose-validate`

| Step | Command | Purpose |
|------|---------|---------|
| Checkout | `actions/checkout@v4` | Retrieve source code |
| Validate Compose | `docker compose config --quiet` | Verify YAML syntax and service definitions |
| Build frontend image | `docker build -t frontend-image ./frontend` | Verify frontend Dockerfile builds |
| Build backend image | `docker build -t backend-image .` | Verify backend Dockerfile builds |

### Purpose

Validate that Docker Compose configuration and Dockerfiles are syntactically correct and build successfully. Runs after `frontend` and `backend` jobs.

### Permissions

- `contents: read` (for code checkout)
- `packages: read` (for container registry if needed)

## Job: Pull Request Validation

### `pull-request`

| Step | Command | Purpose |
|------|---------|---------|
| Checkout | `actions/checkout@v4` | Retrieve source code |
| Run full CI suite | `echo "PR validation run"` | Placeholder for full CI execution |

### Permissions

- `contents: read` (code checkout)
- `pull-requests: write` (comment on PR if needed)
- `issues: write` (comment on issues if needed)

### Purpose

Run CI checks on pull requests. In a production setup, this job would trigger the same checks as the `frontend` and `backend` jobs, possibly with a timeout to limit execution time on forked PRs.

## Permissions Model

### Least-Privilege Permissions

```yaml
# Global job permissions
permissions:
  contents: read      # Read repository code
  packages: read      # Read container images
  pull-requests: write # Comment on PRs (pull-request job only)
  issues: write       # Comment on issues (pull-request job only)
```

### Per-Job Permissions

| Job | contents | packages | pull-requests | issues |
|-----|----------|----------|---------------|--------|
| frontend | read | read | N/A | N/A |
| backend | read | read | N/A | N/A |
| compose-validate | read | read | N/A | N/A |
| pull-request | read | read | write | write |

## Action Pinning

All third-party GitHub Actions are pinned to stable versions:

| Action | Version | Pinning |
|--------|---------|---------|
| `actions/checkout` | v4 | `@v4` (semantic versioning) |
| `actions/setup-node` | v4 | `@v4` (semantic versioning) |
| `actions/setup-java` | v4 | `@v4` (semantic versioning) |
| `actions/upload-artifact` | v4 | `@v4` (semantic versioning) |

### Why Pinning Matters

- Prevents unexpected behavior from upstream action changes
- Ensures reproducible CI across time
- Vulnerability CVEs are tracked per-version
- Major version bumps require explicit update

## Free-Tier Considerations

This CI configuration is designed for GitHub's free tier (public or private repos):

- **No private runner fees** - uses GitHub-hosted `ubuntu-latest` runners
- **No artifact storage fees** beyond 90-day default (our config uses 30-day retention)
- **No CI container minutes** beyond free-tier limits
- **Testcontainers Ryuk** disabled (`TESTCONTAINERS_RYUK_DISABLED: "true"`) to reduce container lifecycle overhead
- **Docker Compose validation** uses offline checks where possible