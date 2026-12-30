package com.learning.rag.repository;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class IngestionJobSchemaInitializer implements ApplicationRunner {

    private final IngestionJobRepository repository;

    public IngestionJobSchemaInitializer(IngestionJobRepository repository) {
        this.repository = repository;
    }

    @Override
    public void run(ApplicationArguments args) {
        repository.ensureSchema();
    }
}

