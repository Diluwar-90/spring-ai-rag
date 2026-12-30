package com.learning.rag.scalability;

import com.learning.rag.config.AppScalabilityProperties;
import com.learning.rag.dto.RagResponse;
import com.learning.rag.dto.UsageInfo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RagCacheAndRateLimiterTest {

    @SuppressWarnings("unchecked")
    @Test
    void inMemoryCacheStoresRetrievesAndInvalidatesByTenantEpoch() {
        AppScalabilityProperties props = new AppScalabilityProperties();
        props.getRedis().setEnabled(false);
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);

        RedisRagCacheService cache = new RedisRagCacheService(props, provider);
        RagResponse response = new RagResponse(
                "leave policy?", "20 days [1].", List.of(), true, "v1", new UsageInfo(10, 5, 15, "gpt-4o-mini"));

        cache.put("acme", "v1", null, null, "Leave policy?", response);
        assertThat(cache.get("acme", "v1", null, null, "leave policy?")).contains(response);
        assertThat(cache.get("other", "v1", null, null, "leave policy?")).isEmpty();

        cache.invalidateTenant("acme");
        assertThat(cache.get("acme", "v1", null, null, "leave policy?")).isEmpty();
    }

    @SuppressWarnings("unchecked")
    @Test
    void redisRateLimiterUsesAtomicIncrementAndFallsBackOnFailure() {
        AppScalabilityProperties props = new AppScalabilityProperties();
        props.getRedis().setEnabled(true);

        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.increment(anyString())).thenReturn(1L, 2L, 3L);

        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(redisTemplate);

        RedisRateLimiterService limiter = new RedisRateLimiterService(props, provider);
        assertThat(limiter.tryAcquire("user-1", 2)).isTrue();
        assertThat(limiter.tryAcquire("user-1", 2)).isTrue();
        assertThat(limiter.tryAcquire("user-1", 2)).isFalse();
        verify(redisTemplate).expire(anyString(), any(Duration.class));

        // Simulate Redis outage -> falls back to in-memory limiter gracefully
        when(valueOps.increment(anyString())).thenThrow(new RuntimeException("Redis down"));
        assertThat(limiter.tryAcquire("user-fallback", 1)).isTrue();
        assertThat(limiter.tryAcquire("user-fallback", 1)).isFalse();
    }
}
