package com.learning.rag.retrieval;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class MetadataFilterValidator {

    private static final Pattern VALID_KEY_PATTERN = Pattern.compile("^[a-zA-Z0-9_]{1,40}$");
    private static final int MAX_ENTRIES = 20;
    private static final int MAX_VALUE_LENGTH = 120;

    private static final Set<String> RESERVED_KEYS = Set.of(
            "tenant_id",
            "document_key",
            "version",
            "is_active",
            "content_hash",
            "chunk_index",
            "uploaded_at",
            "filename"
    );

    private MetadataFilterValidator() {
    }

    public static Map<String, String> sanitizeCustomMetadata(Map<String, String> rawMetadata) {
        return validateAndClean(rawMetadata, true);
    }

    public static Map<String, String> sanitizeQueryFilters(Map<String, String> rawFilters) {
        return validateAndClean(rawFilters, false);
    }

    public static String canonicalFilterKey(Map<String, String> filters) {
        if (filters == null || filters.isEmpty()) {
            return "";
        }
        return new TreeMap<>(filters).entrySet().stream()
                .map(e -> e.getKey() + "=" + e.getValue())
                .collect(Collectors.joining("&"));
    }

    private static Map<String, String> validateAndClean(Map<String, String> input, boolean rejectFilename) {
        if (input == null || input.isEmpty()) {
            return Map.of();
        }
        if (input.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("Too many metadata/filter entries (max " + MAX_ENTRIES + ").");
        }

        Map<String, String> sanitized = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : input.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank()) {
                throw new IllegalArgumentException("Metadata/filter key cannot be empty.");
            }
            String key = entry.getKey().trim().toLowerCase(Locale.ROOT);
            if (!VALID_KEY_PATTERN.matcher(key).matches()) {
                throw new IllegalArgumentException("Invalid metadata/filter key: " + entry.getKey());
            }
            if (RESERVED_KEYS.contains(key)) {
                if (!rejectFilename && "filename".equals(key)) {
                    // Allow callers to filter by filename on queries, but never override on upload
                } else {
                    throw new IllegalArgumentException("Reserved metadata key is not allowed: " + key);
                }
            }

            String rawValue = entry.getValue();
            if (rawValue == null || rawValue.isBlank()) {
                throw new IllegalArgumentException("Metadata/filter value cannot be empty for key: " + key);
            }
            String cleanValue = rawValue.replaceAll("[\\p{Cntrl}\"'<>]", "").strip();
            if (cleanValue.isEmpty() || cleanValue.length() > MAX_VALUE_LENGTH) {
                throw new IllegalArgumentException("Invalid metadata/filter value length for key: " + key);
            }
            sanitized.put(key, cleanValue);
        }
        return sanitized;
    }
}

