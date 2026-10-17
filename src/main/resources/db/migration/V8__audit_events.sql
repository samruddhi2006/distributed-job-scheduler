-- Phase R Batch C: durable audit trail (additive; V1-V7 untouched).
--
-- GET /audit serves these rows to the dashboard's Audit page (previously a
-- placeholder because audit events only reached the server AUDIT log stream).
-- Rows are written in the SAME transaction as the mutation they describe:
-- if the mutation rolls back, no audit row survives; if the audit row cannot
-- be persisted, the mutation fails too. Detail text is redacted
-- (RedactionUtil) and truncated before insert. request_id correlates with the
-- X-Request-Id response header and the log pattern.

CREATE TABLE IF NOT EXISTS audit_events (
    id            BIGSERIAL PRIMARY KEY,
    created_at    TIMESTAMP    NOT NULL DEFAULT NOW(),
    actor         VARCHAR(100) NOT NULL,
    action        VARCHAR(80)  NOT NULL,
    resource_type VARCHAR(40),
    resource_id   VARCHAR(64),
    detail        VARCHAR(1000),
    request_id    VARCHAR(64)
);

-- Newest-first paging is the only read pattern for GET /audit.
CREATE INDEX IF NOT EXISTS idx_audit_created_at ON audit_events (created_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_audit_action ON audit_events (action);
CREATE INDEX IF NOT EXISTS idx_audit_actor ON audit_events (actor);
