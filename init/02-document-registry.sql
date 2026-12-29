CREATE TABLE IF NOT EXISTS document_registry (
    id BIGSERIAL PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    document_key VARCHAR(160) NOT NULL,
    version INT NOT NULL,
    filename VARCHAR(120) NOT NULL,
    content_hash VARCHAR(64) NOT NULL,
    chunk_count INT NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    uploaded_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    UNIQUE (tenant_id, document_key, version)
);

CREATE INDEX IF NOT EXISTS idx_document_registry_tenant_key_active
    ON document_registry (tenant_id, document_key, is_active);

