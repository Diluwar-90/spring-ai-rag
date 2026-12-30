package com.learning.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.retrieval")
public class AppRetrievalProperties {

    private boolean hybridEnabled = true;
    private int candidateTopK = 20;
    private int rrfK = 60;
    private double vectorWeight = 1.0;
    private double keywordWeight = 1.0;
    private String rerankerMode = "lexical";

    public boolean isHybridEnabled() {
        return hybridEnabled;
    }

    public void setHybridEnabled(boolean hybridEnabled) {
        this.hybridEnabled = hybridEnabled;
    }

    public int getCandidateTopK() {
        return candidateTopK;
    }

    public void setCandidateTopK(int candidateTopK) {
        this.candidateTopK = Math.max(1, Math.min(candidateTopK, 200));
    }

    public int getRrfK() {
        return rrfK;
    }

    public void setRrfK(int rrfK) {
        this.rrfK = Math.max(1, rrfK);
    }

    public double getVectorWeight() {
        return vectorWeight;
    }

    public void setVectorWeight(double vectorWeight) {
        this.vectorWeight = Math.max(0.0, vectorWeight);
    }

    public double getKeywordWeight() {
        return keywordWeight;
    }

    public void setKeywordWeight(double keywordWeight) {
        this.keywordWeight = Math.max(0.0, keywordWeight);
    }

    public String getRerankerMode() {
        return rerankerMode;
    }

    public void setRerankerMode(String rerankerMode) {
        this.rerankerMode = (rerankerMode == null || rerankerMode.isBlank())
                ? "lexical"
                : rerankerMode.trim().toLowerCase();
    }
}

