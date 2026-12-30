package com.learning.rag.scalability;

import com.learning.rag.config.AppScalabilityProperties;
import com.learning.rag.dto.RagResponse;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class InMemoryRagCacheService implements RagCacheService {

    private final AppScalabilityProperties.Cache cacheProps;
    private final ConcurrentHashMap<String, AtomicLong> tenantEpochs = new ConcurrentHashMap<>();
    private final Map<String, CacheEntry> entries;

    public InMemoryRagCacheService(AppScalabilityProperties.Cache cacheProps) {
        this.cacheProps = cacheProps;
        int maxEntries = Math.max(10, cacheProps.getMaxInMemoryEntries());
        this.entries = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, CacheEntry> eldest) {
                return size() > maxEntries;
            }
        });
    }

    @Override
    public Optional<RagResponse> get(
            String tenantId, String promptVersion, String documentKey, Integer version, String question) {
        if (!cacheProps.isEnabled()) {
            return Optional.empty();
        }
        String key = buildKey(tenantId, promptVersion, documentKey, version, question);
        CacheEntry entry = entries.get(key);
        if (entry == null) {
            return Optional.empty();
        }
        if (Instant.now().toEpochMilli() >= entry.expiresAtMillis) {
            entries.remove(key);
            return Optional.empty();
        }
        return Optional.of(entry.response);
    }

    @Override
    public void put(
            String tenantId,
            String promptVersion,
            String documentKey,
            Integer version,
            String question,
            RagResponse response) {
        if (!cacheProps.isEnabled() || response == null || !response.grounded()) {
            return;
        }
        String key = buildKey(tenantId, promptVersion, documentKey, version, question);
        long expiresAt = Instant.now().toEpochMilli() + (cacheProps.getRagTtlSeconds() * 1000L);
        entries.put(key, new CacheEntry(response, expiresAt));
    }

    @Override
    public void invalidateTenant(String tenantId) {
        tenantEpochs.computeIfAbsent(tenantId, k -> new AtomicLong(0)).incrementAndGet();
    }

    private String buildKey(
            String tenantId, String promptVersion, String documentKey, Integer version, String question) {
        long epoch = tenantEpochs.computeIfAbsent(tenantId, k -> new AtomicLong(0)).get();
        String docPart = (documentKey == null || documentKey.isBlank()) ? "*" : documentKey;
        String verPart = version == null ? "active" : String.valueOf(version);
        String qHash = sha256Hex(question == null ? "" : question.trim().toLowerCase());
        return tenantId + ":e" + epoch + ":" + promptVersion + ":" + docPart + ":" + verPart + ":" + qHash;
    }

    private String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private record CacheEntry(RagResponse response, long expiresAtMillis) {
    }
}

