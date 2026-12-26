-- Worker lifecycle hardening (additive only; V1-V9 untouched).
--
-- 1. DRAINING status: a worker that has been asked to stop receiving new
--    work but is still finishing in-flight leases. Excluded from selection
--    (selection only ever considers ACTIVE), never resurrected by a
--    heartbeat, cleared by re-registration.
-- 2. capabilities: comma-separated executor types the worker can run
--    (e.g. 'API,SCRIPT'). NULL/blank = all types (backwards compatible).
-- 3. software_version: advertised by the worker on registration/heartbeat.
-- 4. max_concurrency: max concurrent RUNNING runs the worker accepts.
--    NULL = unlimited (preserves the pre-capacity behaviour for old rows).

ALTER TABLE workers DROP CONSTRAINT IF EXISTS chk_workers_status;
ALTER TABLE workers ADD CONSTRAINT chk_workers_status
    CHECK (status IN ('ACTIVE', 'INACTIVE', 'OFFLINE', 'DRAINING'));

ALTER TABLE workers ADD COLUMN IF NOT EXISTS capabilities VARCHAR(512);
ALTER TABLE workers ADD COLUMN IF NOT EXISTS software_version VARCHAR(64);
ALTER TABLE workers ADD COLUMN IF NOT EXISTS max_concurrency INTEGER;

ALTER TABLE workers DROP CONSTRAINT IF EXISTS chk_workers_max_concurrency;
ALTER TABLE workers ADD CONSTRAINT chk_workers_max_concurrency
    CHECK (max_concurrency IS NULL OR max_concurrency >= 1);

-- Capacity checks scan RUNNING runs by owner; keep that path indexed.
CREATE INDEX IF NOT EXISTS idx_run_owner_status ON job_run (owner_worker_id, status);
