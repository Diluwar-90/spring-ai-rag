package com.learning.rag.service;

import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TextSplitter;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class DocumentChunkingService {

    public static final int MAX_NUM_CHUNKS = 10_000;

    private final TextSplitter textSplitter;

    public DocumentChunkingService() {
        this.textSplitter = TokenTextSplitter.builder()
                .withChunkSize(500)
                .withMinChunkSizeChars(100)
                .withMinChunkLengthToEmbed(10)
                .withMaxNumChunks(MAX_NUM_CHUNKS)
                .withChunkOverlap(50)
                .withKeepSeparator(true)
                .build();
    }

    public List<Document> splitDocuments(List<Document> documents) {
        if (documents == null || documents.isEmpty()) {
            return List.of();
        }
        List<Document> nonBlankDocuments = documents.stream()
                .filter(doc -> doc != null && doc.getText() != null && !doc.getText().isBlank())
                .toList();
        if (nonBlankDocuments.isEmpty()) {
            return List.of();
        }

        List<Document> chunks = textSplitter.apply(nonBlankDocuments);
        if (chunks.size() >= MAX_NUM_CHUNKS) {
            throw new IllegalArgumentException(
                    "Document exceeds maximum chunk limit (" + MAX_NUM_CHUNKS + "). Please split the document into smaller files.");
        }
        return chunks;
    }
}
