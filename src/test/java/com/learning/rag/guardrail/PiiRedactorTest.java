package com.learning.rag.guardrail;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PiiRedactorTest {

    private final PiiRedactor redactor = new PiiRedactor();

    @Test
    void redactsEmailSsnPhoneAndValidCreditCard() {
        String input = "Email alice@example.com, SSN 123-45-6789, phone 555-123-4567, card 4111-1111-1111-1111.";
        String redacted = redactor.redact(input);

        assertThat(redacted)
                .contains("[REDACTED_EMAIL]")
                .contains("[REDACTED_SSN]")
                .contains("[REDACTED_PHONE]")
                .contains("[REDACTED_CARD]")
                .doesNotContain("alice@example.com")
                .doesNotContain("123-45-6789")
                .doesNotContain("555-123-4567")
                .doesNotContain("4111-1111-1111-1111");
    }

    @Test
    void doesNotRedactNonLuhnDigitSequence() {
        String input = "Order reference 1234567890123456 is ready.";
        assertThat(redactor.redact(input)).isEqualTo(input);
    }
}

