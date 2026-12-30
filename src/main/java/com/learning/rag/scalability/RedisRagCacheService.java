package com.learning.rag.scalability;

import com.learning.rag.config.AppScalabilityProperties;
import com.learning.rag.dto.RagResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;

@Service
public class RedisRagCacheService implements RagCacheService {

    private static final Logger log = LoggerFactory.getLogger(RedisRagCacheService.class);
    private static final String EPOCH_PREFIX = "rag:cache:epoch:";
    private static final String ENTRY_PREFIX = "rag:cache:answer:";

    private final AppScalabilityProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final InMemoryRagCacheService fallback;

    public RedisRagCacheService(
            AppScalabilityProperties properties,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        this.properties = properties;
        this.redisTemplate = redisTemplateProvider.getIfAvailable();
        this.fallback = new InMemoryRagCacheService(properties.getCache());
    }

    @Override
    public Optional<RagResponse> get(
            String tenantId, String promptVersion, String documentKey, Integer version, String question) {
        if (!properties.getCache().isEnabled()) {
            return Optional.empty();
        }
        if (!properties.getRedis().isEnabled() || redisTemplate == null) {
            return fallback.get(tenantId, promptVersion, documentKey, version, question);
        }

        try {
            String key = buildRedisKey(tenantId, promptVersion, documentKey, version, question);
            String json = redisTemplate.opsForValue().get(key);
            if (json == null || json.isBlank()) {
                return Optional.empty();
            }
            return Optional.of(objectMapper.readValue(json, RagResponse.class));
        } catch (RuntimeException ex) {
            log.warn("Redis cache read failed; falling back to in-memory cache: {}", ex.getMessage());
            return fallback.get(tenantId, promptVersion, documentKey, version, question);
        }
    }

    @Override
    public void put(
            String tenantId,
            String promptVersion,
            String documentKey,
            Integer version,
            String question,
            RagResponse response) {
        if (!properties.getCache().isEnabled() || response == null || !response.grounded()) {
            return;
        }
        if (!properties.getRedis().isEnabled() || redisTemplate == null) {
            fallback.put(tenantId, promptVersion, documentKey, version, question, response);
            return;
        }

        try {
            String key = buildRedisKey(tenantId, promptVersion, documentKey, version, question);
            String json = objectMapper.writeValueAsString(response);
            redisTemplate.opsForValue().set(key, json, Duration.ofSeconds(properties.getCache().getRagTtlSeconds()));
        } catch (RuntimeException ex) {
            log.warn("Redis cache write failed; falling back to in-memory cache: {}", ex.getMessage());
            fallback.put(tenantId, promptVersion, documentKey, version, question, response);
        }
    }

    @Override
    public void invalidateTenant(String tenantId) {
        fallback.invalidateTenant(tenantId);
        if (!properties.getRedis().isEnabled() || redisTemplate == null) {
            return;
        }
        try {
            redisTemplate.opsForValue().increment(EPOCH_PREFIX + tenantId);
        } catch (RuntimeException ex) {
            log.warn("Redis cache invalidation failed for tenant {}: {}", tenantId, ex.getMessage());
        }
    }

    private String buildRedisKey(
            String tenantId, String promptVersion, String documentKey, Integer version, String question) {
        String epochRaw = redisTemplate.opsForValue().get(EPOCH_PREFIX + tenantId);
        String epoch = (epochRaw == null || epochRaw.isBlank()) ? "0" : epochRaw.trim();
        String docPart = (documentKey == null || documentKey.isBlank()) ? "*" : documentKey;
        String verPart = version == null ? "active" : String.valueOf(version);
        String qHash = sha256Hex(question == null ? "" : question.trim().toLowerCase(Locale.ROOT));
        return ENTRY_PREFIX + tenantId + ":e" + epoch + ":" + promptVersion + ":" + docPart + ":" + verPart + ":" + qHash;
    }

    private String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }
}

