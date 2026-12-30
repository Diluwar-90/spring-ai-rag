package com.learning.rag.repository;

import com.learning.rag.dto.IngestionJob;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class InMemoryIngestionJobRepository implements IngestionJobRepository {

    private final ConcurrentHashMap<String, IngestionJob> store = new ConcurrentHashMap<>();

    @Override
    public void ensureSchema() {
        // No-op in memory
    }

    @Override
    public IngestionJob create(IngestionJob job) {
        store.put(job.jobId(), job);
        return job;
    }

    @Override
    public Optional<IngestionJob> findByIdAndTenant(String jobId, String tenantId) {
        IngestionJob job = store.get(jobId);
        if (job == null || !job.tenantId().equals(tenantId)) {
            return Optional.empty();
        }
        return Optional.of(job);
    }

    @Override
    public List<IngestionJob> listRecentByTenant(String tenantId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 200));
        return store.values().stream()
                .filter(j -> j.tenantId().equals(tenantId))
                .sorted(Comparator.comparing(IngestionJob::createdAt).reversed())
                .limit(safeLimit)
                .toList();
    }

    @Override
    public void updateStatus(String jobId, String status, int attempts, Integer version, String errorMessage) {
        store.computeIfPresent(jobId, (id, existing) -> new IngestionJob(
                existing.jobId(), existing.tenantId(), existing.documentKey(),
                existing.filename(), existing.contentType(), status, attempts,
                version, errorMessage, existing.createdAt(), Instant.now()));
    }
}

