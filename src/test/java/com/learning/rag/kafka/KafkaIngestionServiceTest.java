package com.learning.rag.kafka;

import com.learning.rag.config.AppGuardrailProperties;
import com.learning.rag.config.AppScalabilityProperties;
import com.learning.rag.dto.DocumentUploadResponse;
import com.learning.rag.dto.IngestionJob;
import com.learning.rag.dto.IngestionJobEvent;
import com.learning.rag.guardrail.GuardrailService;
import com.learning.rag.guardrail.PiiRedactor;
import com.learning.rag.repository.InMemoryIngestionJobRepository;
import com.learning.rag.security.TenantContext;
import com.learning.rag.service.DocumentIngestionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.moderation.ModerationModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class KafkaIngestionServiceTest {

    private KafkaTemplate<String, String> kafkaTemplate;
    private InMemoryIngestionJobRepository jobRepository;
    private DocumentIngestionService ingestionService;
    private KafkaIngestionService service;
    private AppScalabilityProperties props;
    private final ObjectMapper mapper = new ObjectMapper();

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        props = new AppScalabilityProperties();
        props.getKafka().setEnabled(true);
        props.getKafka().setMaxRetries(1);

        kafkaTemplate = mock(KafkaTemplate.class);
        ObjectProvider<KafkaTemplate<String, String>> kafkaProvider = mock(ObjectProvider.class);
        when(kafkaProvider.getIfAvailable()).thenReturn(kafkaTemplate);

        jobRepository = new InMemoryIngestionJobRepository();
        ingestionService = mock(DocumentIngestionService.class);
        when(ingestionService.normalizeDocumentKey(anyString())).thenAnswer(inv -> inv.getArgument(0));

        ObjectProvider<ModerationModel> modProvider = mock(ObjectProvider.class);
        when(modProvider.getIfAvailable()).thenReturn(null);
        GuardrailService guardrailService = new GuardrailService(new AppGuardrailProperties(), new PiiRedactor(), modProvider);

        service = new KafkaIngestionService(props, kafkaProvider, jobRepository, ingestionService, guardrailService);
        TenantContext.setTenantId("acme");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void submitsAsyncJobAndProcessesToCompleted() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "policy.txt", "text/plain", "Annual leave is 20 days.".getBytes(StandardCharsets.UTF_8));

        IngestionJob job = service.submitAsyncUpload(file, "hr-policy");
        assertThat(job.status()).isEqualTo("PENDING");
        assertThat(job.tenantId()).isEqualTo("acme");
        verify(kafkaTemplate).send(eq("rag.document.ingestion"), eq("acme:hr-policy"), anyString());

        when(ingestionService.uploadDocument(any(MultipartFile.class), eq("hr-policy")))
                .thenReturn(new DocumentUploadResponse("hr-policy", 2, "policy.txt", 1, 1, true, false, "ok"));

        IngestionJobEvent event = new IngestionJobEvent(
                job.jobId(), "acme", "hr-policy", "policy.txt", "text/plain",
                Base64.getEncoder().encodeToString("Annual leave is 20 days.".getBytes(StandardCharsets.UTF_8)),
                1, "editor-1", "EDITOR");
        service.processEventPayload(mapper.writeValueAsString(event));

        TenantContext.setTenantId("acme");
        IngestionJob updated = service.getJob(job.jobId());
        assertThat(updated.status()).isEqualTo("COMPLETED");
        assertThat(updated.version()).isEqualTo(2);
    }

    @Test
    void retriesTransientFailureAndRoutesToDltAfterMaxRetries() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "policy.txt", "text/plain", "Policy text".getBytes(StandardCharsets.UTF_8));
        IngestionJob job = service.submitAsyncUpload(file, "hr-policy");

        when(ingestionService.uploadDocument(any(MultipartFile.class), eq("hr-policy")))
                .thenThrow(new RuntimeException("OpenAI timeout"));

        IngestionJobEvent attempt1 = new IngestionJobEvent(
                job.jobId(), "acme", "hr-policy", "policy.txt", "text/plain",
                Base64.getEncoder().encodeToString("Policy text".getBytes(StandardCharsets.UTF_8)),
                1, "editor-1", "EDITOR");
        service.processEventPayload(mapper.writeValueAsString(attempt1));
        TenantContext.setTenantId("acme");
        assertThat(service.getJob(job.jobId()).status()).isEqualTo("PENDING");

        IngestionJobEvent attempt2 = new IngestionJobEvent(
                job.jobId(), "acme", "hr-policy", "policy.txt", "text/plain",
                Base64.getEncoder().encodeToString("Policy text".getBytes(StandardCharsets.UTF_8)),
                2, "editor-1", "EDITOR");
        service.processEventPayload(mapper.writeValueAsString(attempt2));
        TenantContext.setTenantId("acme");
        assertThat(service.getJob(job.jobId()).status()).isEqualTo("DEAD_LETTER");
        verify(kafkaTemplate).send(eq("rag.document.ingestion.dlt"), eq(job.jobId()), anyString());
    }

    @Test
    void routesNonRetryableErrorDirectlyToDlt() throws Exception {
        MockMultipartFile file = new MockMultipartFile(
                "file", "corrupt.pdf", "application/pdf", "%PDF-bad".getBytes(StandardCharsets.UTF_8));
        IngestionJob job = service.submitAsyncUpload(file, "bad-doc");

        when(ingestionService.uploadDocument(any(MultipartFile.class), eq("bad-doc")))
                .thenThrow(new IllegalArgumentException("Corrupt PDF"));

        IngestionJobEvent event = new IngestionJobEvent(
                job.jobId(), "acme", "bad-doc", "corrupt.pdf", "application/pdf",
                Base64.getEncoder().encodeToString("%PDF-bad".getBytes(StandardCharsets.UTF_8)),
                1, "editor-1", "EDITOR");
        service.processEventPayload(mapper.writeValueAsString(event));

        TenantContext.setTenantId("acme");
        assertThat(service.getJob(job.jobId()).status()).isEqualTo("DEAD_LETTER");
        verify(kafkaTemplate).send(eq("rag.document.ingestion.dlt"), eq(job.jobId()), anyString());
    }
}

