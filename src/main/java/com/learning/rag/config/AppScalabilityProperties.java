package com.learning.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.scalability")
public class AppScalabilityProperties {

    private Redis redis = new Redis();
    private Cache cache = new Cache();
    private Kafka kafka = new Kafka();
    private CircuitBreaker circuitBreaker = new CircuitBreaker();

    public Redis getRedis() {
        return redis;
    }

    public void setRedis(Redis redis) {
        this.redis = redis == null ? new Redis() : redis;
    }

    public Cache getCache() {
        return cache;
    }

    public void setCache(Cache cache) {
        this.cache = cache == null ? new Cache() : cache;
    }

    public Kafka getKafka() {
        return kafka;
    }

    public void setKafka(Kafka kafka) {
        this.kafka = kafka == null ? new Kafka() : kafka;
    }

    public CircuitBreaker getCircuitBreaker() {
        return circuitBreaker;
    }

    public void setCircuitBreaker(CircuitBreaker circuitBreaker) {
        this.circuitBreaker = circuitBreaker == null ? new CircuitBreaker() : circuitBreaker;
    }

    public static class Redis {
        private boolean enabled = true;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }
    }

    public static class Cache {
        private boolean enabled = true;
        private long ragTtlSeconds = 300L;
        private int maxInMemoryEntries = 500;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public long getRagTtlSeconds() {
            return ragTtlSeconds;
        }

        public void setRagTtlSeconds(long ragTtlSeconds) {
            this.ragTtlSeconds = Math.max(1L, ragTtlSeconds);
        }

        public int getMaxInMemoryEntries() {
            return maxInMemoryEntries;
        }

        public void setMaxInMemoryEntries(int maxInMemoryEntries) {
            this.maxInMemoryEntries = Math.max(10, maxInMemoryEntries);
        }
    }

    public static class Kafka {
        private boolean enabled = true;
        private String ingestionTopic = "rag.document.ingestion";
        private String dltTopic = "rag.document.ingestion.dlt";
        private int maxRetries = 3;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getIngestionTopic() {
            return ingestionTopic;
        }

        public void setIngestionTopic(String ingestionTopic) {
            this.ingestionTopic = (ingestionTopic == null || ingestionTopic.isBlank())
                    ? "rag.document.ingestion"
                    : ingestionTopic.trim();
        }

        public String getDltTopic() {
            return dltTopic;
        }

        public void setDltTopic(String dltTopic) {
            this.dltTopic = (dltTopic == null || dltTopic.isBlank())
                    ? "rag.document.ingestion.dlt"
                    : dltTopic.trim();
        }

        public int getMaxRetries() {
            return maxRetries;
        }

        public void setMaxRetries(int maxRetries) {
            this.maxRetries = Math.max(0, maxRetries);
        }
    }

    public static class CircuitBreaker {
        private boolean enabled = true;
        private int failureThreshold = 5;
        private long openDurationSeconds = 30L;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getFailureThreshold() {
            return failureThreshold;
        }

        public void setFailureThreshold(int failureThreshold) {
            this.failureThreshold = Math.max(1, failureThreshold);
        }

        public long getOpenDurationSeconds() {
            return openDurationSeconds;
        }

        public void setOpenDurationSeconds(long openDurationSeconds) {
            this.openDurationSeconds = Math.max(1L, openDurationSeconds);
        }
    }
}

