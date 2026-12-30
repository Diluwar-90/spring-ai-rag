package com.learning.rag.scalability;

import com.learning.rag.dto.RagResponse;

import java.util.Optional;

public interface RagCacheService {

    Optional<RagResponse> get(
            String tenantId,
            String promptVersion,
            String documentKey,
            Integer version,
            String question
    );

    void put(
            String tenantId,
            String promptVersion,
            String documentKey,
            Integer version,
            String question,
            RagResponse response
    );

    void invalidateTenant(String tenantId);
}

