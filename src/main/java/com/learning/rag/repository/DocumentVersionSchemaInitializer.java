package com.learning.rag.repository;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class DocumentVersionSchemaInitializer implements ApplicationRunner {

    private final DocumentVersionRepository repository;

    public DocumentVersionSchemaInitializer(DocumentVersionRepository repository) {
        this.repository = repository;
    }

    @Override
    public void run(ApplicationArguments args) {
        repository.ensureSchema();
    }
}

