package com.learning.rag.controller;

import com.learning.rag.dto.Citation;
import com.learning.rag.dto.RagResponse;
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
    void askQuestionReturnsAnswerWithCitations() throws Exception {
        RagService ragService = mock(RagService.class);
        Citation citation = new Citation(1, "doc-1", "hr-policy.pdf", 0, 0.89, "Annual leave is 20 days.");
        RagResponse ragResponse = new RagResponse(
                "What is the leave policy?",
                "Annual leave is 20 days [1].",
                List.of(citation)
        );
        when(ragService.askQuestion("What is the leave policy?")).thenReturn(ragResponse);

        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new RagController(ragService)).build();

        mockMvc.perform(post("/api/rag/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"What is the leave policy?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.question").value("What is the leave policy?"))
                .andExpect(jsonPath("$.answer").value("Annual leave is 20 days [1]."))
                .andExpect(jsonPath("$.citations[0].sourceNumber").value(1))
                .andExpect(jsonPath("$.citations[0].documentId").value("doc-1"))
                .andExpect(jsonPath("$.citations[0].filename").value("hr-policy.pdf"))
                .andExpect(jsonPath("$.citations[0].chunkIndex").value(0))
                .andExpect(jsonPath("$.citations[0].score").value(0.89))
                .andExpect(jsonPath("$.citations[0].excerpt").value("Annual leave is 20 days."));
    }
}

