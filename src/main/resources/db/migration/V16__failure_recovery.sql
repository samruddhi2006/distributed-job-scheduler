-- V16: Failure classification, retry diagnostics and dead-letter metadata.
-- Additive only: existing statuses and attempt history remain untouched.

ALTER TABLE job_attempt ADD COLUMN IF NOT EXISTS failure_category VARCHAR(32);
ALTER TABLE job_attempt ADD COLUMN IF NOT EXISTS retry_decision VARCHAR(32);
ALTER TABLE job_attempt ADD COLUMN IF NOT EXISTS retry_delay_seconds BIGINT;
ALTER TABLE job_attempt ADD COLUMN IF NOT EXISTS next_retry_at TIMESTAMP;
ALTER TABLE job_attempt ADD COLUMN IF NOT EXISTS lease_expired BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE job_attempt ADD COLUMN IF NOT EXISTS error_code VARCHAR(64);

ALTER TABLE job_run ADD COLUMN IF NOT EXISTS failure_category VARCHAR(32);
ALTER TABLE job_run ADD COLUMN IF NOT EXISTS dead_lettered_at TIMESTAMP;
ALTER TABLE job_run ADD COLUMN IF NOT EXISTS dead_letter_reason TEXT;

-- Legacy terminal failures were dead-lettered implicitly by the old model.
-- Preserve statuses and attempt history; only annotate the final diagnostic.
UPDATE job_run
SET dead_lettered_at = COALESCE(exhausted_at, updated_at, created_at),
    failure_category = COALESCE(failure_category, 'UNKNOWN'),
    dead_letter_reason = COALESCE(dead_letter_reason, 'Legacy terminal failure (pre-V16)')
WHERE status IN ('FAILED', 'EXHAUSTED')
  AND dead_lettered_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_run_dead_letter ON job_run (dead_lettered_at);
CREATE INDEX IF NOT EXISTS idx_run_failure_category ON job_run (failure_category);
CREATE INDEX IF NOT EXISTS idx_attempt_failure_category ON job_attempt (failure_category);
CREATE INDEX IF NOT EXISTS idx_attempt_retry_decision ON job_attempt (retry_decision);
