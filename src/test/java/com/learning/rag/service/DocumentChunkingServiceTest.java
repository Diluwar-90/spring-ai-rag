package com.learning.rag.service;

import org.junit.jupiter.api.Test;
import org.springframework.ai.document.Document;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DocumentChunkingServiceTest {

    private final DocumentChunkingService chunkingService = new DocumentChunkingService();

    @Test
    void returnsEmptyListForNullEmptyOrBlankDocuments() {
        assertThat(chunkingService.splitDocuments(null)).isEmpty();
        assertThat(chunkingService.splitDocuments(List.of())).isEmpty();
        assertThat(chunkingService.splitDocuments(List.of(Document.builder().text("   \n\t ").build()))).isEmpty();
    }

    @Test
    void preservesMetadataAndSplitsLongDocumentIntoMultipleChunks() {
        String paragraph = "Employees receive twenty days of annual leave per calendar year and may carry over five days. ";
        String longText = paragraph.repeat(80);
        Document doc = Document.builder()
                .text(longText)
                .metadata(Map.of("filename", "policy.pdf", "document_key", "hr-policy"))
                .build();

        List<Document> chunks = chunkingService.splitDocuments(List.of(doc));

        assertThat(chunks.size()).isGreaterThan(1);
        for (Document chunk : chunks) {
            assertThat(chunk.getText()).isNotBlank();
            assertThat(chunk.getMetadata())
                    .containsEntry("filename", "policy.pdf")
                    .containsEntry("document_key", "hr-policy");
        }
    }

    @Test
    void skipsBlankDocumentsWhenMixedWithValidDocuments() {
        Document blank = Document.builder().text("   ").build();
        Document valid = Document.builder().text("Valid policy content that should definitely be indexed.").build();

        List<Document> chunks = chunkingService.splitDocuments(List.of(blank, valid));

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).getText()).contains("Valid policy content");
    }
}

