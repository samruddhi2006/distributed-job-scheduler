# Phase 0 — Baseline Report

## Repository inspection

- **Branch:** `release/flowops-deployment-ready`
- **Local HEAD:** `964ce21d8c07078a8b79578c986179a7577d79b4`
- **Remote `origin/release/flowops-deployment-ready`:** `465ae351b7f79f7d025b29fa88e879951a78c9b6` (2 commits ahead)
- **Working tree:** Clean, no uncommitted changes
- **Java version:** 17.0.17 (Eclipse Adoptium)
- **Maven version:** 3.9.16
- **Spring Boot version:** 4.0.7 (from `pom.xml` parent)
- **Test framework:** JUnit 5, Spring Testcontainers, Mockito

### File counts

| Category | Count |
|---|---|
| Backend source `.java` files | ~140 |
| Backend test `.java` files | ~80 |
| Flyway migrations (V1–V17) | 17 |
| Frontend source files | ~50 |
| Frontend test files | ~30 |

### Migration versions

V1 `baseline.sql` → V17 `execution_history_monitoring.sql` (all additive, no historical edits)

### CI workflow

- `.github/workflows/ci.yml` defines:
  - PostgreSQL 16 service on port 5432
  - Java 17 setup via `actions/setup-java@v4`
  - Maven compilation and test execution
  - Flyway migrate/validate/info
  - Docker Compose configuration
  - Backend Docker image build
- Integration tests gated by `@EnabledIfSystemProperty("ci.it")` / `-Dci.it=true`
- Unit tests (`mvn test`): 423 tests, 0 failures, 0 errors, 24 skipped — **BUILD SUCCESS**

### GitHub Actions failure (Run ID: 51960351363)

- **Workflow:** `CI`
- **Run ID:** `51960351363`
- **Job ID:** `160665014999`
- **Branch:** `release/flowops-deployment-ready`
- **Tested commit:** `964ce21d8c07078a8b79578c986179a7577d79b4` (local HEAD)
- **Failed step:** `Integration tests (Testcontainers, needs Docker)`
- **Compile step:** successful
- **Flyway steps:** skipped
- **Docker Compose configuration step:** skipped
- **Backend Docker image step:** skipped

The full logs are not fully accessible, but the failure occurred during Testcontainers-based integration tests.

### Known remote fixes (diff between local and remote)

The remote `origin/release/flowops-deployment-ready` (2 commits ahead) has these changes over the local HEAD:

1. **`.github/workflows/ci.yml`**: Added `-Dspring.datasource.driver-class-name=org.postgresql.Driver` to the integration test step, and removed `driver-class-name` from `application-test.yaml` references.

2. **`src/test/resources/application-test.yaml`**: Removed `driver-class-name: org.testcontainers.jdbc.ContainerDatabaseDriver` — this setting conflicts when using a direct `jdbc:postgresql://` URL.

### Summary

The baseline is established. The project compiles and all 423 unit tests pass. Integration tests require `ci.it=true` and Docker/Testcontainers. The GitHub Actions failure occurred in the integration-test step at the tested commit; the root cause has not yet been determined by full log inspection.

**Classification:** Phase 0 baseline complete. Ready for Phase 1 investigation.