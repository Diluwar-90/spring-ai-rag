package com.learning.rag.retrieval;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MetadataFilterValidatorTest {

    @Test
    void sanitizesValidMetadataAndAllowsFilenameOnlyOnQueryFilters() {
        Map<String, String> cleaned = MetadataFilterValidator.sanitizeCustomMetadata(
                Map.of("Department", " HR ", "region", "APAC"));
        assertThat(cleaned)
                .containsEntry("department", "HR")
                .containsEntry("region", "APAC");

        assertThat(MetadataFilterValidator.canonicalFilterKey(cleaned))
                .isEqualTo("department=HR&region=APAC");

        assertThat(MetadataFilterValidator.sanitizeQueryFilters(Map.of("filename", "policy.pdf")))
                .containsEntry("filename", "policy.pdf");

        assertThatThrownBy(() -> MetadataFilterValidator.sanitizeCustomMetadata(Map.of("filename", "evil.pdf")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Reserved");
    }

    @Test
    void rejectsReservedAndInvalidKeys() {
        assertThatThrownBy(() -> MetadataFilterValidator.sanitizeQueryFilters(Map.of("tenant_id", "other")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Reserved");
        assertThatThrownBy(() -> MetadataFilterValidator.sanitizeQueryFilters(Map.of("bad-key!", "x")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Invalid metadata/filter key");
    }
}

