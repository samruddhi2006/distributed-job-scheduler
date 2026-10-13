-- Baseline schema snapshot for existing MVP.
-- Fresh DBs: creates full schema. Existing DBs: use `flyway baseline -baselineVersion=1`
-- before deploying (see docs/migration-runbook.md). All later changes are V2+.

CREATE TABLE IF NOT EXISTS jobs (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    description VARCHAR(1024),
    type VARCHAR(32) NOT NULL,
    schedule_expression VARCHAR(255) NOT NULL,
    max_retries INTEGER NOT NULL DEFAULT 3,
    retry_delay_seconds INTEGER NOT NULL DEFAULT 60,
    status VARCHAR(32) NOT NULL,
    created_at TIMESTAMP,
    updated_at TIMESTAMP,
    last_executed_at TIMESTAMP
);

CREATE TABLE IF NOT EXISTS workers (
    id BIGSERIAL PRIMARY KEY,
    worker_name VARCHAR(255) NOT NULL UNIQUE,
    host VARCHAR(255) NOT NULL,
    port INTEGER,
    status VARCHAR(32) NOT NULL,
    last_heartbeat TIMESTAMP,
    created_at TIMESTAMP,
    updated_at TIMESTAMP
);

CREATE TABLE IF NOT EXISTS job_execution (
    id BIGSERIAL PRIMARY KEY,
    job_id BIGINT NOT NULL REFERENCES jobs(id),
    worker_id BIGINT REFERENCES workers(id),
    status VARCHAR(32) NOT NULL,
    start_time TIMESTAMP,
    end_time TIMESTAMP,
    attempt_number INTEGER NOT NULL DEFAULT 1,
    error_message TEXT,
    created_at TIMESTAMP,
    retry_count INTEGER NOT NULL DEFAULT 0
);

CREATE INDEX IF NOT EXISTS idx_job_status ON jobs(status);
CREATE INDEX IF NOT EXISTS idx_exec_job_status ON job_execution(job_id, status);
CREATE INDEX IF NOT EXISTS idx_worker_status_hb ON workers(status, last_heartbeat);
