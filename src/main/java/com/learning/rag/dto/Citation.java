package com.learning.rag.dto;

public record Citation(
        int sourceNumber,
        String documentId,
        String documentKey,
        Integer version,
        String filename,
        Integer chunkIndex,
        Double score,
        String excerpt
) {
}

