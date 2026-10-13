-- Phase 1A: durable logical-run + append-only attempt model (I1-I4).
-- Keeps legacy job_execution table untouched for read compat; new flow uses job_run/job_attempt.

ALTER TABLE jobs ADD COLUMN IF NOT EXISTS timezone VARCHAR(64) DEFAULT 'UTC';
ALTER TABLE jobs ADD COLUMN IF NOT EXISTS allow_overlap BOOLEAN DEFAULT false;
ALTER TABLE jobs ADD COLUMN IF NOT EXISTS payload TEXT;
ALTER TABLE jobs ADD COLUMN IF NOT EXISTS payload_version INTEGER DEFAULT 1;
ALTER TABLE jobs ADD COLUMN IF NOT EXISTS timeout_seconds INTEGER DEFAULT 30;
ALTER TABLE jobs ADD COLUMN IF NOT EXISTS priority INTEGER DEFAULT 5;
ALTER TABLE jobs ADD COLUMN IF NOT EXISTS version BIGINT;

CREATE TABLE IF NOT EXISTS job_run (
    id BIGSERIAL PRIMARY KEY,
    job_id BIGINT NOT NULL REFERENCES jobs(id),
    occurrence_key VARCHAR(255) NOT NULL,
    status VARCHAR(32) NOT NULL,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    max_attempts INTEGER NOT NULL,
    next_attempt_at TIMESTAMP,
    owner_worker_id BIGINT REFERENCES workers(id),
    lease_token UUID,
    fencing BIGINT NOT NULL DEFAULT 0,
    lease_expires_at TIMESTAMP,
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    UNIQUE(job_id, occurrence_key)
);

CREATE TABLE IF NOT EXISTS job_attempt (
    id BIGSERIAL PRIMARY KEY,
    run_id BIGINT NOT NULL REFERENCES job_run(id),
    attempt_number INTEGER NOT NULL,
    worker_id BIGINT REFERENCES workers(id),
    lease_token UUID NOT NULL,
    status VARCHAR(32) NOT NULL,
    output TEXT,
    error TEXT,
    started_at TIMESTAMP,
    ended_at TIMESTAMP,
    UNIQUE(run_id, attempt_number)
);

CREATE INDEX IF NOT EXISTS idx_run_status_next ON job_run(status, next_attempt_at);
CREATE INDEX IF NOT EXISTS idx_run_job ON job_run(job_id);
CREATE INDEX IF NOT EXISTS idx_attempt_run ON job_attempt(run_id);
