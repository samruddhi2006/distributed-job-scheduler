-- Phase R Batch B: indexes for the hot scheduler paths (additive, V1-V6 untouched).
--
-- 1. idx_run_status_lease: the reconciler's exact access path —
--    status = 'RUNNING' AND lease_expires_at < now() ORDER BY lease_expires_at, id.
--    Previously this fell back to a sequential scan as the table grows.
-- 2. idx_run_job_status: the overlap self-excluding check per dispatch —
--    job_id = ? AND status IN (...) AND id <> ?.
-- Both verified with EXPLAIN on small tables (planner seq-scans tiny tables
-- regardless, correctly); these indexes serve the workload as history grows.

CREATE INDEX IF NOT EXISTS idx_run_status_lease
    ON job_run(status, lease_expires_at, id);

CREATE INDEX IF NOT EXISTS idx_run_job_status
    ON job_run(job_id, status);
