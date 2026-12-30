package com.learning.rag.dto;

import java.time.Instant;

public record AuditEvent(
        Long id,
        String tenantId,
        String actor,
        String roles,
        String action,
        String method,
        String path,
        String resource,
        int status,
        String outcome,
        String ipAddress,
        String details,
        Instant createdAt
) {
}

