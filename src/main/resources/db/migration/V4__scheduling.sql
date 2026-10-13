-- Phase 5: scheduling cursor for occurrence-based dispatch (correction 3).
-- last_slot_at / next_run_at are UTC instants (LocalDateTime); wall-clock math
-- happens in the job's zone in OccurrenceKeyGenerator. schedule_generation
-- lets future edits invalidate obsolete queued runs (reserved, default 0).

ALTER TABLE jobs ADD COLUMN IF NOT EXISTS last_slot_at TIMESTAMP;
ALTER TABLE jobs ADD COLUMN IF NOT EXISTS next_run_at TIMESTAMP;
ALTER TABLE jobs ADD COLUMN IF NOT EXISTS schedule_generation BIGINT DEFAULT 0;

CREATE INDEX IF NOT EXISTS idx_jobs_next_run ON jobs(status, next_run_at);
