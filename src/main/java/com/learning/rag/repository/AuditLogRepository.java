package com.learning.rag.repository;

import com.learning.rag.dto.AuditEvent;

import java.util.List;

public interface AuditLogRepository {

    void ensureSchema();

    void save(AuditEvent event);

    List<AuditEvent> findRecentByTenant(String tenantId, int limit);
}

