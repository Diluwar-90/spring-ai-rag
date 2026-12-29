package com.learning.rag.guardrail;

import org.springframework.stereotype.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class PiiRedactor {

    private static final Pattern EMAIL_PATTERN =
            Pattern.compile("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b");

    private static final Pattern SSN_PATTERN =
            Pattern.compile("\\b(?!000|666|9\\d{2})\\d{3}-(?!00)\\d{2}-(?!0000)\\d{4}\\b");

    private static final Pattern CARD_CANDIDATE_PATTERN =
            Pattern.compile("\\b(?:\\d[ -]*?){13,19}\\b");

    private static final Pattern PHONE_PATTERN =
            Pattern.compile("(?<!\\w)(?:\\+?\\d{1,3}[\\s.-]?)?(?:\\(\\d{3}\\)|\\d{3})[\\s.-]\\d{3}[\\s.-]\\d{4}(?!\\w)");

    public String redact(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String result = EMAIL_PATTERN.matcher(text).replaceAll("[REDACTED_EMAIL]");
        result = SSN_PATTERN.matcher(result).replaceAll("[REDACTED_SSN]");
        result = redactCards(result);
        result = PHONE_PATTERN.matcher(result).replaceAll("[REDACTED_PHONE]");
        return result;
    }

    private String redactCards(String text) {
        Matcher matcher = CARD_CANDIDATE_PATTERN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String candidate = matcher.group();
            String digitsOnly = candidate.replaceAll("[ -]", "");
            if (digitsOnly.length() >= 13 && digitsOnly.length() <= 19 && passesLuhnCheck(digitsOnly)) {
                matcher.appendReplacement(sb, "[REDACTED_CARD]");
            } else {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(candidate));
            }
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private boolean passesLuhnCheck(String digits) {
        int sum = 0;
        boolean alternate = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int n = digits.charAt(i) - '0';
            if (n < 0 || n > 9) {
                return false;
            }
            if (alternate) {
                n *= 2;
                if (n > 9) {
                    n -= 9;
                }
            }
            sum += n;
            alternate = !alternate;
        }
        return sum % 10 == 0;
    }
}

