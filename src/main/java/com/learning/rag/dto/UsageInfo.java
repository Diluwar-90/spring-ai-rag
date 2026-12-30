package com.learning.rag.dto;

public record UsageInfo(
        Integer promptTokens,
        Integer completionTokens,
        Integer totalTokens,
        String model
) {
}

