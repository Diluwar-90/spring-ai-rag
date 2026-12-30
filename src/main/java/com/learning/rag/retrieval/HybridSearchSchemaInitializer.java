package com.learning.rag.retrieval;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class HybridSearchSchemaInitializer implements ApplicationRunner {

    private final KeywordSearchRepository keywordSearchRepository;

    public HybridSearchSchemaInitializer(KeywordSearchRepository keywordSearchRepository) {
        this.keywordSearchRepository = keywordSearchRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        keywordSearchRepository.ensureIndex();
    }
}

