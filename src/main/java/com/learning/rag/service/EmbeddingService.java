package com.learning.rag.service;

import com.learning.rag.config.AppGuardrailProperties;
import com.learning.rag.guardrail.GuardrailService;
import com.learning.rag.security.TenantContext;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
public class EmbeddingService {
    private final EmbeddingModel embeddingModel;
    private final VectorStore vectorStore;
    private final GuardrailService guardrailService;
    private final AppGuardrailProperties guardrailProperties;

    public EmbeddingService(
            EmbeddingModel embeddingModel,
            VectorStore vectorStore,
            GuardrailService guardrailService,
            AppGuardrailProperties guardrailProperties) {
        this.embeddingModel = embeddingModel;
        this.vectorStore = vectorStore;
        this.guardrailService = guardrailService;
        this.guardrailProperties = guardrailProperties;
    }

    public int generateEmbeddingVector(String text) {
        guardrailService.validateUserInput(text);
        String sanitized = guardrailService.sanitizeInput(text);
        float[] vector = embeddingModel.embed(sanitized);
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
        guardrailService.validateUserInput(query);
        String sanitized = guardrailService.sanitizeInput(query);
        String tenantId = TenantContext.getTenantId();
        FilterExpressionBuilder fb = new FilterExpressionBuilder();
        SearchRequest searchRequest = SearchRequest.builder()
                .query(sanitized)
                .topK(guardrailProperties.getTopK())
                .similarityThreshold(guardrailProperties.getSimilarityThreshold())
                .filterExpression(fb.and(
                        fb.eq("tenant_id", tenantId),
                        fb.eq("is_active", true)
                ).build())
                .build();
        return vectorStore.similaritySearch(searchRequest);
    }
}
