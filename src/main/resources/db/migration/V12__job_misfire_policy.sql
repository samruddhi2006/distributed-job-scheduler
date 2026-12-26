-- V12: Per-job misfire policy (additive only; V1-V11 untouched).
-- Allows per-job override of the global scheduler.misfire-policy.
-- Values: 'SKIP', 'LATEST_ONLY', 'CATCH_UP'. NULL = use global default.

ALTER TABLE jobs ADD COLUMN IF NOT EXISTS misfire_policy VARCHAR(16);

ALTER TABLE jobs DROP CONSTRAINT IF EXISTS chk_jobs_misfire_policy;
ALTER TABLE jobs ADD CONSTRAINT chk_jobs_misfire_policy
    CHECK (misfire_policy IS NULL OR misfire_policy IN ('SKIP', 'LATEST_ONLY', 'CATCH_UP'));