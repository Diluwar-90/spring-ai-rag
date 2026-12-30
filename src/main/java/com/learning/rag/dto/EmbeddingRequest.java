
package com.learning.rag.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Map;

public record EmbeddingRequest(
        @NotBlank(message = "Text cannot be empty")
        @Size(max = 8000, message = "Text cannot exceed 8000 characters")
        String text,

        Map<String, String> filters
) {
    public EmbeddingRequest(String text) {
        this(text, null);
    }
}
