-- V14: Recurring interval scheduling (additive only; V1-V13 untouched).
--
-- 1. interval_value / interval_unit describe fixed-rate recurrence for
--    schedule_type = 'INTERVAL'. Next slot is anchored on the previous
--    scheduled slot, not on worker completion.
-- 2. schedule_type CHECK now also allows 'INTERVAL'.
-- 3. Shape CHECK enforces a valid combination per schedule type:
--      CRON     -> schedule_expression required; run_at/interval columns NULL
--      INTERVAL -> interval_value > 0 and interval_unit required;
--                  expression/run_at NULL
--      ONCE     -> run_at required; expression/interval columns NULL
-- 4. Due-candidate index supports selecting ACTIVE CRON/INTERVAL jobs whose
--    next_run_at is due or not yet computed.

ALTER TABLE jobs ADD COLUMN IF NOT EXISTS interval_value INTEGER;
ALTER TABLE jobs ADD COLUMN IF NOT EXISTS interval_unit VARCHAR(16);

ALTER TABLE jobs DROP CONSTRAINT IF EXISTS chk_jobs_schedule_type;
ALTER TABLE jobs ADD CONSTRAINT chk_jobs_schedule_type
    CHECK (schedule_type IN ('CRON', 'INTERVAL', 'ONCE'));

ALTER TABLE jobs DROP CONSTRAINT IF EXISTS chk_jobs_schedule_shape;
ALTER TABLE jobs ADD CONSTRAINT chk_jobs_schedule_shape CHECK (
    (schedule_type = 'CRON'
        AND schedule_expression IS NOT NULL
        AND run_at IS NULL
        AND interval_value IS NULL
        AND interval_unit IS NULL)
    OR (schedule_type = 'INTERVAL'
        AND schedule_expression IS NULL
        AND run_at IS NULL
        AND interval_value IS NOT NULL
        AND interval_value > 0
        AND interval_unit IN ('SECONDS', 'MINUTES', 'HOURS', 'DAYS'))
    OR (schedule_type = 'ONCE'
        AND run_at IS NOT NULL
        AND interval_value IS NULL
        AND interval_unit IS NULL)
);

CREATE INDEX IF NOT EXISTS idx_jobs_due_schedule
    ON jobs (status, schedule_type, next_run_at);
