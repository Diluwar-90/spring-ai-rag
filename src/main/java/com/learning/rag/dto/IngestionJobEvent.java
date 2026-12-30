package com.learning.rag.dto;

public record IngestionJobEvent(
        String jobId,
        String tenantId,
        String documentKey,
        String filename,
        String contentType,
        String base64Content,
        int attempt,
        String actor,
        String roles
) {
}

