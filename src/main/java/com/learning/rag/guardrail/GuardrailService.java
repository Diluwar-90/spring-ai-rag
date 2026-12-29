package com.learning.rag.guardrail;

import com.learning.rag.config.AppGuardrailProperties;
import com.learning.rag.dto.Citation;
import com.learning.rag.exception.GuardrailViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.moderation.ModerationModel;
import org.springframework.ai.moderation.ModerationPrompt;
import org.springframework.ai.moderation.ModerationResponse;
import org.springframework.ai.moderation.ModerationResult;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class GuardrailService {

    private static final Logger log = LoggerFactory.getLogger(GuardrailService.class);
    private static final int MAX_FILENAME_LENGTH = 120;

    private static final List<Pattern> PROMPT_INJECTION_PATTERNS = List.of(
            Pattern.compile("(?i)\\bignore\\s+(all\\s+)?(previous|prior|above)\\s+(instructions?|prompts?|rules?)\\b"),
            Pattern.compile("(?i)\\bdisregard\\s+(all\\s+)?(previous|prior|above|system)\\s+(instructions?|prompts?|rules?)\\b"),
            Pattern.compile("(?i)\\b(reveal|show|print|leak|output)\\s+(me\\s+)?(the\\s+|your\\s+)?(system\\s+prompt|hidden\\s+instructions?)\\b"),
            Pattern.compile("(?i)\\boverride\\s+(the\\s+)?(system|safety|security)\\s+(prompt|instructions?|rules?)\\b"),
            Pattern.compile("(?i)</?\\s*context_source\\b"),
            Pattern.compile("(?i)\\byou\\s+are\\s+now\\s+(in\\s+)?(developer|jailbreak|dan)\\s+mode\\b")
    );

    private static final Pattern NON_ALPHANUMERIC_WORDS = Pattern.compile("[^a-z0-9]+");
    private static final Set<String> STOP_WORDS = Set.of(
            "the", "and", "for", "that", "this", "with", "from", "are", "was", "were",
            "have", "has", "had", "not", "but", "can", "will", "your", "you", "they",
            "their", "into", "about", "there", "been", "being", "than", "then", "also",
            "more", "some", "such", "only", "when", "what", "which", "who", "how"
    );

    private final AppGuardrailProperties properties;
    private final PiiRedactor piiRedactor;
    private final ModerationModel moderationModel;

    public GuardrailService(
            AppGuardrailProperties properties,
            PiiRedactor piiRedactor,
            ObjectProvider<ModerationModel> moderationModelProvider) {
        this.properties = properties;
        this.piiRedactor = piiRedactor;
        this.moderationModel = moderationModelProvider.getIfAvailable();
    }

    public void validateUserInput(String input) {
        if (input == null || input.isBlank()) {
            throw new IllegalArgumentException("Input cannot be empty");
        }

        if (properties.isPromptInjectionCheckEnabled()) {
            for (Pattern pattern : PROMPT_INJECTION_PATTERNS) {
                if (pattern.matcher(input).find()) {
                    throw new GuardrailViolationException("Input was blocked due to potential prompt injection.");
                }
            }
        }

        String lowerInput = input.toLowerCase(Locale.ROOT);
        for (String term : properties.getBlockedTerms()) {
            if (term != null && !term.isBlank() && lowerInput.contains(term.trim().toLowerCase(Locale.ROOT))) {
                throw new GuardrailViolationException("Input contains disallowed content.");
            }
        }

        checkModeration(input, "Input");
    }

    public String sanitizeInput(String text) {
        if (text == null) {
            return "";
        }
        return properties.isPiiRedactionEnabled() ? piiRedactor.redact(text) : text;
    }

    public String sanitizeOutput(String output) {
        if (output == null) {
            return "";
        }
        checkModeration(output, "Output");
        return properties.isPiiRedactionEnabled() ? piiRedactor.redact(output) : output;
    }

    public String sanitizeFilename(String rawFilename) {
        if (rawFilename == null || rawFilename.isBlank()) {
            return "unknown";
        }
        // Strip any directory path components (Unix or Windows)
        String baseName = rawFilename;
        int lastSlash = Math.max(baseName.lastIndexOf('/'), baseName.lastIndexOf('\\'));
        if (lastSlash >= 0) {
            baseName = baseName.substring(lastSlash + 1);
        }
        // Remove control chars, quotes, and angle brackets to prevent header/prompt injection
        String cleaned = baseName
                .replaceAll("[\\p{Cntrl}<>\"']", "")
                .replaceAll("\\.\\.+", ".")
                .strip();

        if (cleaned.isBlank() || cleaned.equals(".")) {
            return "unknown";
        }
        return cleaned.length() <= MAX_FILENAME_LENGTH
                ? cleaned
                : cleaned.substring(0, MAX_FILENAME_LENGTH);
    }

    public String escapeContextForPrompt(String text) {
        if (text == null) {
            return "";
        }
        return text
                .replaceAll("(?i)<\\s*/\\s*context_source\\s*>", "[/context_source]")
                .replaceAll("(?i)<\\s*context_source\\b", "[context_source");
    }

    public boolean isGrounded(String answer, List<Citation> citedSources, List<String> retrievedTexts) {
        if (answer == null || answer.isBlank()) {
            return false;
        }
        String lower = answer.toLowerCase(Locale.ROOT);
        if (lower.contains("do not have enough information")
                || lower.contains("could not find relevant information")) {
            return true;
        }
        if (citedSources.isEmpty()) {
            return false;
        }

        Set<String> answerTerms = extractSignificantTerms(answer);
        if (answerTerms.isEmpty()) {
            return true;
        }

        String combinedContext = citedSources.stream()
                .map(c -> {
                    int idx = c.sourceNumber() - 1;
                    return (idx >= 0 && idx < retrievedTexts.size()) ? retrievedTexts.get(idx) : c.excerpt();
                })
                .collect(Collectors.joining(" "));

        Set<String> contextTerms = extractSignificantTerms(combinedContext);
        long overlap = answerTerms.stream().filter(contextTerms::contains).count();
        return overlap >= 1;
    }

    private Set<String> extractSignificantTerms(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(NON_ALPHANUMERIC_WORDS.split(text.toLowerCase(Locale.ROOT)))
                .filter(token -> token.length() >= 4 && !STOP_WORDS.contains(token))
                .collect(Collectors.toSet());
    }

    private void checkModeration(String text, String direction) {
        if (!properties.isModerationEnabled()) {
            return;
        }
        if (moderationModel == null) {
            log.warn("Moderation is enabled (app.guardrails.moderation-enabled=true) but no ModerationModel bean is available.");
            return;
        }
        ModerationResponse response = moderationModel.call(new ModerationPrompt(text));
        if (response != null && response.getResult() != null && response.getResult().getOutput() != null) {
            List<ModerationResult> results = response.getResult().getOutput().getResults();
            boolean flagged = results != null && results.stream().anyMatch(ModerationResult::isFlagged);
            if (flagged) {
                throw new GuardrailViolationException(direction + " was flagged by content moderation.");
            }
        }
    }
}

