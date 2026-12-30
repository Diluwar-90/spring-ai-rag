CREATE TABLE IF NOT EXISTS audit_log (
    id BIGSERIAL PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    actor VARCHAR(160) NOT NULL,
    roles VARCHAR(120) NOT NULL,
    action VARCHAR(64) NOT NULL,
    method VARCHAR(10) NOT NULL,
    path VARCHAR(255) NOT NULL,
    resource VARCHAR(200),
    status INT NOT NULL,
    outcome VARCHAR(32) NOT NULL,
    ip_address VARCHAR(64),
    details VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_audit_log_tenant_created_at
    ON audit_log (tenant_id, created_at DESC);

CREATE INDEX IF NOT EXISTS idx_audit_log_action_created_at
    ON audit_log (action, created_at DESC);

-- Optional Defense-in-Depth: PostgreSQL Row-Level Security (RLS)
-- Enable in production when every DB transaction executes:
--   SELECT set_config('app.current_tenant', '<tenant_id>', true);
--
-- ALTER TABLE document_registry ENABLE ROW LEVEL SECURITY;
-- CREATE POLICY tenant_isolation_document_registry ON document_registry
--     USING (tenant_id = current_setting('app.current_tenant', true));
--
-- ALTER TABLE audit_log ENABLE ROW LEVEL SECURITY;
-- CREATE POLICY tenant_isolation_audit_log ON audit_log
--     USING (tenant_id = current_setting('app.current_tenant', true));
--
-- ALTER TABLE vector_store ENABLE ROW LEVEL SECURITY;
-- CREATE POLICY tenant_isolation_vector_store ON vector_store
--     USING (metadata->>'tenant_id' = current_setting('app.current_tenant', true));

