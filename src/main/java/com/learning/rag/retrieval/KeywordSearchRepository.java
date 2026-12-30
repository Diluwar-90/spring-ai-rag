package com.learning.rag.retrieval;

import org.springframework.ai.document.Document;

import java.util.List;
import java.util.Map;

public interface KeywordSearchRepository {

    void ensureIndex();

    List<Document> search(
            String query,
            String tenantId,
            String documentKey,
            Integer version,
            Map<String, String> customFilters,
            int limit
    );
}

