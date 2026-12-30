
package com.learning.rag.service;

import com.learning.rag.config.AppGuardrailProperties;
import com.learning.rag.config.AppPromptProperties;
import com.learning.rag.dto.Citation;
import com.learning.rag.dto.RagResponse;
import com.learning.rag.dto.StreamMetadataEvent;
import com.learning.rag.dto.UsageInfo;
import com.learning.rag.exception.GuardrailViolationException;
import com.learning.rag.guardrail.GuardrailService;
import com.learning.rag.prompt.PromptManager;
import com.learning.rag.resilience.AiCircuitBreaker;
import com.learning.rag.retrieval.HybridRetrievalService;
import com.learning.rag.retrieval.MetadataFilterValidator;
import com.learning.rag.scalability.RagCacheService;
import com.learning.rag.security.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.SafeGuardAdvisor;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.document.Document;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class RagService {

    private static final Logger log = LoggerFactory.getLogger(RagService.class);

    private static final int MAX_EXCERPT_LENGTH = 200;
    private static final int STREAM_REDACTION_TAIL_CHARS = 40;
    private static final String NO_RESULTS_MESSAGE =
            "I could not find relevant information in the uploaded documents.";

    private static final Pattern CITATION_PATTERN = Pattern.compile("\\[(\\d+(?:\\s*,\\s*\\d+)*)]");
    private static final Pattern VALID_DOCUMENT_KEY_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]{1,160}$");

    private final ChatClient chatClient;
    private final HybridRetrievalService hybridRetrievalService;
    private final GuardrailService guardrailService;
    private final AppGuardrailProperties guardrailProperties;
    private final PromptManager promptManager;
    private final AppPromptProperties promptProperties;
    private final RagCacheService ragCacheService;
    private final AiCircuitBreaker circuitBreaker;

    public RagService(
            ChatClient.Builder chatClientBuilder,
            HybridRetrievalService hybridRetrievalService,
            GuardrailService guardrailService,
            AppGuardrailProperties guardrailProperties,
            PromptManager promptManager,
            AppPromptProperties promptProperties,
            RagCacheService ragCacheService,
            AiCircuitBreaker circuitBreaker) {

        List<String> blockedTerms = guardrailProperties.getBlockedTerms() == null
                ? List.of()
                : guardrailProperties.getBlockedTerms().stream()
                        .filter(term -> term != null && !term.isBlank())
                        .map(String::trim)
                        .toList();
        if (!blockedTerms.isEmpty()) {
            SafeGuardAdvisor safeGuardAdvisor = SafeGuardAdvisor.builder()
                    .sensitiveWords(blockedTerms)
                    .failureResponse("I cannot fulfill this request because it contains disallowed content.")
                    .build();
            this.chatClient = chatClientBuilder
                    .defaultAdvisors(safeGuardAdvisor)
                    .build();
        } else {
            this.chatClient = chatClientBuilder.build();
        }

        this.hybridRetrievalService = hybridRetrievalService;
        this.guardrailService = guardrailService;
        this.guardrailProperties = guardrailProperties;
        this.promptManager = promptManager;
        this.promptProperties = promptProperties;
        this.ragCacheService = ragCacheService;
        this.circuitBreaker = circuitBreaker;
    }

    public RagResponse askQuestion(String question) {
        return askQuestion(question, null, null, null);
    }

    public RagResponse askQuestion(String question, String rawDocumentKey, Integer version) {
        return askQuestion(question, rawDocumentKey, version, null);
    }

    public RagResponse askQuestion(
            String question,
            String rawDocumentKey,
            Integer version,
            Map<String, String> rawFilters) {
        String promptVersion = promptManager.getActiveVersion();
        String tenantId = TenantContext.getTenantId();
        String normalizedKey = validateAndNormalizeDocumentKey(rawDocumentKey, version);
        Map<String, String> filters = MetadataFilterValidator.sanitizeQueryFilters(rawFilters);
        String cacheDocScope = buildCacheDocScope(normalizedKey, filters);

        guardrailService.validateUserInput(question);
        String sanitizedQuestion = guardrailService.sanitizeInput(question);

        var cached = ragCacheService.get(tenantId, promptVersion, cacheDocScope, version, sanitizedQuestion);
        if (cached.isPresent()) {
            return cached.get();
        }

        PreparedRagContext prepared = prepareContextAfterValidation(
                sanitizedQuestion, tenantId, normalizedKey, version, filters);

        if (prepared.allCitations().isEmpty()) {
            return new RagResponse(prepared.sanitizedQuestion(), NO_RESULTS_MESSAGE, List.of(), true, promptVersion, null);
        }

        String systemPrompt = promptManager.getSystemPrompt();
        String userPrompt = promptManager.renderUserPrompt(prepared.context(), prepared.sanitizedQuestion());

        ChatResponse chatResponse = circuitBreaker.execute("chat", () ->
                chatClient.prompt()
                        .options(buildChatOptions())
                        .system(systemPrompt)
                        .user(userPrompt)
                        .call()
                        .chatResponse());

        String rawAnswer = extractContent(chatResponse);
        UsageInfo usage = extractUsage(chatResponse);

        String safeAnswer = guardrailService.sanitizeOutput(rawAnswer);
        List<Citation> citedSources = extractCitedSources(safeAnswer, prepared.allCitations());
        boolean grounded = guardrailService.isGrounded(safeAnswer, citedSources, prepared.retrievedTexts());

        RagResponse response = new RagResponse(
                prepared.sanitizedQuestion(), safeAnswer, citedSources, grounded, promptVersion, usage);
        ragCacheService.put(tenantId, promptVersion, cacheDocScope, version, sanitizedQuestion, response);
        return response;
    }

    public SseEmitter streamQuestion(String question, String rawDocumentKey, Integer version) {
        return streamQuestion(question, rawDocumentKey, version, null);
    }

    public SseEmitter streamQuestion(
            String question,
            String rawDocumentKey,
            Integer version,
            Map<String, String> rawFilters) {
        PreparedRagContext prepared = prepareContext(question, rawDocumentKey, version, rawFilters);
        String promptVersion = promptManager.getActiveVersion();
        SseEmitter emitter = new SseEmitter(promptProperties.getStreamTimeoutMillis());

        if (prepared.allCitations().isEmpty()) {
            sendEventQuietly(emitter, "token", NO_RESULTS_MESSAGE);
            sendEventQuietly(emitter, "metadata",
                    new StreamMetadataEvent(prepared.sanitizedQuestion(), List.of(), true, promptVersion, true));
            emitter.complete();
            return emitter;
        }

        String systemPrompt = promptManager.getSystemPrompt();
        String userPrompt = promptManager.renderUserPrompt(prepared.context(), prepared.sanitizedQuestion());

        StringBuilder rawAnswerBuffer = new StringBuilder();
        StringBuilder pendingBuffer = new StringBuilder();
        boolean redactPii = guardrailProperties.isPiiRedactionEnabled();
        AtomicReference<Disposable> subscriptionRef = new AtomicReference<>();

        Runnable cancelSubscription = () -> {
            Disposable disposable = subscriptionRef.getAndSet(null);
            if (disposable != null && !disposable.isDisposed()) {
                disposable.dispose();
            }
        };
        emitter.onCompletion(cancelSubscription);
        emitter.onTimeout(() -> {
            cancelSubscription.run();
            emitter.complete();
        });
        emitter.onError(ex -> cancelSubscription.run());

        Flux<String> tokenFlux = chatClient.prompt()
                .options(buildChatOptions())
                .system(systemPrompt)
                .user(userPrompt)
                .stream()
                .content();

        Disposable subscription = tokenFlux.subscribe(
                chunk -> {
                    if (chunk == null || chunk.isEmpty()) {
                        return;
                    }
                    rawAnswerBuffer.append(chunk);
                    if (!redactPii) {
                        sendEventQuietly(emitter, "token", chunk);
                        return;
                    }
                    pendingBuffer.append(chunk);
                    if (pendingBuffer.length() > STREAM_REDACTION_TAIL_CHARS) {
                        int flushEnd = pendingBuffer.length() - STREAM_REDACTION_TAIL_CHARS;
                        // Prefer flushing on whitespace boundary to keep PII tokens intact
                        int ws = lastWhitespaceIndex(pendingBuffer, flushEnd);
                        if (ws > 0) {
                            String segment = pendingBuffer.substring(0, ws + 1);
                            pendingBuffer.delete(0, ws + 1);
                            sendEventQuietly(emitter, "token", guardrailService.sanitizeInput(segment));
                        }
                    }
                },
                error -> {
                    log.error("Error while streaming RAG answer", error);
                    sendEventQuietly(emitter, "error", Map.of("message", "Streaming failed while generating answer."));
                    emitter.complete();
                },
                () -> {
                    try {
                        String fullRawAnswer = rawAnswerBuffer.toString();
                        String safeFullAnswer = guardrailService.sanitizeOutput(fullRawAnswer);
                        if (pendingBuffer.length() > 0) {
                            sendEventQuietly(emitter, "token", guardrailService.sanitizeInput(pendingBuffer.toString()));
                            pendingBuffer.setLength(0);
                        }
                        List<Citation> citedSources = extractCitedSources(safeFullAnswer, prepared.allCitations());
                        boolean grounded = guardrailService.isGrounded(safeFullAnswer, citedSources, prepared.retrievedTexts());
                        sendEventQuietly(emitter, "metadata",
                                new StreamMetadataEvent(prepared.sanitizedQuestion(), citedSources, grounded, promptVersion, true));
                        emitter.complete();
                    } catch (GuardrailViolationException ex) {
                        log.warn("Streaming output blocked by guardrail: {}", ex.getMessage());
                        sendEventQuietly(emitter, "error", Map.of("message", ex.getMessage()));
                        emitter.complete();
                    }
                }
        );
        subscriptionRef.set(subscription);

        return emitter;
    }

    private PreparedRagContext prepareContext(
            String question,
            String rawDocumentKey,
            Integer version,
            Map<String, String> rawFilters) {
        String normalizedDocumentKey = validateAndNormalizeDocumentKey(rawDocumentKey, version);
        Map<String, String> filters = MetadataFilterValidator.sanitizeQueryFilters(rawFilters);
        guardrailService.validateUserInput(question);
        String sanitizedQuestion = guardrailService.sanitizeInput(question);
        return prepareContextAfterValidation(
                sanitizedQuestion, TenantContext.getTenantId(), normalizedDocumentKey, version, filters);
    }

    private String buildCacheDocScope(String normalizedKey, Map<String, String> filters) {
        String docPart = normalizedKey == null ? "*" : normalizedKey;
        String filterPart = MetadataFilterValidator.canonicalFilterKey(filters);
        return filterPart.isEmpty() ? docPart : docPart + "|" + filterPart;
    }

    private String validateAndNormalizeDocumentKey(String rawDocumentKey, Integer version) {
        if (version != null && (rawDocumentKey == null || rawDocumentKey.isBlank())) {
            throw new IllegalArgumentException("documentKey is required when querying a specific version.");
        }
        if (rawDocumentKey != null && !rawDocumentKey.isBlank()) {
            String normalized = rawDocumentKey.trim().toLowerCase(Locale.ROOT);
            if (!VALID_DOCUMENT_KEY_PATTERN.matcher(normalized).matches()) {
                throw new IllegalArgumentException("Invalid documentKey format");
            }
            return normalized;
        }
        return null;
    }

    private PreparedRagContext prepareContextAfterValidation(
            String sanitizedQuestion,
            String tenantId,
            String normalizedDocumentKey,
            Integer version,
            Map<String, String> filters) {
        List<Document> retrievedDocuments = hybridRetrievalService.retrieve(
                sanitizedQuestion, tenantId, normalizedDocumentKey, version, filters);
        if (retrievedDocuments.isEmpty()) {
            return new PreparedRagContext(sanitizedQuestion, "", List.of(), List.of());
        }

        int maxContextChars = Math.max(200, promptProperties.getMaxContextChars());
        List<Citation> allCitations = new ArrayList<>();
        List<String> retrievedTexts = new ArrayList<>(retrievedDocuments.size());
        StringBuilder contextBuilder = new StringBuilder();

        for (int i = 0; i < retrievedDocuments.size(); i++) {
            Document document = retrievedDocuments.get(i);
            String sanitizedDocText = guardrailService.sanitizeInput(document.getText());
            Citation citation = toCitation(allCitations.size() + 1, document, sanitizedDocText);
            String entry = formatContextEntry(citation, sanitizedDocText);

            int projectedLength = contextBuilder.length() + (contextBuilder.isEmpty() ? 0 : 2) + entry.length();
            if (projectedLength > maxContextChars) {
                if (!allCitations.isEmpty()) {
                    log.debug("Context budget ({} chars) reached after {} chunks; skipping remaining chunks.",
                            maxContextChars, allCitations.size());
                    break;
                }
                int available = Math.max(100, maxContextChars - 120);
                String truncated = sanitizedDocText.length() > available
                        ? sanitizedDocText.substring(0, available)
                        : sanitizedDocText;
                citation = toCitation(1, document, truncated);
                entry = formatContextEntry(citation, truncated);
                sanitizedDocText = truncated;
            }

            allCitations.add(citation);
            retrievedTexts.add(sanitizedDocText);

            if (!contextBuilder.isEmpty()) {
                contextBuilder.append("\n\n");
            }
            contextBuilder.append(entry);
        }

        return new PreparedRagContext(sanitizedQuestion, contextBuilder.toString(), allCitations, retrievedTexts);
    }

    private ChatOptions.Builder<?> buildChatOptions() {
        ChatOptions.Builder<?> builder = ChatOptions.builder();
        if (promptProperties.getTemperature() != null) {
            builder.temperature(promptProperties.getTemperature());
        }
        if (promptProperties.getMaxTokens() != null) {
            builder.maxTokens(promptProperties.getMaxTokens());
        }
        return builder;
    }

    private String extractContent(ChatResponse chatResponse) {
        if (chatResponse == null
                || chatResponse.getResult() == null
                || chatResponse.getResult().getOutput() == null
                || chatResponse.getResult().getOutput().getText() == null) {
            return "";
        }
        return chatResponse.getResult().getOutput().getText();
    }

    private UsageInfo extractUsage(ChatResponse chatResponse) {
        if (chatResponse == null || chatResponse.getMetadata() == null) {
            return null;
        }
        ChatResponseMetadata metadata = chatResponse.getMetadata();
        Usage usage = metadata.getUsage();
        if (usage == null && metadata.getModel() == null) {
            return null;
        }
        return new UsageInfo(
                usage != null ? usage.getPromptTokens() : null,
                usage != null ? usage.getCompletionTokens() : null,
                usage != null ? usage.getTotalTokens() : null,
                metadata.getModel()
        );
    }

    private int lastWhitespaceIndex(CharSequence text, int maxIndex) {
        for (int i = Math.min(maxIndex, text.length() - 1); i >= 0; i--) {
            if (Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    private void sendEventQuietly(SseEmitter emitter, String eventName, Object data) {
        try {
            SseEmitter.SseEventBuilder event = SseEmitter.event().name(eventName);
            if (data instanceof String text) {
                event.data(text, MediaType.TEXT_PLAIN);
            } else {
                event.data(data, MediaType.APPLICATION_JSON);
            }
            emitter.send(event);
        } catch (IOException | IllegalStateException e) {
            log.debug("Failed to send SSE event '{}' (client may have disconnected): {}", eventName, e.getMessage());
        }
    }

    private Citation toCitation(int sourceNumber, Document document, String sanitizedText) {
        Map<String, Object> metadata = document.getMetadata() == null
                ? Map.of()
                : document.getMetadata();

        Object rawFilename = metadata.get("filename");
        String filename = guardrailService.sanitizeFilename(
                rawFilename == null ? null : rawFilename.toString()
        );

        Object rawDocumentKey = metadata.get("document_key");
        String documentKey = (rawDocumentKey != null && !rawDocumentKey.toString().isBlank())
                ? rawDocumentKey.toString()
                : null;

        Integer version = parseInteger(metadata.get("version"));
        Integer chunkIndex = parseInteger(metadata.get("chunk_index"));
        String excerpt = buildExcerpt(sanitizedText);

        return new Citation(
                sourceNumber,
                document.getId(),
                documentKey,
                version,
                filename,
                chunkIndex,
                document.getScore(),
                excerpt
        );
    }

    private Integer parseInteger(Object rawValue) {
        if (rawValue instanceof Number number) {
            return number.intValue();
        }
        if (rawValue instanceof String value && !value.isBlank()) {
            try {
                return Integer.parseInt(value.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private String buildExcerpt(String text) {
        if (text == null) {
            return "";
        }
        String trimmed = text.strip();
        if (trimmed.length() <= MAX_EXCERPT_LENGTH) {
            return trimmed;
        }
        return trimmed.substring(0, MAX_EXCERPT_LENGTH) + "...";
    }

    private String formatContextEntry(Citation citation, String text) {
        String safeText = guardrailService.escapeContextForPrompt(text);
        StringBuilder attrs = new StringBuilder();
        attrs.append("id=\"").append(citation.sourceNumber()).append("\"");
        attrs.append(" filename=\"").append(citation.filename()).append("\"");
        if (citation.version() != null) {
            attrs.append(" version=\"").append(citation.version()).append("\"");
        }
        if (citation.chunkIndex() != null) {
            attrs.append(" chunk=\"").append(citation.chunkIndex()).append("\"");
        }
        return """
                <context_source %s>
                %s
                </context_source>""".formatted(attrs, safeText);
    }

    private List<Citation> extractCitedSources(String answer, List<Citation> allCitations) {
        Set<Integer> citedNumbers = new TreeSet<>();
        Matcher matcher = CITATION_PATTERN.matcher(answer);

        while (matcher.find()) {
            String[] parts = matcher.group(1).split(",");
            for (String part : parts) {
                try {
                    int sourceNumber = Integer.parseInt(part.trim());
                    if (sourceNumber >= 1 && sourceNumber <= allCitations.size()) {
                        citedNumbers.add(sourceNumber);
                    }
                } catch (NumberFormatException ignored) {
                    // Ignore malformed or out-of-range citation numbers
                }
            }
        }

        return citedNumbers.stream()
                .map(number -> allCitations.get(number - 1))
                .toList();
    }

    private record PreparedRagContext(
            String sanitizedQuestion,
            String context,
            List<Citation> allCitations,
            List<String> retrievedTexts
    ) {
    }

}
