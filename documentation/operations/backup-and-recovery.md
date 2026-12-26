# Database Backup and Recovery

## Overview

This document provides practical instructions for backing up and recovering the PostgreSQL database used by the Distributed Job Scheduler. It covers development, production, and disposable test database scenarios.

**Important**: Do not execute restore commands against the existing development database without understanding the implications. Do not overwrite existing backup files.

## Backup

### `pg_dump` Custom-Format Backup

The recommended backup method uses `pg_dump` in custom format, which supports parallel restoration and includes only the data needed.

**PowerShell command:**

```powershell
# Variables - set these for your environment
$DB_URL = "jdbc:postgresql://localhost:5432/job_scheduler"
$DB_USER = "postgres"
$DB_PASS = "admin"
$BACKUP_DIR = "C:\backups\scheduler"

# Ensure backup directory exists
if (-not (Test-Path -Path $BACKUP_DIR)) {
    New-Item -ItemType Directory -Path $BACKUP_DIR -Force | Out-Null
}

# Custom-format backup (portable, supports parallel pg_restore)
$timestamp = Get-Date -Format "yyyyMMdd_HHmmss"
$backup_file = Join-Path $BACKUP_DIR "scheduler_$timestamp.dump"

pg_dump -h localhost -U $DB_USER -d job_scheduler \
    -F c -b -F -v -f "$backup_file" \
    --no-owner --no-acl \
    --format=custom

if (Test-Path -Path $backup_file) {
    Write-Host "Backup created: $backup_file"
} else {
    Write-Error "Backup failed: $backup_file not created"
}
```

**Options explained:**
- `-F c` : Custom format (supports parallel restore with `pg_restore -j`)
- `-b` : Include blobs (not typically needed for this schema)
- `--no-owner` : Omit owner permissions (simplifies restore)
- `--no-acl` : Omit ACL adjustments
- `--format=custom` : Explicit format selection

### Plain SQL Backup Alternative

For environments where custom format is unavailable:

```powershell
$timestamp = Get-Date -Format "yyyyMMdd_HHmmss"
$backup_file = Join-Path $BACKUP_DIR "scheduler_$timestamp.sql"

pg_dump -h localhost -U $DB_USER -d job_scheduler \
    --no-owner --no-acl > "$backup_file"

if (Test-Path -Path $backup_file) {
    Write-Host "SQL backup created: $backup_file (review before restore)"
} else {
    Write-Error "SQL backup failed: $backup_file not created"
}
```

### Backup of Schema and Data

The custom-format backup includes both schema and data. To verify the backup is valid:

```powershell
# List contents of the custom backup (without restoring)
pg_restore -U $DB_USER -d dummy_db --list "$backup_file"
```

If the command lists all schema objects and data without error, the backup is valid.

### Recommended Backup Frequency

- **Development**: Weekly or before major changes (deployment, migration).
- **Staging**: Before each deployment cycle.
- **Production**: Daily, or more frequently if execution volume is high.
- **Trigger-based**: Before any Flyway migration application, database schema change, or application version upgrade.

**Backup destination**: Use a separate filesystem or cloud storage from the application server. Do not store backups on the same disk as the PostgreSQL data directory.

### Credential Handling

- Never hardcode passwords in scripts. Use environment variables or PowerShell secure strings.
- The example uses `$DB_USER` and `$DB_PASS` from the application configuration (`application.yaml` defaults: `postgres`/`admin`).
- In production, use dedicated service accounts with minimal privileges for backup operations.
- Never commit backup scripts containing real credentials to version control.

## Restore

### `pg_restore` Procedure

**PowerShell command:**

```powershell
# Variables
$DB_URL = "jdbc:postgresql://localhost:5432/job_scheduler"
$DB_USER = "postgres"
$DB_PASS = "admin"
$BACKUP_FILE = "C:\backups\scheduler\scheduler_20231223_153000.dump"

# Step 1: Prepare the database
# If restoring to a fresh database:
dropdb -U $DB_USER -h localhost job_scheduler_new
createdb -U $DB_USER -h localhost job_scheduler_new

# If restoring to an existing database (replace all data):
# WARNING: This will delete existing data in the target database.
Write-Host "WARNING: Restoring will replace all existing data in the target database."
Write-Host "Ensure any uncommitted work is saved or stashed."
$confirm = Read-Host "Type 'yes' to confirm restore"
if ($confirm -ne 'yes') {
    Write-Host "Restore cancelled."
    exit 1
}

# Step 2: Restore from backup
pg_restore -U $DB_USER -h localhost -d job_scheduler -v "$BACKUP_FILE"

if ($?) {
    Write-Host "Restore completed successfully."
} else {
    Write-Error "Restore failed."
}
```

### Steps After Restore

1. **Verify Flyway schema consistency**:
   ```powershell
   mvn flyway:info
   ```
   With `flyway.validate-on-migrate: true`, startup will fail if the `schema_version` table doesn't match the actual DB schema. After restore, ensure the `schema_version` table is correct.

2. **Verify tables, indexes, constraints**:
   ```powershell
   psql -U $DB_USER -h localhost -d job_scheduler -c "\dt"
   psql -U $DB_USER -h localhost -d job_scheduler -c "\di"
   psql -U $DB_USER -h localhost -d job_scheduler -c "\dc"
   psql -U $DB_USER -h localhost -d job_scheduler -c "\dd"
   ```

3. **Verify record counts** (sample):
   ```powershell
   psql -U $DB_USER -h localhost -d job_scheduler -c "SELECT COUNT(*) FROM jobs;"
   psql -U $DB_USER -h localhost -d job_scheduler -c "SELECT COUNT(*) FROM job_run;"
   psql -U $DB_USER -h localhost -d job_scheduler -c "SELECT COUNT(*) FROM audit_events;"
   psql -U $DB_USER -h localhost -d job_scheduler -c "SELECT COUNT(*) FROM job_attempt;"
   ```

4. **Application startup verification**:
   - Start the application: `mvn spring-boot:run` or `java -jar target\distributed-job-scheduler-0.0.1-SNAPSHOT.jar`
   - Check that the application context loads successfully.
   - Verify that Flyway migration validation passes (no `schema_version` mismatches).
   - Run a smoke test: create a job, trigger it, verify execution history is accessible.

### Plain SQL Restore Alternative

```powershell
$backup_file = "C:\backups\scheduler\scheduler_20231223_153000.sql"

# Source the SQL file into the database
psql -U $DB_USER -h localhost -d job_scheduler -f "$backup_file"

if ($?) {
    Write-Host "SQL restore completed."
} else {
    Write-Error "SQL restore failed."
}
```

## Recovery Scenarios

### Database Unavailable Temporarily

- If the PostgreSQL service is temporarily down (restart, network blip), the application will fail to start or runtime datasource operations will fail.
- The application has `open-in-view: false` and `ddl-auto: validate`, so it fails fast on schema mismatch.
- **Recovery**: Start the PostgreSQL service. The application should start normally if the database was only temporarily unavailable.
- **No data loss** occurs if the outage was brief and no writes were in progress.

### Accidental Application-Level Data Corruption

- If a bug corrupts business data (e.g., wrong status updates, lost foreign keys), the audit trail is the primary recovery source.
- **Recovery options**:
  1. Use the audit_events table to reconstruct what the data looked like before corruption.
  2. Restore from a backup taken before the corruption occurred.
  3. Manually re-enter data based on audit records and operational knowledge.

### Failed Migration

- If a Flyway migration fails partway through, the `schema_version` table may be in an inconsistent state.
- **Recovery**:
  1. Do not apply further migrations.
  2. Restore the database from a backup taken before the migration started.
  3. Apply migrations sequentially, testing each one.
  4. If the failed migration is identified and fixed, it can be re-applied, but the `schema_version` table state must be verified.

### Invalid or Incomplete Backup

- If a backup file is corrupted or incomplete:
  1. Do not attempt partial restore.
  2. Check the backup file integrity: `pg_restore -U $DB_USER -d dummy_db --list "$backup_file"` should list all objects without errors.
  3. Restore from the most recent valid backup.
  4. If no valid backup exists, data loss is unavoidable; this underscores the importance of regular, verified backups.

### Restoring Application Data and Flyway History Consistently

- The `schema_version` table in PostgreSQL tracks which Flyway migrations have been applied.
- **Critical**: The `schema_version` table must be included in backups. If it's lost, Flyway cannot verify which migrations are applied, and `validate-on-migrate: true` will fail on startup.
- After restoring both data and `schema_version`:
  1. Run `mvn flyway:info` to verify all 17 migrations are marked as applied.
  2. Run `mvn flyway:validate` to confirm the DB schema matches Flyway's expected state.
  3. Start the application and verify the context loads.
- **Never manually edit the `schema_version` table** to "fix" a perceived inconsistency. If there's a mismatch, restore from backup or re-apply migrations from a known-good state.

## Development, Production, and Test Database Distinctions

| Environment | Backup Frequency | Backup Scope | Restore Caution |
|---|---|---|---|
| **Development** | Weekly / before changes | Full schema + data | Low risk; can recreate from source |
| **Staging** | Before deployment | Full schema + data | Medium risk; reflects production-like data |
| **Production** | Daily (or per policy) | Full schema + data | High risk; critical business data |

**Never use the production backup for development/restore unless explicitly required for incident investigation**, and even then, sanitize sensitive data (usernames, passwords, tokens) first.

## Checklist Before and After Backup/Restore

### Before Backup
- [ ] Verify PostgreSQL service is running.
- [ ] Ensure no long-running transactions are in progress (check `pg_stat_activity`).
- [ ] Confirm backup directory has sufficient disk space.
- [ ] Set environment variables for DB credentials (do not hardcode).

### After Backup
- [ ] Run `pg_restore -U $DB_USER -d dummy_db --list "$backup_file"` to verify validity.
- [ ] Record the backup filename and timestamp in the operations log.
- [ ] Store the backup in a separate location from the production server.

### After Restore
- [ ] Verify Flyway `schema_version` table consistency.
- [ ] Check table counts match expectations.
- [ ] Start the application and confirm context loads.
- [ ] Run smoke tests (create job, trigger, verify execution).
- [ ] Verify audit events are being written after the restore.

## Do Not

- [ ] Execute restore against the development database without a valid reason and understanding of data implications.
- [ ] Overwrite existing backup files without archiving the previous version.
- [ ] Hardcode passwords or connection strings in backup scripts committed to version control.
- ] Skip the `pg_restore --list` verification step.
- [ ] Restore from a backup whose integrity could not be verified.
- [ ] Modify the `schema_version` table manually to "fix" Flyway validation failures.
- [ ] Use a production backup in a development environment without data sanitization.