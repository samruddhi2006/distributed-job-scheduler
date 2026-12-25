-- V13: One-time / delayed job scheduling (additive only; V1-V12 untouched).
--
-- 1. schedule_type distinguishes recurring CRON jobs from single-shot ONCE jobs.
--    Existing rows default to CRON, preserving current behaviour.
-- 2. run_at is the UTC instant a ONCE job becomes eligible. For an immediate
--    submission it is set to the submission time; for a delayed submission it
--    is the requested future time. CRON jobs leave it NULL.
-- 3. schedule_expression becomes nullable: ONCE jobs have no cron expression.
-- 4. Shape CHECK enforces a valid combination:
--      CRON -> expression required, run_at NULL
--      ONCE -> run_at required, expression may be NULL
--
-- The durable run itself is created in the same transaction as the job row
-- (see JobService#createJob), so delayed work survives restarts and never
-- relies on in-memory timers.

ALTER TABLE jobs ADD COLUMN IF NOT EXISTS schedule_type VARCHAR(16) NOT NULL DEFAULT 'CRON';
ALTER TABLE jobs ADD COLUMN IF NOT EXISTS run_at TIMESTAMP;

ALTER TABLE jobs ALTER COLUMN schedule_expression DROP NOT NULL;

ALTER TABLE jobs DROP CONSTRAINT IF EXISTS chk_jobs_schedule_type;
ALTER TABLE jobs ADD CONSTRAINT chk_jobs_schedule_type
    CHECK (schedule_type IN ('CRON', 'ONCE'));

ALTER TABLE jobs DROP CONSTRAINT IF EXISTS chk_jobs_schedule_shape;
ALTER TABLE jobs ADD CONSTRAINT chk_jobs_schedule_shape CHECK (
    (schedule_type = 'CRON' AND schedule_expression IS NOT NULL AND run_at IS NULL)
    OR (schedule_type = 'ONCE' AND run_at IS NOT NULL)
);

CREATE INDEX IF NOT EXISTS idx_jobs_schedule_type ON jobs (schedule_type, status);
