-- V17__execution_history_monitoring.sql
-- Add run-level timing columns (additive, V1–V16 untouched)
-- 1. Add new columns to job_run (nullable initially, back‑fill later)
ALTER TABLE job_run ADD COLUMN IF NOT EXISTS started_at TIMESTAMP;
ALTER TABLE job_run ADD COLUMN IF NOT EXISTS completed_at TIMESTAMP;
ALTER TABLE job_run ADD COLUMN IF NOT EXISTS duration_ms BIGINT;

-- 2. Back‑fill started_at / completed_at / duration_ms from the associated attempts.
--    For each run, the first attempt start is the run start, the last attempt end is the run completion.
--    If a run has no attempts, the fields remain NULL (preserves legacy behaviour).

UPDATE job_run r
SET    started_at = sub.first_started,
       completed_at = sub.last_ended,
       duration_ms = sub.duration_ms
FROM   (SELECT a.run_id,
               MIN(a.started_at)            AS first_started,
               MAX(a.ended_at)              AS last_ended,
               CASE WHEN MIN(a.started_at) IS NOT NULL
                    AND MAX(a.ended_at) IS NOT NULL
                    AND MAX(a.ended_at) >= MIN(a.started_at)
                    THEN EXTRACT(EPOCH FROM (MAX(a.ended_at) - MIN(a.started_at))) * 1000
                    ELSE NULL END          AS duration_ms
        FROM   job_attempt a
        GROUP  BY a.run_id) sub
WHERE   sub.run_id = r.id;

-- 3. Add indexes that support the new monitoring queries.
--    Index for global run listing sorted by creation time.
CREATE INDEX IF NOT EXISTS idx_run_created_at ON job_run (created_at DESC, id DESC);

--    Index for job‑specific history ordered by start time.
CREATE INDEX IF NOT EXISTS idx_run_job_started ON job_run (job_id, started_at DESC, id DESC);

--    Index for worker‑specific history.
CREATE INDEX IF NOT EXISTS idx_run_worker_started ON job_run (owner_worker_id, started_at DESC);

--    Index for status + started time trends (used by long‑running queries).
CREATE INDEX IF NOT EXISTS idx_run_status_started ON job_run (status, started_at DESC)
WHERE started_at IS NOT NULL;

--    Index for duration‑based filtering (long‑running detection).
CREATE INDEX IF NOT EXISTS idx_run_duration ON job_run (duration_ms) WHERE duration_ms IS NOT NULL;
