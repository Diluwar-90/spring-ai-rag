package com.learning.rag.service;

import com.learning.rag.dto.Citation;
import com.learning.rag.dto.RagResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.VectorStore;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RagServiceTest {

    private VectorStore vectorStore;
    private ChatClient chatClient;
    private ChatClient.ChatClientRequestSpec requestSpec;
    private ChatClient.CallResponseSpec callResponseSpec;
    private RagService ragService;

    @BeforeEach
    void setUp() {
        vectorStore = mock(VectorStore.class);
        chatClient = mock(ChatClient.class);
        requestSpec = mock(ChatClient.ChatClientRequestSpec.class);
        callResponseSpec = mock(ChatClient.CallResponseSpec.class);

        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        when(builder.build()).thenReturn(chatClient);
        when(chatClient.prompt()).thenReturn(requestSpec);
        when(requestSpec.system(anyString())).thenReturn(requestSpec);
        when(requestSpec.user(anyString())).thenReturn(requestSpec);
        when(requestSpec.call()).thenReturn(callResponseSpec);

        ragService = new RagService(builder, vectorStore);
    }

    @Test
    void returnsEmptyCitationsWhenNoDocumentsRetrieved() {
        when(vectorStore.similaritySearch("unknown topic")).thenReturn(List.of());

        RagResponse response = ragService.askQuestion("unknown topic");

        assertThat(response.question()).isEqualTo("unknown topic");
        assertThat(response.answer()).isEqualTo("I could not find relevant information in the uploaded documents.");
        assertThat(response.citations()).isEmpty();
        verifyNoInteractions(chatClient);
    }

    @Test
    void formatsNumberedContextAndExtractsCitedSources() {
        String longText = "Annual leave policy details. ".repeat(10);
        Document doc1 = Document.builder()
                .id("id-1")
                .text(longText)
                .metadata(Map.of("filename", "hr-policy.pdf", "chunk_index", 2))
                .score(0.91)
                .build();
        Document doc2 = Document.builder()
                .id("id-2")
                .text("Unused context chunk.")
                .metadata(Map.of("filename", "notes.txt"))
                .score(0.55)
                .build();
        Document doc3 = Document.builder()
                .id("id-3")
                .text("Carryover is capped at 5 days.")
                .metadata(Map.of("filename", "handbook.docx", "chunk_index", "4"))
                .score(0.84)
                .build();

        when(vectorStore.similaritySearch("leave policy")).thenReturn(List.of(doc1, doc2, doc3));
        when(callResponseSpec.content()).thenReturn("You get annual leave [1] and can carry over 5 days [3, 1]. Out of range [99].");

        RagResponse response = ragService.askQuestion("leave policy");

        ArgumentCaptor<String> userPromptCaptor = ArgumentCaptor.forClass(String.class);
        verify(requestSpec).user(userPromptCaptor.capture());
        assertThat(userPromptCaptor.getValue())
                .contains("[1] Source: hr-policy.pdf (chunk 2)")
                .contains("[2] Source: notes.txt")
                .contains("[3] Source: handbook.docx (chunk 4)");

        assertThat(response.citations()).hasSize(2);

        Citation first = response.citations().get(0);
        assertThat(first.sourceNumber()).isEqualTo(1);
        assertThat(first.documentId()).isEqualTo("id-1");
        assertThat(first.filename()).isEqualTo("hr-policy.pdf");
        assertThat(first.chunkIndex()).isEqualTo(2);
        assertThat(first.score()).isEqualTo(0.91);
        assertThat(first.excerpt()).endsWith("...").hasSize(203);

        Citation second = response.citations().get(1);
        assertThat(second.sourceNumber()).isEqualTo(3);
        assertThat(second.documentId()).isEqualTo("id-3");
        assertThat(second.filename()).isEqualTo("handbook.docx");
        assertThat(second.chunkIndex()).isEqualTo(4);
        assertThat(second.score()).isEqualTo(0.84);
        assertThat(second.excerpt()).isEqualTo("Carryover is capped at 5 days.");
    }

    @Test
    void handlesMissingMetadataAndNoCitationsInAnswer() {
        Document doc = Document.builder()
                .id("id-1")
                .text("Some text without filename.")
                .build();

        when(vectorStore.similaritySearch("missing")).thenReturn(List.of(doc));
        when(callResponseSpec.content()).thenReturn("I do not have enough information to answer.");

        RagResponse response = ragService.askQuestion("missing");

        ArgumentCaptor<String> userPromptCaptor = ArgumentCaptor.forClass(String.class);
        verify(requestSpec).user(userPromptCaptor.capture());
        assertThat(userPromptCaptor.getValue()).contains("[1] Source: unknown");
        assertThat(response.citations()).isEmpty();
    }
}

