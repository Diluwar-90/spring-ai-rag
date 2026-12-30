package com.learning.rag.repository;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class AuditSchemaInitializer implements ApplicationRunner {

    private final AuditLogRepository auditLogRepository;

    public AuditSchemaInitializer(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        auditLogRepository.ensureSchema();
    }
}

