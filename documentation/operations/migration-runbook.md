# Migration runbook

## Fresh database
`mvn spring-boot:run` applies `V1__baseline.sql` then `V2+` automatically (Flyway `validate`).

## Existing database (already has jobs/workers/job_execution via ddl-auto:update)
1. Back up: `pg_dump job_scheduler > backup.sql`
2. Baseline without running V1: `mvn flyway:baseline -Dflyway.baselineVersion=1`
3. Verify: `mvn flyway:validate` and `flyway:info` shows V1=BASELINE, V2+=PENDING
4. Deploy: app migrates V2+ on startup.

## Tests
Testcontainers PostgreSQL always starts fresh and runs all migrations from scratch.
Never use H2 for locking / SKIP LOCKED behaviour.
