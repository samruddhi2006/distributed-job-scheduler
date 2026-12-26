-- Worker management hardening (additive only; V1-V14 untouched).
--
-- Separates administrative intent (enabled / draining) and liveness
-- (ONLINE -> STALE -> OFFLINE, UNKNOWN before first heartbeat) from the
-- legacy `status` column, which remains a derived compatibility summary:
--   disabled                -> OFFLINE
--   draining                -> DRAINING
--   enabled + ONLINE        -> ACTIVE
--   enabled + not ONLINE    -> INACTIVE

ALTER TABLE workers ADD COLUMN IF NOT EXISTS enabled BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE workers ADD COLUMN IF NOT EXISTS draining BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE workers ADD COLUMN IF NOT EXISTS liveness VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN';

-- Backfill from the legacy status without changing observable availability.
UPDATE workers
SET enabled = FALSE,
    draining = FALSE,
    liveness = 'OFFLINE'
WHERE status = 'OFFLINE';

UPDATE workers
SET draining = TRUE,
    liveness = CASE WHEN last_heartbeat IS NULL THEN 'UNKNOWN' ELSE 'ONLINE' END
WHERE status = 'DRAINING';

UPDATE workers
SET liveness = 'STALE'
WHERE status = 'INACTIVE' AND liveness = 'UNKNOWN';

UPDATE workers
SET liveness = 'ONLINE'
WHERE status = 'ACTIVE' AND last_heartbeat IS NOT NULL AND liveness = 'UNKNOWN';

ALTER TABLE workers DROP CONSTRAINT IF EXISTS chk_workers_liveness;
ALTER TABLE workers ADD CONSTRAINT chk_workers_liveness
    CHECK (liveness IN ('ONLINE', 'STALE', 'OFFLINE', 'UNKNOWN'));

-- Selection scans enabled, non-draining, online workers.
CREATE INDEX IF NOT EXISTS idx_workers_selectable
    ON workers (enabled, draining, liveness, status);
