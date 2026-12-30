package com.learning.rag.dto;

import java.util.List;

public record StreamMetadataEvent(
        String question,
        List<Citation> citations,
        boolean grounded,
        String promptVersion,
        boolean done
) {
}

