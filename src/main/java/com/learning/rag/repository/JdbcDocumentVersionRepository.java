package com.learning.rag.repository;

import com.learning.rag.dto.DocumentVersion;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class JdbcDocumentVersionRepository implements DocumentVersionRepository {

    private static final RowMapper<DocumentVersion> ROW_MAPPER = (rs, rowNum) -> new DocumentVersion(
            rs.getString("tenant_id"),
            rs.getString("document_key"),
            rs.getInt("version"),
            rs.getString("filename"),
            rs.getString("content_hash"),
            rs.getInt("chunk_count"),
            rs.getBoolean("is_active"),
            rs.getTimestamp("uploaded_at").toInstant()
    );

    private final JdbcTemplate jdbcTemplate;

    public JdbcDocumentVersionRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void ensureSchema() {
        jdbcTemplate.execute("""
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
                )
                """);
        jdbcTemplate.execute("""
                CREATE INDEX IF NOT EXISTS idx_document_registry_tenant_key_active
                    ON document_registry (tenant_id, document_key, is_active)
                """);
    }

    @Override
    public void lockDocument(String tenantId, String documentKey) {
        String lockKey = tenantId + ":" + documentKey;
        jdbcTemplate.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", Object.class, lockKey);
    }

    @Override
    public Optional<DocumentVersion> findActiveVersion(String tenantId, String documentKey) {
        List<DocumentVersion> results = jdbcTemplate.query("""
                SELECT tenant_id, document_key, version, filename, content_hash, chunk_count, is_active, uploaded_at
                FROM document_registry
                WHERE tenant_id = ? AND document_key = ? AND is_active = TRUE
                ORDER BY version DESC
                LIMIT 1
                """, ROW_MAPPER, tenantId, documentKey);
        return results.stream().findFirst();
    }

    @Override
    public Optional<DocumentVersion> findVersion(String tenantId, String documentKey, int version) {
        List<DocumentVersion> results = jdbcTemplate.query("""
                SELECT tenant_id, document_key, version, filename, content_hash, chunk_count, is_active, uploaded_at
                FROM document_registry
                WHERE tenant_id = ? AND document_key = ? AND version = ?
                LIMIT 1
                """, ROW_MAPPER, tenantId, documentKey, version);
        return results.stream().findFirst();
    }

    @Override
    public int findMaxVersion(String tenantId, String documentKey) {
        Integer max = jdbcTemplate.queryForObject("""
                SELECT COALESCE(MAX(version), 0)
                FROM document_registry
                WHERE tenant_id = ? AND document_key = ?
                """, Integer.class, tenantId, documentKey);
        return max == null ? 0 : max;
    }

    @Override
    public List<DocumentVersion> listActiveDocuments(String tenantId) {
        return jdbcTemplate.query("""
                SELECT tenant_id, document_key, version, filename, content_hash, chunk_count, is_active, uploaded_at
                FROM document_registry
                WHERE tenant_id = ? AND is_active = TRUE
                ORDER BY uploaded_at DESC, document_key ASC
                """, ROW_MAPPER, tenantId);
    }

    @Override
    public List<DocumentVersion> listVersions(String tenantId, String documentKey) {
        return jdbcTemplate.query("""
                SELECT tenant_id, document_key, version, filename, content_hash, chunk_count, is_active, uploaded_at
                FROM document_registry
                WHERE tenant_id = ? AND document_key = ?
                ORDER BY version DESC
                """, ROW_MAPPER, tenantId, documentKey);
    }

    @Override
    public DocumentVersion insertVersion(
            String tenantId,
            String documentKey,
            int version,
            String filename,
            String contentHash,
            int chunkCount,
            boolean active,
            Instant uploadedAt) {
        jdbcTemplate.update("""
                INSERT INTO document_registry
                    (tenant_id, document_key, version, filename, content_hash, chunk_count, is_active, uploaded_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                tenantId,
                documentKey,
                version,
                filename,
                contentHash,
                chunkCount,
                active,
                Timestamp.from(uploadedAt));
        return new DocumentVersion(tenantId, documentKey, version, filename, contentHash, chunkCount, active, uploadedAt);
    }

    @Override
    public void deactivateAllVersions(String tenantId, String documentKey) {
        jdbcTemplate.update("""
                UPDATE document_registry
                SET is_active = FALSE
                WHERE tenant_id = ? AND document_key = ? AND is_active = TRUE
                """, tenantId, documentKey);

        jdbcTemplate.update("""
                UPDATE vector_store
                SET metadata = jsonb_set(metadata::jsonb, '{is_active}', 'false'::jsonb, true)::json
                WHERE metadata->>'tenant_id' = ?
                  AND metadata->>'document_key' = ?
                  AND COALESCE(metadata->>'is_active', 'false') = 'true'
                """, tenantId, documentKey);
    }

    @Override
    public void deactivateOtherVersions(String tenantId, String documentKey, int excludedVersion) {
        jdbcTemplate.update("""
                UPDATE document_registry
                SET is_active = FALSE
                WHERE tenant_id = ? AND document_key = ? AND version <> ? AND is_active = TRUE
                """, tenantId, documentKey, excludedVersion);

        jdbcTemplate.update("""
                UPDATE vector_store
                SET metadata = jsonb_set(metadata::jsonb, '{is_active}', 'false'::jsonb, true)::json
                WHERE metadata->>'tenant_id' = ?
                  AND metadata->>'document_key' = ?
                  AND metadata->>'version' <> ?
                  AND COALESCE(metadata->>'is_active', 'false') = 'true'
                """, tenantId, documentKey, String.valueOf(excludedVersion));
    }

    @Override
    public void activateVersion(String tenantId, String documentKey, int version) {
        jdbcTemplate.update("""
                UPDATE document_registry
                SET is_active = TRUE
                WHERE tenant_id = ? AND document_key = ? AND version = ?
                """, tenantId, documentKey, version);

        jdbcTemplate.update("""
                UPDATE vector_store
                SET metadata = jsonb_set(metadata::jsonb, '{is_active}', 'true'::jsonb, true)::json
                WHERE metadata->>'tenant_id' = ?
                  AND metadata->>'document_key' = ?
                  AND metadata->>'version' = ?
                """, tenantId, documentKey, String.valueOf(version));
    }

    @Override
    public void deleteAllVersions(String tenantId, String documentKey) {
        jdbcTemplate.update("""
                DELETE FROM document_registry
                WHERE tenant_id = ? AND document_key = ?
                """, tenantId, documentKey);
    }
}

