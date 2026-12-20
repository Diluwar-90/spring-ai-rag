package com.learning.rag.controller;

import com.learning.rag.service.DocumentIngestionService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;

@RestController
@RequestMapping("/api/documents")
public class DocumentUploadController {
    private final DocumentIngestionService service;

    public DocumentUploadController(DocumentIngestionService service) {
        this.service = service;
    }

    @PostMapping("/upload")
    public Map<String, Object> upload(
            @RequestParam("file") MultipartFile file) throws IOException {
        int document = service.uploadDocument(file);

        return Map.of("document", document,
                "filename", Objects.requireNonNull(file.getOriginalFilename()),
                "message", "Document uploaded successfully");

    }
}
