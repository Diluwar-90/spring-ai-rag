package com.learning.rag.scalability;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class InMemoryRateLimiterService implements RateLimiterService {

    private static final long WINDOW_MILLIS = 60_000L;

    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final AtomicLong lastCleanupTime = new AtomicLong(System.currentTimeMillis());

    @Override
    public boolean tryAcquire(String clientKey, int limitPerMinute) {
        long now = System.currentTimeMillis();
        cleanupExpiredBucketsIfNeeded(now);
        int limit = Math.max(1, limitPerMinute);

        Bucket bucket = buckets.compute(clientKey, (key, existing) -> {
            if (existing == null || now - existing.windowStart >= WINDOW_MILLIS) {
                return new Bucket(now, 1);
            }
            existing.count++;
            return existing;
        });

        return bucket.count <= limit;
    }

    private void cleanupExpiredBucketsIfNeeded(long now) {
        long last = lastCleanupTime.get();
        if (now - last >= WINDOW_MILLIS && lastCleanupTime.compareAndSet(last, now)) {
            buckets.entrySet().removeIf(entry -> now - entry.getValue().windowStart >= WINDOW_MILLIS);
        }
    }

    private static final class Bucket {
        final long windowStart;
        int count;

        Bucket(long windowStart, int count) {
            this.windowStart = windowStart;
            this.count = count;
        }
    }
}

