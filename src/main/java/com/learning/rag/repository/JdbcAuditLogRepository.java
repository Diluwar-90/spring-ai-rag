package com.learning.rag.repository;

import com.learning.rag.dto.AuditEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.util.List;

@Repository
public class JdbcAuditLogRepository implements AuditLogRepository {

    private static final RowMapper<AuditEvent> ROW_MAPPER = (rs, rowNum) -> new AuditEvent(
            rs.getLong("id"),
            rs.getString("tenant_id"),
            rs.getString("actor"),
            rs.getString("roles"),
            rs.getString("action"),
            rs.getString("method"),
            rs.getString("path"),
            rs.getString("resource"),
            rs.getInt("status"),
            rs.getString("outcome"),
            rs.getString("ip_address"),
            rs.getString("details"),
            rs.getTimestamp("created_at").toInstant()
    );

    private final JdbcTemplate jdbcTemplate;

    public JdbcAuditLogRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void ensureSchema() {
        jdbcTemplate.execute("""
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
                )
                """);
        jdbcTemplate.execute("""
                CREATE INDEX IF NOT EXISTS idx_audit_log_tenant_created_at
                    ON audit_log (tenant_id, created_at DESC)
                """);
        jdbcTemplate.execute("""
                CREATE INDEX IF NOT EXISTS idx_audit_log_action_created_at
                    ON audit_log (action, created_at DESC)
                """);
    }

    @Override
    public void save(AuditEvent event) {
        jdbcTemplate.update("""
                INSERT INTO audit_log
                    (tenant_id, actor, roles, action, method, path, resource, status, outcome, ip_address, details, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                event.tenantId(),
                event.actor(),
                event.roles(),
                event.action(),
                event.method(),
                event.path(),
                event.resource(),
                event.status(),
                event.outcome(),
                event.ipAddress(),
                event.details(),
                Timestamp.from(event.createdAt()));
    }

    @Override
    public List<AuditEvent> findRecentByTenant(String tenantId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 500));
        return jdbcTemplate.query("""
                SELECT id, tenant_id, actor, roles, action, method, path, resource, status, outcome, ip_address, details, created_at
                FROM audit_log
                WHERE tenant_id = ?
                ORDER BY created_at DESC, id DESC
                LIMIT ?
                """, ROW_MAPPER, tenantId, safeLimit);
    }
}

