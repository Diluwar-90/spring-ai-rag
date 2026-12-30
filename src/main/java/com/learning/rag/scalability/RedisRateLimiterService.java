package com.learning.rag.scalability;

import com.learning.rag.config.AppScalabilityProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;

@Service
public class RedisRateLimiterService implements RateLimiterService {

    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiterService.class);
    private static final String KEY_PREFIX = "rag:ratelimit:";

    private final AppScalabilityProperties properties;
    private final StringRedisTemplate redisTemplate;
    private final InMemoryRateLimiterService fallback = new InMemoryRateLimiterService();

    public RedisRateLimiterService(
            AppScalabilityProperties properties,
            ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        this.properties = properties;
        this.redisTemplate = redisTemplateProvider.getIfAvailable();
    }

    @Override
    public boolean tryAcquire(String clientKey, int limitPerMinute) {
        if (!properties.getRedis().isEnabled() || redisTemplate == null) {
            return fallback.tryAcquire(clientKey, limitPerMinute);
        }

        int limit = Math.max(1, limitPerMinute);
        long epochMinute = Instant.now().getEpochSecond() / 60L;
        String redisKey = KEY_PREFIX + clientKey + ":" + epochMinute;

        try {
            Long count = redisTemplate.opsForValue().increment(redisKey);
            if (count != null && count == 1L) {
                redisTemplate.expire(redisKey, Duration.ofSeconds(65));
            }
            return count == null || count <= limit;
        } catch (RuntimeException ex) {
            log.warn("Redis rate limiter unavailable; falling back to in-memory limiter: {}", ex.getMessage());
            return fallback.tryAcquire(clientKey, limit);
        }
    }
}

