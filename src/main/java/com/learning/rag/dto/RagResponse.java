package com.learning.rag.dto;

import java.util.List;

public record RagResponse(
        String question,
        String answer,
        List<Citation> citations,
        boolean grounded,
        String promptVersion,
        UsageInfo usage
) {
}

