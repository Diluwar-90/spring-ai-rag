package com.learning.rag.dto;

public record DocumentUploadResponse(
        String documentKey,
        int version,
        String filename,
        int documents,
        int chunks,
        boolean active,
        boolean duplicate,
        String message
) {
}

