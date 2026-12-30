package com.learning.rag.retrieval;

import com.learning.rag.config.AppGuardrailProperties;
import com.learning.rag.config.AppRetrievalProperties;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HybridRetrievalAndRerankerTest {

    @Test
    void fusesDenseAndKeywordResultsWithRrfAndReranksByExactMatch() {
        VectorStore vectorStore = mock(VectorStore.class);
        KeywordSearchRepository keywordRepo = mock(KeywordSearchRepository.class);

        AppGuardrailProperties guardrailProps = new AppGuardrailProperties();
        guardrailProps.setTopK(2);
        guardrailProps.setSimilarityThreshold(0.5);

        AppRetrievalProperties retrievalProps = new AppRetrievalProperties();
        retrievalProps.setHybridEnabled(true);
        retrievalProps.setCandidateTopK(10);
        retrievalProps.setRrfK(60);
        retrievalProps.setRerankerMode("lexical");

        Document denseOnly = Document.builder().id("d1").text("General HR guidelines for employees.").score(0.85).build();
        Document bothExact = Document.builder().id("d2").text("Policy POL-402 covers remote work stipend.").score(0.75).build();
        Document kwOnly = Document.builder().id("d3").text("Reference to POL-402 in appendix.").score(0.60).build();

        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(denseOnly, bothExact));
        when(keywordRepo.search(
                eq("POL-402 remote work"), eq("acme"), eq(null), eq(null), eq(Map.of("department", "hr")), eq(10)))
                .thenReturn(List.of(bothExact, kwOnly));

        HybridRetrievalService service = new HybridRetrievalService(
                vectorStore, keywordRepo, new RerankerService(retrievalProps), guardrailProps, retrievalProps);

        List<Document> results = service.retrieve(
                "POL-402 remote work", "acme", null, null, Map.of("department", "hr"));

        assertThat(results).hasSize(2);
        assertThat(results.get(0).getId()).isEqualTo("d2");

        ArgumentCaptor<SearchRequest> captor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(vectorStore).similaritySearch(captor.capture());
        assertThat(captor.getValue().getTopK()).isEqualTo(10);
        assertThat(captor.getValue().getFilterExpression().toString())
                .contains("acme")
                .contains("is_active")
                .contains("department")
                .contains("hr");
    }

    @Test
    void fallsBackToDenseResultsWhenKeywordSearchIsEmpty() {
        VectorStore vectorStore = mock(VectorStore.class);
        KeywordSearchRepository keywordRepo = mock(KeywordSearchRepository.class);

        AppGuardrailProperties guardrailProps = new AppGuardrailProperties();
        guardrailProps.setTopK(2);
        AppRetrievalProperties retrievalProps = new AppRetrievalProperties();
        retrievalProps.setRerankerMode("none");

        Document d1 = Document.builder().id("d1").text("Leave policy.").score(0.9).build();
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(d1));
        when(keywordRepo.search(any(), any(), any(), any(), any(), eq(20))).thenReturn(List.of());

        HybridRetrievalService service = new HybridRetrievalService(
                vectorStore, keywordRepo, new RerankerService(retrievalProps), guardrailProps, retrievalProps);

        List<Document> results = service.retrieve("leave", "acme", null, null, Map.of());
        assertThat(results).hasSize(1);
        assertThat(results.get(0).getId()).isEqualTo("d1");
    }
}

