
package com.learning.rag.controller;

import com.learning.rag.dto.RagRequest;
import com.learning.rag.dto.RagResponse;
import com.learning.rag.service.RagService;

import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/rag")
public class RagController {

    private final RagService ragService;

    public RagController(RagService ragService) {
        this.ragService = ragService;
    }

    @PostMapping("/ask")
    public RagResponse askQuestion(
            @Valid @RequestBody RagRequest request) {

        return ragService.askQuestion(
                request.question(),
                request.documentKey(),
                request.version(),
                request.filters()
        );
    }

    @PostMapping(value = "/ask/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamQuestion(
            @Valid @RequestBody RagRequest request) {

        return ragService.streamQuestion(
                request.question(),
                request.documentKey(),
                request.version(),
                request.filters()
        );
    }
}
