package com.learning.rag.repository;

import com.learning.rag.dto.DocumentVersion;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public class InMemoryDocumentVersionRepository implements DocumentVersionRepository {

    private final List<DocumentVersion> store = new ArrayList<>();

    @Override
    public void ensureSchema() {
        // No-op in memory
    }

    @Override
    public void lockDocument(String tenantId, String documentKey) {
        // No-op in memory
    }

    @Override
    public Optional<DocumentVersion> findActiveVersion(String tenantId, String documentKey) {
        return store.stream()
                .filter(v -> v.tenantId().equals(tenantId) && v.documentKey().equals(documentKey) && v.active())
                .max(Comparator.comparingInt(DocumentVersion::version));
    }

    @Override
    public Optional<DocumentVersion> findVersion(String tenantId, String documentKey, int version) {
        return store.stream()
                .filter(v -> v.tenantId().equals(tenantId) && v.documentKey().equals(documentKey) && v.version() == version)
                .findFirst();
    }

    @Override
    public int findMaxVersion(String tenantId, String documentKey) {
        return store.stream()
                .filter(v -> v.tenantId().equals(tenantId) && v.documentKey().equals(documentKey))
                .mapToInt(DocumentVersion::version)
                .max()
                .orElse(0);
    }

    @Override
    public List<DocumentVersion> listActiveDocuments(String tenantId) {
        return store.stream()
                .filter(v -> v.tenantId().equals(tenantId) && v.active())
                .sorted(Comparator.comparing(DocumentVersion::uploadedAt).reversed()
                        .thenComparing(DocumentVersion::documentKey))
                .toList();
    }

    @Override
    public List<DocumentVersion> listVersions(String tenantId, String documentKey) {
        return store.stream()
                .filter(v -> v.tenantId().equals(tenantId) && v.documentKey().equals(documentKey))
                .sorted(Comparator.comparingInt(DocumentVersion::version).reversed())
                .toList();
    }

    @Override
    public DocumentVersion insertVersion(
            String tenantId,
            String documentKey,
            int version,
            String filename,
            String contentHash,
            int chunkCount,
            boolean active,
            Instant uploadedAt) {
        DocumentVersion created = new DocumentVersion(
                tenantId, documentKey, version, filename, contentHash, chunkCount, active, uploadedAt);
        store.add(created);
        return created;
    }

    @Override
    public void deactivateAllVersions(String tenantId, String documentKey) {
        for (int i = 0; i < store.size(); i++) {
            DocumentVersion v = store.get(i);
            if (v.tenantId().equals(tenantId) && v.documentKey().equals(documentKey) && v.active()) {
                store.set(i, withActive(v, false));
            }
        }
    }

    @Override
    public void deactivateOtherVersions(String tenantId, String documentKey, int excludedVersion) {
        for (int i = 0; i < store.size(); i++) {
            DocumentVersion v = store.get(i);
            if (v.tenantId().equals(tenantId)
                    && v.documentKey().equals(documentKey)
                    && v.version() != excludedVersion
                    && v.active()) {
                store.set(i, withActive(v, false));
            }
        }
    }

    @Override
    public void activateVersion(String tenantId, String documentKey, int version) {
        for (int i = 0; i < store.size(); i++) {
            DocumentVersion v = store.get(i);
            if (v.tenantId().equals(tenantId) && v.documentKey().equals(documentKey) && v.version() == version) {
                store.set(i, withActive(v, true));
            }
        }
    }

    @Override
    public void deleteAllVersions(String tenantId, String documentKey) {
        store.removeIf(v -> v.tenantId().equals(tenantId) && v.documentKey().equals(documentKey));
    }

    private DocumentVersion withActive(DocumentVersion v, boolean active) {
        return new DocumentVersion(
                v.tenantId(), v.documentKey(), v.version(), v.filename(),
                v.contentHash(), v.chunkCount(), active, v.uploadedAt());
    }
}

