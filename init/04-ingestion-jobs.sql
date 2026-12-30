CREATE TABLE IF NOT EXISTS ingestion_jobs (
    job_id VARCHAR(64) PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL,
    document_key VARCHAR(160) NOT NULL,
    filename VARCHAR(120) NOT NULL,
    content_type VARCHAR(120),
    status VARCHAR(32) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    version INT,
    error_message VARCHAR(500),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_ingestion_jobs_tenant_created_at
    ON ingestion_jobs (tenant_id, created_at DESC);

