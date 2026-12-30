package com.learning.rag.prompt;

import com.learning.rag.config.AppPromptProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

@Service
public class PromptManager {

    private static final Pattern VALID_VERSION_PATTERN = Pattern.compile("^[a-zA-Z0-9._-]{1,32}$");

    private final AppPromptProperties promptProperties;
    private final ConcurrentHashMap<String, String> templateCache = new ConcurrentHashMap<>();

    public PromptManager(AppPromptProperties promptProperties) {
        this.promptProperties = promptProperties;
    }

    public String getActiveVersion() {
        String version = promptProperties.getVersion();
        if (version == null || !VALID_VERSION_PATTERN.matcher(version).matches()) {
            throw new IllegalStateException("Invalid prompt version configured: " + version);
        }
        return version;
    }

    public String getSystemPrompt() {
        return loadTemplate("prompts/rag-system-" + getActiveVersion() + ".st");
    }

    public String renderUserPrompt(String context, String question) {
        String template = loadTemplate("prompts/rag-user-" + getActiveVersion() + ".st");
        String safeContext = context == null ? "" : context;
        String safeQuestion = question == null ? "" : question;
        // Literal replacement avoids template parsing errors or injection from untrusted braces/angle brackets
        return template
                .replace("{{context}}", safeContext)
                .replace("{{question}}", safeQuestion);
    }

    private String loadTemplate(String classpathLocation) {
        return templateCache.computeIfAbsent(classpathLocation, location -> {
            ClassPathResource resource = new ClassPathResource(location);
            if (!resource.exists()) {
                throw new IllegalStateException("Prompt template not found on classpath: " + location);
            }
            try (InputStream is = resource.getInputStream()) {
                return new String(is.readAllBytes(), StandardCharsets.UTF_8).strip();
            } catch (IOException e) {
                throw new IllegalStateException("Failed to load prompt template: " + location, e);
            }
        });
    }
}

