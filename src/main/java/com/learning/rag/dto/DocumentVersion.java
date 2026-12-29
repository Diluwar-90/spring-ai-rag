package com.learning.rag.dto;

import java.time.Instant;

public record DocumentVersion(
        String tenantId,
        String documentKey,
        int version,
        String filename,
        String contentHash,
        int chunkCount,
        boolean active,
        Instant uploadedAt
) {
}

