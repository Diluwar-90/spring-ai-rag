package com.learning.rag.resilience;

import com.learning.rag.config.AppScalabilityProperties;
import com.learning.rag.exception.ServiceUnavailableException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiCircuitBreakerTest {

    @Test
    void opensAfterThresholdFailsFastAndClosesOnHalfOpenRecovery() throws Exception {
        AppScalabilityProperties props = new AppScalabilityProperties();
        props.getCircuitBreaker().setEnabled(true);
        props.getCircuitBreaker().setFailureThreshold(2);
        props.getCircuitBreaker().setOpenDurationSeconds(1);

        AiCircuitBreaker cb = new AiCircuitBreaker(props);
        assertThat(cb.getState()).isEqualTo(AiCircuitBreaker.State.CLOSED);

        assertThatThrownBy(() -> cb.execute("chat", () -> { throw new RuntimeException("boom 1"); }))
                .isInstanceOf(RuntimeException.class);
        assertThat(cb.getState()).isEqualTo(AiCircuitBreaker.State.CLOSED);

        assertThatThrownBy(() -> cb.execute("chat", () -> { throw new RuntimeException("boom 2"); }))
                .isInstanceOf(RuntimeException.class);
        assertThat(cb.getState()).isEqualTo(AiCircuitBreaker.State.OPEN);

        // Fails fast while OPEN
        assertThatThrownBy(() -> cb.execute("chat", () -> "should not run"))
                .isInstanceOf(ServiceUnavailableException.class)
                .hasMessageContaining("circuit open");

        // Wait for open duration to elapse -> HALF_OPEN probe closes circuit
        Thread.sleep(1050);
        assertThat(cb.getState()).isEqualTo(AiCircuitBreaker.State.HALF_OPEN);
        String result = cb.execute("chat", () -> "recovered");
        assertThat(result).isEqualTo("recovered");
        assertThat(cb.getState()).isEqualTo(AiCircuitBreaker.State.CLOSED);
    }
}

