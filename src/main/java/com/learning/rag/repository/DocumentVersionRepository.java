package com.learning.rag.repository;

import com.learning.rag.dto.DocumentVersion;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface DocumentVersionRepository {

    void ensureSchema();

    void lockDocument(String tenantId, String documentKey);

    Optional<DocumentVersion> findActiveVersion(String tenantId, String documentKey);

    Optional<DocumentVersion> findVersion(String tenantId, String documentKey, int version);

    int findMaxVersion(String tenantId, String documentKey);

    List<DocumentVersion> listActiveDocuments(String tenantId);

    List<DocumentVersion> listVersions(String tenantId, String documentKey);

    DocumentVersion insertVersion(
            String tenantId,
            String documentKey,
            int version,
            String filename,
            String contentHash,
            int chunkCount,
            boolean active,
            Instant uploadedAt
    );

    void deactivateAllVersions(String tenantId, String documentKey);

    void deactivateOtherVersions(String tenantId, String documentKey, int excludedVersion);

    void activateVersion(String tenantId, String documentKey, int version);

    void deleteAllVersions(String tenantId, String documentKey);
}

