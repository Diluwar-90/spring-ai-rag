package com.learning.rag.repository;

import com.learning.rag.dto.IngestionJob;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class JdbcIngestionJobRepository implements IngestionJobRepository {

    private static final RowMapper<IngestionJob> ROW_MAPPER = (rs, rowNum) -> {
        int rawVersion = rs.getInt("version");
        Integer version = rs.wasNull() ? null : rawVersion;
        return new IngestionJob(
                rs.getString("job_id"),
                rs.getString("tenant_id"),
                rs.getString("document_key"),
                rs.getString("filename"),
                rs.getString("content_type"),
                rs.getString("status"),
                rs.getInt("attempts"),
                version,
                rs.getString("error_message"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant()
        );
    };

    private final JdbcTemplate jdbcTemplate;

    public JdbcIngestionJobRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void ensureSchema() {
        jdbcTemplate.execute("""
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
                )
                """);
        jdbcTemplate.execute("""
                CREATE INDEX IF NOT EXISTS idx_ingestion_jobs_tenant_created_at
                    ON ingestion_jobs (tenant_id, created_at DESC)
                """);
    }

    @Override
    public IngestionJob create(IngestionJob job) {
        jdbcTemplate.update("""
                INSERT INTO ingestion_jobs
                    (job_id, tenant_id, document_key, filename, content_type, status, attempts, version, error_message, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                job.jobId(),
                job.tenantId(),
                job.documentKey(),
                job.filename(),
                job.contentType(),
                job.status(),
                job.attempts(),
                job.version(),
                job.errorMessage(),
                Timestamp.from(job.createdAt()),
                Timestamp.from(job.updatedAt()));
        return job;
    }

    @Override
    public Optional<IngestionJob> findByIdAndTenant(String jobId, String tenantId) {
        List<IngestionJob> results = jdbcTemplate.query("""
                SELECT job_id, tenant_id, document_key, filename, content_type, status, attempts, version, error_message, created_at, updated_at
                FROM ingestion_jobs
                WHERE job_id = ? AND tenant_id = ?
                LIMIT 1
                """, ROW_MAPPER, jobId, tenantId);
        return results.stream().findFirst();
    }

    @Override
    public List<IngestionJob> listRecentByTenant(String tenantId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 200));
        return jdbcTemplate.query("""
                SELECT job_id, tenant_id, document_key, filename, content_type, status, attempts, version, error_message, created_at, updated_at
                FROM ingestion_jobs
                WHERE tenant_id = ?
                ORDER BY created_at DESC
                LIMIT ?
                """, ROW_MAPPER, tenantId, safeLimit);
    }

    @Override
    public void updateStatus(String jobId, String status, int attempts, Integer version, String errorMessage) {
        String safeError = (errorMessage != null && errorMessage.length() > 500)
                ? errorMessage.substring(0, 500)
                : errorMessage;
        jdbcTemplate.update("""
                UPDATE ingestion_jobs
                SET status = ?, attempts = ?, version = ?, error_message = ?, updated_at = ?
                WHERE job_id = ?
                """,
                status,
                attempts,
                version,
                safeError,
                Timestamp.from(Instant.now()),
                jobId);
    }
}

