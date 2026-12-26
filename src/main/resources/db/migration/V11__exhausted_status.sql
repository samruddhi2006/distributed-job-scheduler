-- V11: Exhausted status + per-run exhaustion timestamp.
-- 1. Add EXHAUSTED to the run-status check constraint (dropping old one).
-- 2. Add exhausted_at: when the retry budget was first exhausted (NULL = not yet exhausted).
-- 3. Index for fast exhausted-run queries.

ALTER TABLE job_run DROP CONSTRAINT IF EXISTS chk_job_run_status;
ALTER TABLE job_run ADD CONSTRAINT chk_job_run_status
    CHECK (status IN ('QUEUED', 'RUNNING', 'SUCCEEDED', 'FAILED', 'EXHAUSTED', 'CANCELLED'));

ALTER TABLE job_run ADD COLUMN IF NOT EXISTS exhausted_at TIMESTAMP;

CREATE INDEX IF NOT EXISTS idx_run_exhausted_at ON job_run (exhausted_at);