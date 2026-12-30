package com.learning.rag.controller;

import com.learning.rag.dto.EmbeddingRequest;
import com.learning.rag.service.EmbeddingService;
import jakarta.validation.Valid;
import org.springframework.ai.document.Document;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/embeddings")
public class EmbeddingController {
    private EmbeddingService embeddingService;

    public EmbeddingController(EmbeddingService embeddingService) {
        this.embeddingService = embeddingService;
    }

    @PostMapping("/generate")
    public Map<String, Object> generate(
            @Valid @RequestBody EmbeddingRequest request
            ) {
        embeddingService.generateEmbeddingVector(request.text());

        return Map.of("message", "Embedding vector generated");
    }

    @PostMapping("/store")
    public Map<String, Object> store(
            @Valid @RequestBody EmbeddingRequest request
            ) {
        embeddingService.storeText(request.text());
        return Map.of("message", "Embedding vector stored");
    }

    @PostMapping("/search")
    public List<Document> getEmbeddingVector(@Valid @RequestBody EmbeddingRequest request) {
        return embeddingService.searchSimilarText(request.text(), request.filters());
    }

}
