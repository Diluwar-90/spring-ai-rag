package com.learning.rag.service;

import com.learning.rag.dto.DocumentUploadResponse;
import com.learning.rag.dto.DocumentVersion;
import com.learning.rag.exception.DocumentNotFoundException;
import com.learning.rag.guardrail.GuardrailService;
import com.learning.rag.repository.DocumentVersionRepository;
import com.learning.rag.retrieval.MetadataFilterValidator;
import com.learning.rag.scalability.RagCacheService;
import com.learning.rag.security.TenantContext;
import org.apache.tika.Tika;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class DocumentIngestionService {
    private static final Logger log = LoggerFactory.getLogger(DocumentIngestionService.class);

    private static final Set<String> ALLOWED_EXTENSIONS =
            Set.of("pdf", "docx", "doc", "txt", "pptx", "ppt");

    private static final Pattern VALID_DOCUMENT_KEY_PATTERN =
            Pattern.compile("^[a-zA-Z0-9._-]{1,160}$");

    private static final Map<String, Set<String>> ALLOWED_MIME_TYPES = Map.of(
            "pdf", Set.of("application/pdf"),
            "txt", Set.of("text/plain", "text/csv", "text/markdown", "text/x-web-markdown"),
            "doc", Set.of("application/msword", "application/x-tika-msoffice"),
            "docx", Set.of(
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "application/x-tika-ooxml",
                    "application/zip"
            ),
            "ppt", Set.of("application/vnd.ms-powerpoint", "application/x-tika-msoffice"),
            "pptx", Set.of(
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                    "application/x-tika-ooxml",
                    "application/zip"
            )
    );

    private final VectorStore vectorStore;
    private final DocumentChunkingService chunkingService;
    private final GuardrailService guardrailService;
    private final DocumentVersionRepository versionRepository;
    private final RagCacheService ragCacheService;
    private final Tika tika;

    public DocumentIngestionService(
            VectorStore vectorStore,
            DocumentChunkingService chunkingService,
            GuardrailService guardrailService,
            DocumentVersionRepository versionRepository,
            RagCacheService ragCacheService) {
        this.vectorStore = vectorStore;
        this.chunkingService = chunkingService;
        this.guardrailService = guardrailService;
        this.versionRepository = versionRepository;
        this.ragCacheService = ragCacheService;
        this.tika = new Tika();
    }

    @Transactional
    public DocumentUploadResponse uploadDocument(MultipartFile file) throws IOException {
        return uploadDocument(file, null);
    }

    @Transactional
    public DocumentUploadResponse uploadDocument(MultipartFile file, String rawDocumentKey) throws IOException {
        return uploadDocument(file, rawDocumentKey, Map.of());
    }

    @Transactional
    public DocumentUploadResponse uploadDocument(
            MultipartFile file,
            String rawDocumentKey,
            Map<String, String> rawCustomMetadata) throws IOException {
        if (file.isEmpty()) {
            throw new IllegalArgumentException("File is empty");
        }

        Map<String, String> customMetadata = MetadataFilterValidator.sanitizeCustomMetadata(rawCustomMetadata);

        String fileName = guardrailService.sanitizeFilename(file.getOriginalFilename());

        if (!fileName.contains(".")) {
            throw new IllegalArgumentException("Invalid file name");
        }

        String extension = fileName.substring(fileName.lastIndexOf(".") + 1).toLowerCase(Locale.ROOT);

        if (!ALLOWED_EXTENSIONS.contains(extension)) {
            throw new IllegalArgumentException("Invalid file extension");
        }

        byte[] fileBytes = file.getBytes();

        String detectedMimeType = tika.detect(fileBytes, fileName);
        if (!isMimeTypeAllowed(extension, detectedMimeType)) {
            throw new IllegalArgumentException("File content does not match allowed file type");
        }

        String tenantId = TenantContext.getTenantId();
        String documentKey = resolveDocumentKey(rawDocumentKey, fileName);
        String contentHash = sha256Hex(fileBytes);

        // Serialize concurrent version updates for the same (tenant_id, document_key)
        versionRepository.lockDocument(tenantId, documentKey);

        // Skip re-embedding if identical content is already the active version
        Optional<DocumentVersion> activeVersion = versionRepository.findActiveVersion(tenantId, documentKey);
        if (activeVersion.isPresent() && activeVersion.get().contentHash().equals(contentHash)) {
            DocumentVersion current = activeVersion.get();
            return new DocumentUploadResponse(
                    current.documentKey(),
                    current.version(),
                    current.filename(),
                    0,
                    current.chunkCount(),
                    true,
                    true,
                    "Identical document content is already active; skipped re-embedding."
            );
        }

        ByteArrayResource resource = new ByteArrayResource(fileBytes) {
            @Override
            public String getFilename() {
                return fileName;
            }
        };

        List<Document> documents;
        try {
            TikaDocumentReader reader = new TikaDocumentReader(resource);
            documents = reader.read();
        } catch (RuntimeException ex) {
            log.warn("Failed to parse uploaded document '{}' (extension={}): {}", fileName, extension, ex.getMessage());
            throw new IllegalArgumentException(
                    "Unable to parse document: file may be corrupted or password-protected.");
        }

        if (documents == null || documents.isEmpty()
                || documents.stream().allMatch(doc -> doc.getText() == null || doc.getText().isBlank())) {
            throw new IllegalArgumentException(
                    "Document contains no extractable text (file may be empty or scanned/image-only).");
        }

        int newVersion = versionRepository.findMaxVersion(tenantId, documentKey) + 1;
        Instant uploadedAt = Instant.now();

        documents.forEach(document -> {
            document.getMetadata().put("filename", fileName);
            document.getMetadata().put("tenant_id", tenantId);
            document.getMetadata().put("document_key", documentKey);
            document.getMetadata().put("version", newVersion);
            document.getMetadata().put("content_hash", contentHash);
            document.getMetadata().put("is_active", true);
            document.getMetadata().put("uploaded_at", uploadedAt.toString());
            document.getMetadata().putAll(customMetadata);
        });

        List<Document> rawChunks = chunkingService.splitDocuments(documents);
        if (rawChunks == null || rawChunks.isEmpty()) {
            throw new IllegalArgumentException("Document produced no indexable chunks.");
        }

        List<Document> sanitizedChunks = new ArrayList<>(rawChunks.size());

        for (int i = 0; i < rawChunks.size(); i++) {
            Document chunk = rawChunks.get(i);
            String sanitizedText = guardrailService.sanitizeInput(chunk.getText());
            if (sanitizedText.isBlank()) {
                continue;
            }
            chunk.getMetadata().put("chunk_index", sanitizedChunks.size());
            chunk.getMetadata().put("tenant_id", tenantId);
            chunk.getMetadata().put("filename", fileName);
            chunk.getMetadata().put("document_key", documentKey);
            chunk.getMetadata().put("version", newVersion);
            chunk.getMetadata().put("content_hash", contentHash);
            chunk.getMetadata().put("is_active", true);
            chunk.getMetadata().put("uploaded_at", uploadedAt.toString());
            chunk.getMetadata().putAll(customMetadata);

            if (!sanitizedText.equals(chunk.getText())) {
                sanitizedChunks.add(chunk.mutate().text(sanitizedText).build());
            } else {
                sanitizedChunks.add(chunk);
            }
        }

        if (sanitizedChunks.isEmpty()) {
            throw new IllegalArgumentException("Document produced no indexable chunks after sanitization.");
        }

        // Embed & store new version first so old active version remains intact if embedding fails
        vectorStore.add(sanitizedChunks);
        versionRepository.deactivateOtherVersions(tenantId, documentKey, newVersion);
        versionRepository.insertVersion(
                tenantId,
                documentKey,
                newVersion,
                fileName,
                contentHash,
                sanitizedChunks.size(),
                true,
                uploadedAt
        );
        ragCacheService.invalidateTenant(tenantId);

        String message = newVersion == 1
                ? "Document uploaded successfully"
                : "Document updated to version " + newVersion + "; previous version kept inactive.";

        return new DocumentUploadResponse(
                documentKey,
                newVersion,
                fileName,
                documents.size(),
                sanitizedChunks.size(),
                true,
                false,
                message
        );
    }

    public List<DocumentVersion> listActiveDocuments() {
        return versionRepository.listActiveDocuments(TenantContext.getTenantId());
    }

    public List<DocumentVersion> listVersions(String rawDocumentKey) {
        String tenantId = TenantContext.getTenantId();
        String documentKey = normalizeDocumentKey(rawDocumentKey);
        List<DocumentVersion> versions = versionRepository.listVersions(tenantId, documentKey);
        if (versions.isEmpty()) {
            throw new DocumentNotFoundException("Document not found: " + documentKey);
        }
        return versions;
    }

    @Transactional
    public DocumentVersion rollbackVersion(String rawDocumentKey, int targetVersion) {
        if (targetVersion <= 0) {
            throw new IllegalArgumentException("Version must be a positive integer");
        }
        String tenantId = TenantContext.getTenantId();
        String documentKey = normalizeDocumentKey(rawDocumentKey);
        versionRepository.lockDocument(tenantId, documentKey);

        DocumentVersion target = versionRepository.findVersion(tenantId, documentKey, targetVersion)
                .orElseThrow(() -> new DocumentNotFoundException(
                        "Version " + targetVersion + " not found for document: " + documentKey));

        versionRepository.deactivateOtherVersions(tenantId, documentKey, targetVersion);
        versionRepository.activateVersion(tenantId, documentKey, targetVersion);
        ragCacheService.invalidateTenant(tenantId);

        return new DocumentVersion(
                target.tenantId(),
                target.documentKey(),
                target.version(),
                target.filename(),
                target.contentHash(),
                target.chunkCount(),
                true,
                target.uploadedAt()
        );
    }

    @Transactional
    public void deleteDocument(String rawDocumentKey, boolean purge) {
        String tenantId = TenantContext.getTenantId();
        String documentKey = normalizeDocumentKey(rawDocumentKey);
        versionRepository.lockDocument(tenantId, documentKey);

        List<DocumentVersion> versions = versionRepository.listVersions(tenantId, documentKey);
        if (versions.isEmpty()) {
            throw new DocumentNotFoundException("Document not found: " + documentKey);
        }

        if (purge) {
            FilterExpressionBuilder fb = new FilterExpressionBuilder();
            vectorStore.delete(fb.and(
                    fb.eq("tenant_id", tenantId),
                    fb.eq("document_key", documentKey)
            ).build());
            versionRepository.deleteAllVersions(tenantId, documentKey);
        } else {
            versionRepository.deactivateAllVersions(tenantId, documentKey);
        }
        ragCacheService.invalidateTenant(tenantId);
    }

    public String normalizeDocumentKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new IllegalArgumentException("documentKey cannot be empty");
        }
        String normalized = rawKey.trim().toLowerCase(Locale.ROOT);
        if (!VALID_DOCUMENT_KEY_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("Invalid documentKey format");
        }
        return normalized;
    }

    private String resolveDocumentKey(String rawDocumentKey, String sanitizedFilename) {
        if (rawDocumentKey != null && !rawDocumentKey.isBlank()) {
            return normalizeDocumentKey(rawDocumentKey);
        }
        String fallback = sanitizedFilename.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9._-]", "-");
        return fallback.length() <= 160 ? fallback : fallback.substring(0, 160);
    }

    private String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private boolean isMimeTypeAllowed(String extension, String detectedMimeType) {
        if (detectedMimeType == null || detectedMimeType.isBlank()) {
            return false;
        }
        String normalized = detectedMimeType.toLowerCase(Locale.ROOT).split(";")[0].trim();
        Set<String> allowed = ALLOWED_MIME_TYPES.getOrDefault(extension, Set.of());
        return allowed.contains(normalized);
    }

}
