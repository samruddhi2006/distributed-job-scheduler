-- Phase 1-4 alignment: entity/schema drift fixes (additive only; V1-V5 untouched).
--
-- 1. idempotency_key widened 128 -> 255 to match the JPA default and accept
--    longer client-supplied Idempotency-Key values instead of truncating them.
-- 2. jobs.timezone NULL backfill: V2 added DEFAULT 'UTC' but JPA inserts
--    explicit NULLs, so the DB default never fires. Backfill + keep nullable
--    for compat (scheduling treats NULL as UTC).
-- 3. Redundant V5 lookup index dropped: uq_run_idempotency (partial UNIQUE)
--    already serves idempotency lookups.
-- 4. Status/type CHECKs: VARCHAR(32) columns previously accepted anything;
--    illegal values are now rejected at the DB, not just in Java. Legacy
--    JobStatus COMPLETED/FAILED are included (read-compat, never scheduled).

ALTER TABLE job_run ALTER COLUMN idempotency_key TYPE VARCHAR(255);

UPDATE jobs SET timezone = 'UTC' WHERE timezone IS NULL;

DROP INDEX IF EXISTS idx_run_idempotency;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_jobs_status') THEN
        ALTER TABLE jobs ADD CONSTRAINT chk_jobs_status
            CHECK (status IN ('ACTIVE', 'PAUSED', 'COMPLETED', 'FAILED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_jobs_type') THEN
        ALTER TABLE jobs ADD CONSTRAINT chk_jobs_type
            CHECK (type IN ('API', 'SCRIPT', 'DATABASE'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_workers_status') THEN
        ALTER TABLE workers ADD CONSTRAINT chk_workers_status
            CHECK (status IN ('ACTIVE', 'INACTIVE', 'OFFLINE'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_job_execution_status') THEN
        ALTER TABLE job_execution ADD CONSTRAINT chk_job_execution_status
            CHECK (status IN ('PENDING', 'RUNNING', 'COMPLETED', 'FAILED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_job_run_status') THEN
        ALTER TABLE job_run ADD CONSTRAINT chk_job_run_status
            CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'chk_job_attempt_status') THEN
        ALTER TABLE job_attempt ADD CONSTRAINT chk_job_attempt_status
            CHECK (status IN ('CLAIMED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'TIMED_OUT'));
    END IF;
END
$$;
