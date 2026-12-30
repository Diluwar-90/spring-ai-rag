package com.learning.rag.resilience;

import com.learning.rag.config.AppScalabilityProperties;
import com.learning.rag.exception.ServiceUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

@Component
public class AiCircuitBreaker {

    private static final Logger log = LoggerFactory.getLogger(AiCircuitBreaker.class);

    public enum State {
        CLOSED, OPEN, HALF_OPEN
    }

    private final AppScalabilityProperties.CircuitBreaker properties;
    private final AtomicReference<State> state = new AtomicReference<>(State.CLOSED);
    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private volatile long openedAtMillis = 0L;

    public AiCircuitBreaker(AppScalabilityProperties scalabilityProperties) {
        this.properties = scalabilityProperties.getCircuitBreaker();
    }

    public <T> T execute(String operationName, Supplier<T> supplier) {
        if (!properties.isEnabled()) {
            return supplier.get();
        }

        if (!allowRequest()) {
            throw new ServiceUnavailableException(
                    "AI service temporarily unavailable (circuit open for " + operationName + "). Please retry shortly.");
        }

        try {
            T result = supplier.get();
            onSuccess();
            return result;
        } catch (RuntimeException ex) {
            onFailure(operationName, ex);
            throw ex;
        }
    }

    public State getState() {
        State current = state.get();
        if (current == State.OPEN && isOpenDurationElapsed()) {
            return State.HALF_OPEN;
        }
        return current;
    }

    private boolean allowRequest() {
        State current = state.get();
        if (current == State.CLOSED) {
            return true;
        }
        if (current == State.OPEN && isOpenDurationElapsed()) {
            return state.compareAndSet(State.OPEN, State.HALF_OPEN);
        }
        return false;
    }

    private boolean isOpenDurationElapsed() {
        long openDurationMillis = properties.getOpenDurationSeconds() * 1000L;
        return (Instant.now().toEpochMilli() - openedAtMillis) >= openDurationMillis;
    }

    private void onSuccess() {
        consecutiveFailures.set(0);
        State previous = state.getAndSet(State.CLOSED);
        if (previous != State.CLOSED) {
            log.info("AI circuit breaker transitioned from {} to CLOSED.", previous);
        }
    }

    private void onFailure(String operationName, RuntimeException ex) {
        int failures = consecutiveFailures.incrementAndGet();
        State current = state.get();
        if (current == State.HALF_OPEN || failures >= properties.getFailureThreshold()) {
            openedAtMillis = Instant.now().toEpochMilli();
            state.set(State.OPEN);
            log.warn("AI circuit breaker OPEN after {} consecutive failure(s) on {}: {}",
                    failures, operationName, ex.getMessage());
        }
    }
}

