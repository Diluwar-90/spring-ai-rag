
package com.learning.rag.controller;

import com.learning.rag.dto.RagRequest;
import com.learning.rag.service.RagService;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/rag")
public class RagController {

    private final RagService ragService;

    public RagController(RagService ragService) {
        this.ragService = ragService;
    }

    @PostMapping("/ask")
    public Map<String, String> askQuestion(
            @Valid @RequestBody RagRequest request) {

        String answer = ragService.askQuestion(
                request.question()
        );

        return Map.of(
                "question", request.question(),
                "answer", answer
        );
    }
}
