package com.learning.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

@ConfigurationProperties(prefix = "app.guardrails")
public class AppGuardrailProperties {

    private int topK = 5;
    private double similarityThreshold = 0.5;
    private boolean piiRedactionEnabled = true;
    private boolean promptInjectionCheckEnabled = true;
    private boolean moderationEnabled = false;
    private List<String> blockedTerms = new ArrayList<>();

    public int getTopK() {
        return topK;
    }

    public void setTopK(int topK) {
        this.topK = topK;
    }

    public double getSimilarityThreshold() {
        return similarityThreshold;
    }

    public void setSimilarityThreshold(double similarityThreshold) {
        this.similarityThreshold = similarityThreshold;
    }

    public boolean isPiiRedactionEnabled() {
        return piiRedactionEnabled;
    }

    public void setPiiRedactionEnabled(boolean piiRedactionEnabled) {
        this.piiRedactionEnabled = piiRedactionEnabled;
    }

    public boolean isPromptInjectionCheckEnabled() {
        return promptInjectionCheckEnabled;
    }

    public void setPromptInjectionCheckEnabled(boolean promptInjectionCheckEnabled) {
        this.promptInjectionCheckEnabled = promptInjectionCheckEnabled;
    }

    public boolean isModerationEnabled() {
        return moderationEnabled;
    }

    public void setModerationEnabled(boolean moderationEnabled) {
        this.moderationEnabled = moderationEnabled;
    }

    public List<String> getBlockedTerms() {
        return blockedTerms;
    }

    public void setBlockedTerms(List<String> blockedTerms) {
        this.blockedTerms = blockedTerms == null
                ? new ArrayList<>()
                : blockedTerms.stream()
                        .filter(term -> term != null && !term.isBlank())
                        .map(String::trim)
                        .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }
}

