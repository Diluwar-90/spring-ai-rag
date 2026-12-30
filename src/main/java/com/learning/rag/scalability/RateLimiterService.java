package com.learning.rag.scalability;

public interface RateLimiterService {

    boolean tryAcquire(String clientKey, int limitPerMinute);
}

