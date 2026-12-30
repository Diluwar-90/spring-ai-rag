package com.learning.rag.retrieval;

import com.learning.rag.config.AppRetrievalProperties;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class RerankerService {

    private static final Pattern TOKEN_SPLIT = Pattern.compile("[^a-z0-9-]+");
    private static final Set<String> STOP_WORDS = Set.of(
            "the", "and", "for", "that", "this", "with", "from", "are", "was", "were",
            "have", "has", "had", "not", "but", "can", "will", "your", "you", "they",
            "their", "into", "about", "there", "what", "which", "who", "how", "when"
    );

    private final AppRetrievalProperties properties;

    public RerankerService(AppRetrievalProperties properties) {
        this.properties = properties;
    }

    public List<Document> rerank(String query, List<Document> candidates, int topK) {
        if (candidates == null || candidates.isEmpty() || topK <= 0) {
            return List.of();
        }
        String mode = properties.getRerankerMode();
        if ("none".equalsIgnoreCase(mode)) {
            return candidates.stream().limit(topK).toList();
        }

        String normalizedQuery = query == null ? "" : query.toLowerCase(Locale.ROOT).strip();
        Set<String> queryTerms = tokenize(normalizedQuery);
        double maxBaseScore = candidates.stream()
                .mapToDouble(d -> d.getScore() == null ? 0.0 : d.getScore())
                .max()
                .orElse(0.0);

        return candidates.stream()
                .map(doc -> new ScoredCandidate(doc, computeScore(normalizedQuery, queryTerms, doc, maxBaseScore)))
                .sorted(Comparator.comparingDouble(ScoredCandidate::rerankScore).reversed())
                .limit(topK)
                .map(sc -> Document.builder()
                        .id(sc.document().getId())
                        .text(sc.document().getText() == null ? "" : sc.document().getText())
                        .metadata(sc.document().getMetadata())
                        .score(sc.rerankScore())
                        .build())
                .toList();
    }

    private double computeScore(String normalizedQuery, Set<String> queryTerms, Document doc, double maxBaseScore) {
        double rawBase = doc.getScore() == null ? 0.0 : doc.getScore();
        double normalizedBase = maxBaseScore > 0.0 ? (rawBase / maxBaseScore) : 0.0;

        String text = doc.getText() == null ? "" : doc.getText().toLowerCase(Locale.ROOT);
        double termCoverage = 0.0;
        if (!queryTerms.isEmpty()) {
            Set<String> docTerms = tokenize(text);
            long matched = queryTerms.stream().filter(docTerms::contains).count();
            termCoverage = (double) matched / queryTerms.size();
        }

        double phraseBoost = (!normalizedQuery.isEmpty() && normalizedQuery.length() >= 4 && text.contains(normalizedQuery))
                ? 0.2
                : 0.0;

        return (0.55 * normalizedBase) + (0.45 * termCoverage) + phraseBoost;
    }

    private Set<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(TOKEN_SPLIT.split(text))
                .filter(token -> token.length() >= 2 && !STOP_WORDS.contains(token))
                .collect(Collectors.toSet());
    }

    private record ScoredCandidate(Document document, double rerankScore) {
    }
}

