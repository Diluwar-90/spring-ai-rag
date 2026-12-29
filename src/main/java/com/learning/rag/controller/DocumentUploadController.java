package com.learning.rag.controller;

import com.learning.rag.dto.DocumentUploadResponse;
import com.learning.rag.dto.DocumentVersion;
import com.learning.rag.service.DocumentIngestionService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/documents")
public class DocumentUploadController {
    private final DocumentIngestionService service;

    public DocumentUploadController(DocumentIngestionService service) {
        this.service = service;
    }

    @PostMapping("/upload")
    public DocumentUploadResponse upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "documentKey", required = false) String documentKey) throws IOException {
        return service.uploadDocument(file, documentKey);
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
