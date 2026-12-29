package com.learning.rag.service;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentIngestionServiceTest {

    @Test
    void attachesFilenameAndChunkIndexMetadataToChunks() throws Exception {
        VectorStore vectorStore = mock(VectorStore.class);
        DocumentChunkingService chunkingService = mock(DocumentChunkingService.class);
        DocumentIngestionService service = new DocumentIngestionService(vectorStore, chunkingService);

        when(chunkingService.splitDocuments(anyList())).thenAnswer(invocation -> {
            List<Document> docs = invocation.getArgument(0);
            Object filename = docs.get(0).getMetadata().get("filename");
            Document chunk0 = Document.builder().text("First chunk").metadata("filename", filename).build();
            Document chunk1 = Document.builder().text("Second chunk").metadata("filename", filename).build();
            return List.of(chunk0, chunk1);
        });

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "guide.txt",
                "text/plain",
                "Hello world content for ingestion.".getBytes(StandardCharsets.UTF_8)
        );

        int count = service.uploadDocument(file);

        assertThat(count).isEqualTo(1);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Document>> captor = ArgumentCaptor.forClass(List.class);
        verify(vectorStore).add(captor.capture());

        List<Document> storedChunks = captor.getValue();
        assertThat(storedChunks).hasSize(2);
        assertThat(storedChunks.get(0).getMetadata())
                .containsEntry("filename", "guide.txt")
                .containsEntry("chunk_index", 0);
        assertThat(storedChunks.get(1).getMetadata())
                .containsEntry("filename", "guide.txt")
                .containsEntry("chunk_index", 1);
    }
}

