package com.learning.rag.security;

import com.learning.rag.config.AppSecurityProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SecurityFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(SecurityFilter.class);

    public static final String API_KEY_HEADER = "X-API-Key";
    public static final String TENANT_ID_HEADER = "X-Tenant-Id";

    private static final long WINDOW_MILLIS = 60_000L;
    private static final Pattern VALID_TENANT_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");

    private final AppSecurityProperties securityProperties;
    private final ConcurrentHashMap<String, RateLimitBucket> rateLimitBuckets = new ConcurrentHashMap<>();
    private final AtomicLong lastCleanupTime = new AtomicLong(System.currentTimeMillis());

    public SecurityFilter(AppSecurityProperties securityProperties) {
        this.securityProperties = securityProperties;
        if (securityProperties.isEnabled() && effectiveApiKeys().isEmpty()) {
            log.warn("API security is enabled but no API keys are configured (app.security.api-keys / APP_API_KEYS). All /api/** requests will be rejected with 401.");
        }
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        addSecurityHeaders(request, response);

        String path = request.getRequestURI();
        if (!path.startsWith("/api/")) {
            filterChain.doFilter(request, response);
            return;
        }

        String apiKey = request.getHeader(API_KEY_HEADER);
        if (securityProperties.isEnabled()) {
            if (!isValidApiKey(apiKey)) {
                writeJsonError(response, HttpStatus.UNAUTHORIZED, "Unauthorized", "Missing or invalid API key.");
                return;
            }
        }

        if (securityProperties.getRateLimit().isEnabled()) {
            String clientKey = resolveRateLimitKey(request, apiKey);
            if (!tryAcquireRateLimit(clientKey)) {
                response.setHeader("Retry-After", "60");
                writeJsonError(response, HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests", "Rate limit exceeded. Please retry later.");
                return;
            }
        }

        String rawTenantId = request.getHeader(TENANT_ID_HEADER);
        String tenantId = TenantContext.DEFAULT_TENANT;
        if (rawTenantId != null && !rawTenantId.isBlank()) {
            String trimmed = rawTenantId.trim();
            if (!VALID_TENANT_PATTERN.matcher(trimmed).matches()) {
                writeJsonError(response, HttpStatus.BAD_REQUEST, "Bad Request", "Invalid X-Tenant-Id header format.");
                return;
            }
            tenantId = trimmed;
        }

        TenantContext.setTenantId(tenantId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }

    private void addSecurityHeaders(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'");
        if (request.isSecure()) {
            response.setHeader("Strict-Transport-Security", "max-age=31536000; includeSubDomains");
        }
    }

    private List<String> effectiveApiKeys() {
        return securityProperties.getApiKeys().stream()
                .filter(k -> k != null && !k.isBlank())
                .map(String::trim)
                .toList();
    }

    private boolean isValidApiKey(String providedKey) {
        if (providedKey == null || providedKey.isBlank()) {
            return false;
        }
        List<String> validKeys = effectiveApiKeys();
        if (validKeys.isEmpty()) {
            return false;
        }
        byte[] providedBytes = providedKey.trim().getBytes(StandardCharsets.UTF_8);
        boolean matched = false;
        for (String expected : validKeys) {
            byte[] expectedBytes = expected.getBytes(StandardCharsets.UTF_8);
            if (MessageDigest.isEqual(providedBytes, expectedBytes)) {
                matched = true;
            }
        }
        return matched;
    }

    private String resolveRateLimitKey(HttpServletRequest request, String apiKey) {
        if (apiKey != null && !apiKey.isBlank()) {
            return "key:" + sha256Hex(apiKey.trim());
        }
        String remoteAddr = request.getRemoteAddr();
        return "ip:" + (remoteAddr == null ? "unknown" : remoteAddr);
    }

    private boolean tryAcquireRateLimit(String clientKey) {
        long now = System.currentTimeMillis();
        cleanupExpiredBucketsIfNeeded(now);
        int limit = Math.max(1, securityProperties.getRateLimit().getRequestsPerMinute());

        RateLimitBucket bucket = rateLimitBuckets.compute(clientKey, (key, existing) -> {
            if (existing == null || now - existing.windowStart >= WINDOW_MILLIS) {
                return new RateLimitBucket(now, 1);
            }
            existing.count++;
            return existing;
        });

        return bucket.count <= limit;
    }

    private void cleanupExpiredBucketsIfNeeded(long now) {
        long last = lastCleanupTime.get();
        if (now - last >= WINDOW_MILLIS && lastCleanupTime.compareAndSet(last, now)) {
            rateLimitBuckets.entrySet().removeIf(entry -> now - entry.getValue().windowStart >= WINDOW_MILLIS);
        }
    }

    private String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private void writeJsonError(
            HttpServletResponse response,
            HttpStatus status,
            String error,
            String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        String body = """
                {"timestamp":"%s","status":%d,"error":"%s","message":"%s"}
                """.formatted(
                        Instant.now().toString(),
                        status.value(),
                        escapeJson(error),
                        escapeJson(message)
                ).strip();
        response.getWriter().write(body);
    }

    private String escapeJson(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static final class RateLimitBucket {
        final long windowStart;
        int count;

        RateLimitBucket(long windowStart, int count) {
            this.windowStart = windowStart;
            this.count = count;
        }
    }
}

