package com.learning.rag.dto;

public record Citation(
        int sourceNumber,
        String documentId,
        String filename,
        Integer chunkIndex,
        Double score,
        String excerpt
) {
}

