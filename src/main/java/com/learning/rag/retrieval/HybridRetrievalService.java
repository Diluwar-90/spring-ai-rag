package com.learning.rag.retrieval;

import com.learning.rag.config.AppGuardrailProperties;
import com.learning.rag.config.AppRetrievalProperties;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class HybridRetrievalService {

    private final VectorStore vectorStore;
    private final KeywordSearchRepository keywordSearchRepository;
    private final RerankerService rerankerService;
    private final AppGuardrailProperties guardrailProperties;
    private final AppRetrievalProperties retrievalProperties;

    public HybridRetrievalService(
            VectorStore vectorStore,
            KeywordSearchRepository keywordSearchRepository,
            RerankerService rerankerService,
            AppGuardrailProperties guardrailProperties,
            AppRetrievalProperties retrievalProperties) {
        this.vectorStore = vectorStore;
        this.keywordSearchRepository = keywordSearchRepository;
        this.rerankerService = rerankerService;
        this.guardrailProperties = guardrailProperties;
        this.retrievalProperties = retrievalProperties;
    }

    public List<Document> retrieve(
            String query,
            String tenantId,
            String documentKey,
            Integer version,
            Map<String, String> customFilters) {

        int finalTopK = Math.max(1, guardrailProperties.getTopK());
        boolean hybridEnabled = retrievalProperties.isHybridEnabled();
        int candidateTopK = hybridEnabled
                ? Math.max(finalTopK, retrievalProperties.getCandidateTopK())
                : finalTopK;

        FilterExpressionBuilder.Op filter = buildVectorFilter(tenantId, documentKey, version, customFilters);
        SearchRequest searchRequest = SearchRequest.builder()
                .query(query)
                .topK(candidateTopK)
                .similarityThreshold(guardrailProperties.getSimilarityThreshold())
                .filterExpression(filter.build())
                .build();

        List<Document> denseResults = vectorStore.similaritySearch(searchRequest);
        if (denseResults == null) {
            denseResults = List.of();
        }

        if (!hybridEnabled) {
            return rerankerService.rerank(query, denseResults, finalTopK);
        }

        List<Document> keywordResults = keywordSearchRepository.search(
                query, tenantId, documentKey, version, customFilters, candidateTopK);
        if (keywordResults == null || keywordResults.isEmpty()) {
            return rerankerService.rerank(query, denseResults, finalTopK);
        }

        List<Document> fused = reciprocalRankFusion(denseResults, keywordResults);
        return rerankerService.rerank(query, fused, finalTopK);
    }

    private FilterExpressionBuilder.Op buildVectorFilter(
            String tenantId,
            String documentKey,
            Integer version,
            Map<String, String> customFilters) {
        FilterExpressionBuilder fb = new FilterExpressionBuilder();
        FilterExpressionBuilder.Op filter = fb.eq("tenant_id", tenantId);

        if (documentKey != null && !documentKey.isBlank()) {
            filter = fb.and(filter, fb.eq("document_key", documentKey));
        }

        if (version != null) {
            filter = fb.and(filter, fb.eq("version", version));
        } else {
            filter = fb.and(filter, fb.eq("is_active", true));
        }

        if (customFilters != null && !customFilters.isEmpty()) {
            for (Map.Entry<String, String> entry : customFilters.entrySet()) {
                filter = fb.and(filter, fb.eq(entry.getKey(), entry.getValue()));
            }
        }
        return filter;
    }

    private List<Document> reciprocalRankFusion(List<Document> denseResults, List<Document> keywordResults) {
        int rrfK = Math.max(1, retrievalProperties.getRrfK());
        double vecWeight = retrievalProperties.getVectorWeight();
        double kwWeight = retrievalProperties.getKeywordWeight();

        Map<String, FusedEntry> merged = new LinkedHashMap<>();

        for (int i = 0; i < denseResults.size(); i++) {
            Document doc = denseResults.get(i);
            String key = candidateKey(doc);
            double contribution = vecWeight / (rrfK + i + 1);
            merged.compute(key, (k, existing) -> existing == null
                    ? new FusedEntry(doc, contribution)
                    : new FusedEntry(existing.document, existing.score + contribution));
        }

        for (int i = 0; i < keywordResults.size(); i++) {
            Document doc = keywordResults.get(i);
            String key = candidateKey(doc);
            double contribution = kwWeight / (rrfK + i + 1);
            merged.compute(key, (k, existing) -> existing == null
                    ? new FusedEntry(doc, contribution)
                    : new FusedEntry(existing.document, existing.score + contribution));
        }

        return merged.values().stream()
                .sorted(Comparator.comparingDouble(FusedEntry::score).reversed())
                .map(entry -> Document.builder()
                        .id(entry.document.getId())
                        .text(entry.document.getText() == null ? "" : entry.document.getText())
                        .metadata(entry.document.getMetadata())
                        .score(entry.score)
                        .build())
                .toList();
    }

    private String candidateKey(Document doc) {
        if (doc.getId() != null && !doc.getId().isBlank()) {
            return "id:" + doc.getId();
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String text = doc.getText() == null ? "" : doc.getText();
            return "txt:" + HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            return "txt:" + (doc.getText() == null ? "" : doc.getText().hashCode());
        }
    }

    private record FusedEntry(Document document, double score) {
    }
}

