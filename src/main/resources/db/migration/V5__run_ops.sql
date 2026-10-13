-- Phase 6 ops: manual-trigger idempotency + cooperative cancellation.
-- idempotency_key is client-supplied (manual triggers); partial unique index
-- keeps concurrent duplicates to exactly one run.

ALTER TABLE job_run ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(128);
ALTER TABLE job_run ADD COLUMN IF NOT EXISTS cancel_requested BOOLEAN DEFAULT false;
ALTER TABLE job_run ADD COLUMN IF NOT EXISTS run_payload TEXT;

CREATE UNIQUE INDEX IF NOT EXISTS uq_run_idempotency ON job_run(idempotency_key)
    WHERE idempotency_key IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_run_idempotency ON job_run(idempotency_key)
    WHERE idempotency_key IS NOT NULL;
