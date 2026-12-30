
package com.learning.rag.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.Map;

public record RagRequest(

        @NotBlank(message = "Question cannot be empty")
        @Size(max = 2000, message = "Question cannot exceed 2000 characters")
        String question,

        @Size(max = 160, message = "documentKey cannot exceed 160 characters")
        String documentKey,

        @Positive(message = "version must be a positive integer")
        Integer version,

        Map<String, String> filters

) {
    public RagRequest(String question) {
        this(question, null, null, null);
    }

    public RagRequest(String question, String documentKey, Integer version) {
        this(question, documentKey, version, null);
    }
}
