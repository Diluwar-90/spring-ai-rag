package com.learning.rag.dto;

import java.time.Instant;

public record IngestionJob(
        String jobId,
        String tenantId,
        String documentKey,
        String filename,
        String contentType,
        String status,
        int attempts,
        Integer version,
        String errorMessage,
        Instant createdAt,
        Instant updatedAt
) {
}

