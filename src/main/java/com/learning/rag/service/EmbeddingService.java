package com.learning.rag.service;

import com.learning.rag.guardrail.GuardrailService;
import com.learning.rag.resilience.AiCircuitBreaker;
import com.learning.rag.retrieval.HybridRetrievalService;
import com.learning.rag.retrieval.MetadataFilterValidator;
import com.learning.rag.security.TenantContext;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class EmbeddingService {
    private final EmbeddingModel embeddingModel;
    private final VectorStore vectorStore;
    private final GuardrailService guardrailService;
    private final AiCircuitBreaker circuitBreaker;
    private final HybridRetrievalService hybridRetrievalService;

    public EmbeddingService(
            EmbeddingModel embeddingModel,
            VectorStore vectorStore,
            GuardrailService guardrailService,
            AiCircuitBreaker circuitBreaker,
            HybridRetrievalService hybridRetrievalService) {
        this.embeddingModel = embeddingModel;
        this.vectorStore = vectorStore;
        this.guardrailService = guardrailService;
        this.circuitBreaker = circuitBreaker;
        this.hybridRetrievalService = hybridRetrievalService;
    }

    public int generateEmbeddingVector(String text) {
        guardrailService.validateUserInput(text);
        String sanitized = guardrailService.sanitizeInput(text);
        float[] vector = circuitBreaker.execute("embedding", () -> embeddingModel.embed(sanitized));
        return vector.length;
    }

    public void storeText(String text) {
        guardrailService.validateUserInput(text);
        String sanitized = guardrailService.sanitizeInput(text);
        String tenantId = TenantContext.getTenantId();
        Document document = new Document(sanitized, Map.of(
                "tenant_id", tenantId,
                "is_active", true
        ));
        vectorStore.add(List.of(document));
    }

    public List<Document> searchSimilarText(String query) {
        return searchSimilarText(query, null);
    }

    public List<Document> searchSimilarText(String query, Map<String, String> rawFilters) {
        guardrailService.validateUserInput(query);
        String sanitized = guardrailService.sanitizeInput(query);
        Map<String, String> filters = MetadataFilterValidator.sanitizeQueryFilters(rawFilters);
        return hybridRetrievalService.retrieve(sanitized, TenantContext.getTenantId(), null, null, filters);
    }
}
