package com.learning.rag.repository;

import com.learning.rag.dto.IngestionJob;

import java.util.List;
import java.util.Optional;

public interface IngestionJobRepository {

    void ensureSchema();

    IngestionJob create(IngestionJob job);

    Optional<IngestionJob> findByIdAndTenant(String jobId, String tenantId);

    List<IngestionJob> listRecentByTenant(String tenantId, int limit);

    void updateStatus(String jobId, String status, int attempts, Integer version, String errorMessage);
}

