package com.learning.rag.retrieval;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Repository
public class JdbcKeywordSearchRepository implements KeywordSearchRepository {

    private static final Logger log = LoggerFactory.getLogger(JdbcKeywordSearchRepository.class);
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {};

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public JdbcKeywordSearchRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void ensureIndex() {
        try {
            jdbcTemplate.execute("""
                    CREATE INDEX IF NOT EXISTS idx_vector_store_content_fts
                        ON vector_store USING GIN (to_tsvector('english', content))
                    """);
        } catch (RuntimeException ex) {
            log.warn("Could not initialize FTS GIN index on vector_store yet: {}", ex.getMessage());
        }
    }

    @Override
    public List<Document> search(
            String query,
            String tenantId,
            String documentKey,
            Integer version,
            Map<String, String> customFilters,
            int limit) {
        if (query == null || query.isBlank() || limit <= 0) {
            return List.of();
        }

        StringBuilder sql = new StringBuilder("""
                SELECT id::text AS id,
                       content,
                       metadata::text AS metadata_json,
                       ts_rank_cd(to_tsvector('english', content), websearch_to_tsquery('english', ?)) AS score
                FROM vector_store
                WHERE to_tsvector('english', content) @@ websearch_to_tsquery('english', ?)
                  AND metadata->>'tenant_id' = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(query);
        params.add(query);
        params.add(tenantId);

        if (documentKey != null && !documentKey.isBlank()) {
            sql.append(" AND metadata->>'document_key' = ?");
            params.add(documentKey);
        }

        if (version != null) {
            sql.append(" AND metadata->>'version' = ?");
            params.add(String.valueOf(version));
        } else {
            sql.append(" AND COALESCE(metadata->>'is_active', 'false') = 'true'");
        }

        if (customFilters != null && !customFilters.isEmpty()) {
            for (Map.Entry<String, String> filter : customFilters.entrySet()) {
                sql.append(" AND metadata->>? = ?");
                params.add(filter.getKey());
                params.add(filter.getValue());
            }
        }

        sql.append(" ORDER BY score DESC LIMIT ?");
        params.add(limit);

        try {
            return jdbcTemplate.query(sql.toString(), (rs, rowNum) -> {
                String id = rs.getString("id");
                String content = rs.getString("content");
                String metadataJson = rs.getString("metadata_json");
                double score = rs.getDouble("score");
                Map<String, Object> metadata = parseMetadata(metadataJson);
                return Document.builder()
                        .id(id)
                        .text(content == null ? "" : content)
                        .metadata(metadata)
                        .score(score)
                        .build();
            }, params.toArray());
        } catch (RuntimeException ex) {
            log.warn("Keyword FTS search failed; falling back to dense vector search: {}", ex.getMessage());
            return List.of();
        }
    }

    private Map<String, Object> parseMetadata(String metadataJson) {
        if (metadataJson == null || metadataJson.isBlank()) {
            return new HashMap<>();
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(metadataJson, MAP_TYPE);
            return parsed == null ? new HashMap<>() : new HashMap<>(parsed);
        } catch (RuntimeException ex) {
            log.debug("Failed to parse vector_store metadata JSON: {}", ex.getMessage());
            return new HashMap<>();
        }
    }
}

