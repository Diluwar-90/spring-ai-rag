package com.learning.rag.controller;

import com.learning.rag.dto.DocumentUploadResponse;
import com.learning.rag.dto.DocumentVersion;
import com.learning.rag.dto.IngestionJob;
import com.learning.rag.kafka.KafkaIngestionService;
import com.learning.rag.service.DocumentIngestionService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/documents")
public class DocumentUploadController {
    private static final TypeReference<Map<String, String>> MAP_TYPE = new TypeReference<>() {};

    private final DocumentIngestionService service;
    private final KafkaIngestionService kafkaIngestionService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public DocumentUploadController(
            DocumentIngestionService service,
            KafkaIngestionService kafkaIngestionService) {
        this.service = service;
        this.kafkaIngestionService = kafkaIngestionService;
    }

    @PostMapping("/upload")
    public DocumentUploadResponse upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "documentKey", required = false) String documentKey,
            @RequestParam(value = "metadata", required = false) String metadataJson) throws IOException {
        Map<String, String> customMetadata = parseMetadataJson(metadataJson);
        return service.uploadDocument(file, documentKey, customMetadata);
    }

    private Map<String, String> parseMetadataJson(String metadataJson) {
        if (metadataJson == null || metadataJson.isBlank()) {
            return Map.of();
        }
        try {
            Map<String, String> parsed = objectMapper.readValue(metadataJson, MAP_TYPE);
            return parsed == null ? Map.of() : parsed;
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Invalid metadata JSON; expected a string key/value object.");
        }
    }

    @PostMapping("/upload/async")
    public ResponseEntity<IngestionJob> uploadAsync(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "documentKey", required = false) String documentKey) throws IOException {
        IngestionJob job = kafkaIngestionService.submitAsyncUpload(file, documentKey);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(job);
    }

    @GetMapping("/jobs")
    public List<IngestionJob> listJobs(
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return kafkaIngestionService.listJobs(limit);
    }

    @GetMapping("/jobs/{jobId}")
    public IngestionJob getJob(@PathVariable("jobId") String jobId) {
        return kafkaIngestionService.getJob(jobId);
    }

    @GetMapping
    public List<DocumentVersion> listActiveDocuments() {
        return service.listActiveDocuments();
    }

    @GetMapping("/{documentKey}/versions")
    public List<DocumentVersion> listVersions(@PathVariable("documentKey") String documentKey) {
        return service.listVersions(documentKey);
    }

    @PostMapping("/{documentKey}/rollback/{version}")
    public DocumentVersion rollbackVersion(
            @PathVariable("documentKey") String documentKey,
            @PathVariable("version") int version) {
        return service.rollbackVersion(documentKey, version);
    }

    @DeleteMapping("/{documentKey}")
    public Map<String, Object> deleteDocument(
            @PathVariable("documentKey") String documentKey,
            @RequestParam(value = "purge", defaultValue = "false") boolean purge) {
        service.deleteDocument(documentKey, purge);
        String normalizedKey = service.normalizeDocumentKey(documentKey);
        return Map.of(
                "documentKey", normalizedKey,
                "purged", purge,
                "message", purge
                        ? "Document and all versions purged."
                        : "Document deactivated; previous versions remain available for rollback."
        );
    }
}
