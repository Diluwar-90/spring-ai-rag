package com.learning.rag.service;

import com.learning.rag.config.AppGuardrailProperties;
import com.learning.rag.config.AppScalabilityProperties;
import com.learning.rag.dto.DocumentUploadResponse;
import com.learning.rag.dto.DocumentVersion;
import com.learning.rag.exception.DocumentNotFoundException;
import com.learning.rag.guardrail.GuardrailService;
import com.learning.rag.guardrail.PiiRedactor;
import com.learning.rag.repository.InMemoryDocumentVersionRepository;
import com.learning.rag.scalability.InMemoryRagCacheService;
import com.learning.rag.security.TenantContext;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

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

        service = new DocumentIngestionService(
                vectorStore,
                chunkingService,
                guardrailService,
                versionRepository,
                new InMemoryRagCacheService(new AppScalabilityProperties().getCache()));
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

    @Test
    void parsesRealPdfAndDocxDocuments() throws Exception {
        DocumentChunkingService realChunker = new DocumentChunkingService();
        AppGuardrailProperties props = new AppGuardrailProperties();
        @SuppressWarnings("unchecked")
        ObjectProvider<ModerationModel> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        DocumentIngestionService realService = new DocumentIngestionService(
                vectorStore,
                realChunker,
                new GuardrailService(props, new PiiRedactor(), provider),
                versionRepository,
                new InMemoryRagCacheService(new AppScalabilityProperties().getCache()));

        byte[] pdfBytes = createPdfBytes("Annual leave policy allows twenty paid days each year.");
        MockMultipartFile pdfFile = new MockMultipartFile("file", "policy.pdf", "application/pdf", pdfBytes);
        DocumentUploadResponse pdfResp = realService.uploadDocument(pdfFile, "pdf-policy");
        assertThat(pdfResp.version()).isEqualTo(1);
        assertThat(pdfResp.chunks()).isGreaterThanOrEqualTo(1);

        byte[] docxBytes = createDocxBytes("Remote work policy allows three days per week from home.");
        MockMultipartFile docxFile = new MockMultipartFile(
                "file",
                "remote.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                docxBytes);
        DocumentUploadResponse docxResp = realService.uploadDocument(docxFile, "docx-policy");
        assertThat(docxResp.version()).isEqualTo(1);
        assertThat(docxResp.chunks()).isGreaterThanOrEqualTo(1);

        verify(vectorStore, times(2)).add(anyList());
    }

    @Test
    void rejectsBlankPdfCorruptPdfAndZeroChunkOutputWithoutDeactivatingOldVersion() throws Exception {
        when(chunkingService.splitDocuments(anyList())).thenReturn(List.of(
                Document.builder().text("Valid v1 leave policy.").build()
        ));

        MockMultipartFile validV1 = new MockMultipartFile(
                "file", "policy.txt", "text/plain", "Valid v1 leave policy.".getBytes(StandardCharsets.UTF_8));
        service.uploadDocument(validV1, "leave-policy");

        // Blank (scanned/image-only) PDF
        MockMultipartFile blankPdf = new MockMultipartFile(
                "file", "scanned.pdf", "application/pdf", createBlankPdfBytes());
        assertThatThrownBy(() -> service.uploadDocument(blankPdf, "leave-policy"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no extractable text");

        // Corrupt PDF
        MockMultipartFile corruptPdf = new MockMultipartFile(
                "file", "corrupt.pdf", "application/pdf", "%PDF-1.4\ncorrupted-binary-stream".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> service.uploadDocument(corruptPdf, "leave-policy"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unable to parse document");

        // Zero chunks produced by chunker
        when(chunkingService.splitDocuments(anyList())).thenReturn(List.of());
        MockMultipartFile emptyChunkTxt = new MockMultipartFile(
                "file", "tiny.txt", "text/plain", "Hi.".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> service.uploadDocument(emptyChunkTxt, "leave-policy"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no indexable chunks");

        // v1 must still be the sole active version and vectorStore.add called only once
        verify(vectorStore, times(1)).add(anyList());
        assertThat(service.listActiveDocuments()).hasSize(1);
        assertThat(service.listActiveDocuments().get(0).version()).isEqualTo(1);
    }

    private byte[] createPdfBytes(String text) throws IOException {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                content.newLineAtOffset(50, 700);
                content.showText(text);
                content.endText();
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    private byte[] createBlankPdfBytes() throws IOException {
        try (PDDocument document = new PDDocument();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.save(out);
            return out.toByteArray();
        }
    }

    private byte[] createDocxBytes(String text) throws IOException {
        String contentTypes = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                  <Default Extension="xml" ContentType="application/xml"/>
                  <Override PartName="/word/document.xml"
                            ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
                </Types>
                """;
        String rels = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1"
                                Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument"
                                Target="word/document.xml"/>
                </Relationships>
                """;
        String documentXml = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:r><w:t>%s</w:t></w:r></w:p>
                  </w:body>
                </w:document>
                """.formatted(text);

        try (ByteArrayOutputStream out = new ByteArrayOutputStream();
             ZipOutputStream zip = new ZipOutputStream(out)) {
            writeZipEntry(zip, "[Content_Types].xml", contentTypes);
            writeZipEntry(zip, "_rels/.rels", rels);
            writeZipEntry(zip, "word/document.xml", documentXml);
            zip.finish();
            return out.toByteArray();
        }
    }

    private void writeZipEntry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
