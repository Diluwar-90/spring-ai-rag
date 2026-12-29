package com.learning.rag.service;

import com.learning.rag.config.AppGuardrailProperties;
import com.learning.rag.dto.DocumentUploadResponse;
import com.learning.rag.dto.DocumentVersion;
import com.learning.rag.exception.DocumentNotFoundException;
import com.learning.rag.guardrail.GuardrailService;
import com.learning.rag.guardrail.PiiRedactor;
import com.learning.rag.repository.InMemoryDocumentVersionRepository;
import com.learning.rag.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.document.Document;
import org.springframework.ai.moderation.ModerationModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class DocumentIngestionServiceTest {

    private VectorStore vectorStore;
    private DocumentChunkingService chunkingService;
    private InMemoryDocumentVersionRepository versionRepository;
    private DocumentIngestionService service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        vectorStore = mock(VectorStore.class);
        chunkingService = mock(DocumentChunkingService.class);
        versionRepository = new InMemoryDocumentVersionRepository();
        AppGuardrailProperties props = new AppGuardrailProperties();
        ObjectProvider<ModerationModel> moderationProvider = mock(ObjectProvider.class);
        when(moderationProvider.getIfAvailable()).thenReturn(null);
        GuardrailService guardrailService = new GuardrailService(props, new PiiRedactor(), moderationProvider);

        service = new DocumentIngestionService(vectorStore, chunkingService, guardrailService, versionRepository);
        TenantContext.setTenantId("tenant-a");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void attachesVersionMetadataSanitizesFilenameAndRedactsPii() throws Exception {
        when(chunkingService.splitDocuments(anyList())).thenAnswer(invocation -> {
            List<Document> docs = invocation.getArgument(0);
            Object filename = docs.get(0).getMetadata().get("filename");
            Document chunk0 = Document.builder().text("Contact user@example.com").metadata("filename", filename).build();
            Document chunk1 = Document.builder().text("Second chunk").metadata("filename", filename).build();
            return List.of(chunk0, chunk1);
        });

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "../../guide.txt",
                "text/plain",
                "Hello world content for ingestion.".getBytes(StandardCharsets.UTF_8)
        );

        DocumentUploadResponse response = service.uploadDocument(file, "HR-Guide");

        assertThat(response.documentKey()).isEqualTo("hr-guide");
        assertThat(response.version()).isEqualTo(1);
        assertThat(response.filename()).isEqualTo("guide.txt");
        assertThat(response.documents()).isEqualTo(1);
        assertThat(response.chunks()).isEqualTo(2);
        assertThat(response.active()).isTrue();
        assertThat(response.duplicate()).isFalse();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<Document>> captor = ArgumentCaptor.forClass(List.class);
        verify(vectorStore).add(captor.capture());

        List<Document> storedChunks = captor.getValue();
        assertThat(storedChunks).hasSize(2);
        assertThat(storedChunks.get(0).getText()).isEqualTo("Contact [REDACTED_EMAIL]");
        assertThat(storedChunks.get(0).getMetadata())
                .containsEntry("filename", "guide.txt")
                .containsEntry("tenant_id", "tenant-a")
                .containsEntry("document_key", "hr-guide")
                .containsEntry("version", 1)
                .containsEntry("is_active", true)
                .containsEntry("chunk_index", 0)
                .containsKey("content_hash")
                .containsKey("uploaded_at");
    }

    @Test
    void skipsDuplicateUploadIncrementsNewVersionAndSupportsRollbackAndDelete() throws Exception {
        when(chunkingService.splitDocuments(anyList())).thenAnswer(invocation -> {
            List<Document> docs = invocation.getArgument(0);
            return List.of(Document.builder().text(docs.get(0).getText()).build());
        });

        MockMultipartFile v1 = new MockMultipartFile(
                "file", "policy.txt", "text/plain", "Annual leave is 20 days.".getBytes(StandardCharsets.UTF_8));
        MockMultipartFile v1Duplicate = new MockMultipartFile(
                "file", "policy.txt", "text/plain", "Annual leave is 20 days.".getBytes(StandardCharsets.UTF_8));
        MockMultipartFile v2 = new MockMultipartFile(
                "file", "policy.txt", "text/plain", "Annual leave is 25 days.".getBytes(StandardCharsets.UTF_8));

        DocumentUploadResponse r1 = service.uploadDocument(v1, "hr-policy");
        DocumentUploadResponse rDup = service.uploadDocument(v1Duplicate, "hr-policy");
        DocumentUploadResponse r2 = service.uploadDocument(v2, "hr-policy");

        assertThat(r1.version()).isEqualTo(1);
        assertThat(rDup.duplicate()).isTrue();
        assertThat(rDup.version()).isEqualTo(1);
        assertThat(r2.version()).isEqualTo(2);
        assertThat(r2.duplicate()).isFalse();

        // Only v1 and v2 embedded — duplicate was skipped
        verify(vectorStore, times(2)).add(anyList());

        List<DocumentVersion> versions = service.listVersions("hr-policy");
        assertThat(versions).hasSize(2);
        assertThat(versions.get(0).version()).isEqualTo(2);
        assertThat(versions.get(0).active()).isTrue();
        assertThat(versions.get(1).version()).isEqualTo(1);
        assertThat(versions.get(1).active()).isFalse();

        // Rollback to v1
        DocumentVersion rolledBack = service.rollbackVersion("hr-policy", 1);
        assertThat(rolledBack.version()).isEqualTo(1);
        assertThat(rolledBack.active()).isTrue();
        assertThat(service.listActiveDocuments()).hasSize(1);
        assertThat(service.listActiveDocuments().get(0).version()).isEqualTo(1);

        // Soft delete keeps version history
        service.deleteDocument("hr-policy", false);
        assertThat(service.listActiveDocuments()).isEmpty();
        assertThat(service.listVersions("hr-policy")).hasSize(2);

        // Purge deletes from vector store and registry
        service.deleteDocument("hr-policy", true);
        verify(vectorStore).delete(any(Filter.Expression.class));
        assertThatThrownBy(() -> service.listVersions("hr-policy"))
                .isInstanceOf(DocumentNotFoundException.class);
    }

    @Test
    void rejectsSpoofedPdfExtensionWhenContentIsPlainText() {
        MockMultipartFile spoofedFile = new MockMultipartFile(
                "file",
                "fake.pdf",
                "application/pdf",
                "just plain text, not a real PDF".getBytes(StandardCharsets.UTF_8)
        );

        assertThatThrownBy(() -> service.uploadDocument(spoofedFile))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("File content does not match");
        verifyNoInteractions(vectorStore);
    }
}
