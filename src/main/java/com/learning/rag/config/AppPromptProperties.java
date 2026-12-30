package com.learning.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.prompts")
public class AppPromptProperties {

    private String version = "v1";
    private int maxContextChars = 12_000;
    private Double temperature = 0.2;
    private Integer maxTokens = 800;
    private long streamTimeoutMillis = 120_000L;

    public String getVersion() {
        return version;
    }

    public void setVersion(String version) {
        this.version = (version == null || version.isBlank()) ? "v1" : version.trim();
    }

    public int getMaxContextChars() {
        return maxContextChars;
    }

    public void setMaxContextChars(int maxContextChars) {
        this.maxContextChars = maxContextChars;
    }

    public Double getTemperature() {
        return temperature;
    }

    public void setTemperature(Double temperature) {
        this.temperature = temperature;
    }

    public Integer getMaxTokens() {
        return maxTokens;
    }

    public void setMaxTokens(Integer maxTokens) {
        this.maxTokens = maxTokens;
    }

    public long getStreamTimeoutMillis() {
        return streamTimeoutMillis;
    }

    public void setStreamTimeoutMillis(long streamTimeoutMillis) {
        this.streamTimeoutMillis = streamTimeoutMillis;
    }
}

