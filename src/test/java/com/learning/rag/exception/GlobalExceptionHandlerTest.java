package com.learning.rag.exception;

import com.learning.rag.dto.ApiErrorResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void mapsExceptionsWithoutLeakingInternalDetails() {
        ResponseEntity<ApiErrorResponse> guardrail =
                handler.handleGuardrailViolation(new GuardrailViolationException("Blocked input."));
        assertThat(guardrail.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(guardrail.getBody()).isNotNull();
        assertThat(guardrail.getBody().message()).isEqualTo("Blocked input.");

        ResponseEntity<ApiErrorResponse> tooLarge =
                handler.handleMaxUploadSize(new MaxUploadSizeExceededException(10L));
        assertThat(tooLarge.getStatusCode()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE);

        ResponseEntity<ApiErrorResponse> unexpected =
                handler.handleUnexpected(new RuntimeException("secret db password stacktrace"));
        assertThat(unexpected.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(unexpected.getBody()).isNotNull();
        assertThat(unexpected.getBody().message()).isEqualTo("An unexpected error occurred.");
    }
}

