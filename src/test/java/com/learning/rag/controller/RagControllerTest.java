package com.learning.rag.controller;

import com.learning.rag.dto.Citation;
import com.learning.rag.dto.RagResponse;
import com.learning.rag.dto.UsageInfo;
import com.learning.rag.exception.GlobalExceptionHandler;
import com.learning.rag.service.RagService;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class RagControllerTest {

    @Test
    void askQuestionReturnsAnswerWithCitationsPromptVersionAndUsage() throws Exception {
        RagService ragService = mock(RagService.class);
        Citation citation = new Citation(1, "doc-1", "hr-policy", 2, "hr-policy.pdf", 0, 0.89, "Annual leave is 20 days.");
        RagResponse ragResponse = new RagResponse(
                "What is the leave policy?",
                "Annual leave is 20 days [1].",
                List.of(citation),
                true,
                "v1",
                new UsageInfo(100, 15, 115, "gpt-4o-mini")
        );
        when(ragService.askQuestion("What is the leave policy?", "hr-policy", 2, null)).thenReturn(ragResponse);

        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new RagController(ragService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mockMvc.perform(post("/api/rag/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"What is the leave policy?\",\"documentKey\":\"hr-policy\",\"version\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.question").value("What is the leave policy?"))
                .andExpect(jsonPath("$.answer").value("Annual leave is 20 days [1]."))
                .andExpect(jsonPath("$.grounded").value(true))
                .andExpect(jsonPath("$.promptVersion").value("v1"))
                .andExpect(jsonPath("$.usage.promptTokens").value(100))
                .andExpect(jsonPath("$.usage.completionTokens").value(15))
                .andExpect(jsonPath("$.usage.totalTokens").value(115))
                .andExpect(jsonPath("$.usage.model").value("gpt-4o-mini"))
                .andExpect(jsonPath("$.citations[0].sourceNumber").value(1))
                .andExpect(jsonPath("$.citations[0].documentId").value("doc-1"))
                .andExpect(jsonPath("$.citations[0].documentKey").value("hr-policy"))
                .andExpect(jsonPath("$.citations[0].version").value(2))
                .andExpect(jsonPath("$.citations[0].filename").value("hr-policy.pdf"))
                .andExpect(jsonPath("$.citations[0].chunkIndex").value(0))
                .andExpect(jsonPath("$.citations[0].score").value(0.89))
                .andExpect(jsonPath("$.citations[0].excerpt").value("Annual leave is 20 days."));
    }

    @Test
    void askQuestionRejectsOverlongQuestion() throws Exception {
        RagService ragService = mock(RagService.class);
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new RagController(ragService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        String tooLong = "a".repeat(2001);
        mockMvc.perform(post("/api/rag/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Question cannot exceed 2000 characters"));
    }
}
