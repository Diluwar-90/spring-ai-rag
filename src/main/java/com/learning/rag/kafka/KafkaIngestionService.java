package com.learning.rag.kafka;

import com.learning.rag.config.AppScalabilityProperties;
import com.learning.rag.dto.DocumentUploadResponse;
import com.learning.rag.dto.IngestionJob;
import com.learning.rag.dto.IngestionJobEvent;
import com.learning.rag.exception.DocumentNotFoundException;
import com.learning.rag.exception.ServiceUnavailableException;
import com.learning.rag.guardrail.GuardrailService;
import com.learning.rag.repository.IngestionJobRepository;
import com.learning.rag.security.SecurityContext;
import com.learning.rag.security.SecurityPrincipal;
import com.learning.rag.security.TenantContext;
import com.learning.rag.service.DocumentIngestionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class KafkaIngestionService {

    private static final Logger log = LoggerFactory.getLogger(KafkaIngestionService.class);

    private final AppScalabilityProperties properties;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final IngestionJobRepository jobRepository;
    private final DocumentIngestionService ingestionService;
    private final GuardrailService guardrailService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public KafkaIngestionService(
            AppScalabilityProperties properties,
            ObjectProvider<KafkaTemplate<String, String>> kafkaTemplateProvider,
            IngestionJobRepository jobRepository,
            DocumentIngestionService ingestionService,
            GuardrailService guardrailService) {
        this.properties = properties;
        this.kafkaTemplate = kafkaTemplateProvider.getIfAvailable();
        this.jobRepository = jobRepository;
        this.ingestionService = ingestionService;
        this.guardrailService = guardrailService;
    }

    public IngestionJob submitAsyncUpload(MultipartFile file, String rawDocumentKey) throws IOException {
        if (!properties.getKafka().isEnabled() || kafkaTemplate == null) {
            throw new ServiceUnavailableException("Async Kafka ingestion is disabled or unavailable.");
        }
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("File is empty");
        }

        String tenantId = TenantContext.getTenantId();
        String filename = guardrailService.sanitizeFilename(file.getOriginalFilename());
        String documentKey = (rawDocumentKey == null || rawDocumentKey.isBlank())
                ? ingestionService.normalizeDocumentKey(filename.toLowerCase().replaceAll("[^a-z0-9._-]", "-"))
                : ingestionService.normalizeDocumentKey(rawDocumentKey);

        String jobId = UUID.randomUUID().toString();
        Instant now = Instant.now();
        IngestionJob job = new IngestionJob(
                jobId, tenantId, documentKey, filename, file.getContentType(),
                "PENDING", 0, null, null, now, now
        );
        jobRepository.create(job);

        SecurityPrincipal principal = SecurityContext.getPrincipal();
        String actor = principal == null ? "anonymous" : principal.subject();
        String roles = principal == null ? "" : principal.rolesCsv();
        String base64Content = Base64.getEncoder().encodeToString(file.getBytes());

        IngestionJobEvent event = new IngestionJobEvent(
                jobId, tenantId, documentKey, filename, file.getContentType(), base64Content, 1, actor, roles);
        publishToTopic(properties.getKafka().getIngestionTopic(), tenantId + ":" + documentKey, event);

        return job;
    }

    @KafkaListener(
            topics = "${app.scalability.kafka.ingestion-topic:rag.document.ingestion}",
            groupId = "${spring.kafka.consumer.group-id:spring-ai-rag-ingestion}",
            autoStartup = "${app.scalability.kafka.enabled:true}"
    )
    public void onIngestionEvent(String payload) {
        processEventPayload(payload);
    }

    public void processEventPayload(String payload) {
        IngestionJobEvent event;
        try {
            event = objectMapper.readValue(payload, IngestionJobEvent.class);
        } catch (RuntimeException ex) {
            log.error("Failed to deserialize Kafka ingestion event; routing raw error to DLT: {}", ex.getMessage());
            sendDltMetadata("unknown", "unknown", "unknown", 0, "Malformed ingestion event payload");
            return;
        }

        int attempt = Math.max(1, event.attempt());
        jobRepository.updateStatus(event.jobId(), "PROCESSING", attempt, null, null);

        TenantContext.setTenantId(event.tenantId());
        try {
            byte[] fileBytes = Base64.getDecoder().decode(event.base64Content());
            MultipartFile file = new ByteArrayMultipartFile(
                    "file", event.filename(), event.contentType(), fileBytes);

            DocumentUploadResponse response = ingestionService.uploadDocument(file, event.documentKey());
            jobRepository.updateStatus(event.jobId(), "COMPLETED", attempt, response.version(), null);
        } catch (IllegalArgumentException nonRetryable) {
            log.warn("Non-retryable ingestion failure for job={} doc={}: {}",
                    event.jobId(), event.documentKey(), nonRetryable.getMessage());
            jobRepository.updateStatus(event.jobId(), "DEAD_LETTER", attempt, null, nonRetryable.getMessage());
            sendDltMetadata(event.jobId(), event.tenantId(), event.documentKey(), attempt, nonRetryable.getMessage());
        } catch (IOException | RuntimeException retryable) {
            int maxRetries = properties.getKafka().getMaxRetries();
            if (attempt <= maxRetries) {
                log.warn("Transient ingestion failure for job={} (attempt {}/{}), requeueing: {}",
                        event.jobId(), attempt, maxRetries + 1, retryable.getMessage());
                jobRepository.updateStatus(event.jobId(), "PENDING", attempt, null, retryable.getMessage());
                IngestionJobEvent retryEvent = new IngestionJobEvent(
                        event.jobId(), event.tenantId(), event.documentKey(),
                        event.filename(), event.contentType(), event.base64Content(),
                        attempt + 1, event.actor(), event.roles());
                publishToTopic(properties.getKafka().getIngestionTopic(),
                        event.tenantId() + ":" + event.documentKey(), retryEvent);
            } else {
                log.error("Exhausted retries for job={} doc={}; routing to DLT: {}",
                        event.jobId(), event.documentKey(), retryable.getMessage());
                jobRepository.updateStatus(event.jobId(), "DEAD_LETTER", attempt, null, retryable.getMessage());
                sendDltMetadata(event.jobId(), event.tenantId(), event.documentKey(), attempt, retryable.getMessage());
            }
        } finally {
            TenantContext.clear();
        }
    }

    public IngestionJob getJob(String jobId) {
        return jobRepository.findByIdAndTenant(jobId, TenantContext.getTenantId())
                .orElseThrow(() -> new DocumentNotFoundException("Ingestion job not found: " + jobId));
    }

    public List<IngestionJob> listJobs(int limit) {
        return jobRepository.listRecentByTenant(TenantContext.getTenantId(), limit);
    }

    private void publishToTopic(String topic, String key, Object event) {
        try {
            String json = objectMapper.writeValueAsString(event);
            kafkaTemplate.send(topic, key, json);
        } catch (RuntimeException ex) {
            throw new ServiceUnavailableException("Failed to publish ingestion job to Kafka: " + ex.getMessage());
        }
    }

    private void sendDltMetadata(String jobId, String tenantId, String documentKey, int attempts, String error) {
        if (kafkaTemplate == null) {
            return;
        }
        try {
            Map<String, Object> dltRecord = Map.of(
                    "jobId", jobId == null ? "unknown" : jobId,
                    "tenantId", tenantId == null ? "unknown" : tenantId,
                    "documentKey", documentKey == null ? "unknown" : documentKey,
                    "attempts", attempts,
                    "error", error == null ? "Unknown error" : error,
                    "failedAt", Instant.now().toString()
            );
            String json = objectMapper.writeValueAsString(dltRecord);
            kafkaTemplate.send(properties.getKafka().getDltTopic(), jobId, json);
        } catch (RuntimeException ex) {
            log.error("Failed to publish DLT message for job {}: {}", jobId, ex.getMessage());
        }
    }

    private static final class ByteArrayMultipartFile implements MultipartFile {
        private final String name;
        private final String originalFilename;
        private final String contentType;
        private final byte[] content;

        private ByteArrayMultipartFile(String name, String originalFilename, String contentType, byte[] content) {
            this.name = name;
            this.originalFilename = originalFilename;
            this.contentType = contentType;
            this.content = content;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public String getOriginalFilename() {
            return originalFilename;
        }

        @Override
        public String getContentType() {
            return contentType;
        }

        @Override
        public boolean isEmpty() {
            return content.length == 0;
        }

        @Override
        public long getSize() {
            return content.length;
        }

        @Override
        public byte[] getBytes() {
            return content;
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(content);
        }

        @Override
        public void transferTo(File dest) throws IOException {
            Files.write(dest.toPath(), content);
        }
    }
}

