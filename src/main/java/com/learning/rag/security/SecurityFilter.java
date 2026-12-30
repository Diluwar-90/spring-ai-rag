package com.learning.rag.security;

import com.learning.rag.audit.AuditService;
import com.learning.rag.config.AppSecurityProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class SecurityFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(SecurityFilter.class);

    public static final String API_KEY_HEADER = "X-API-Key";
    public static final String TENANT_ID_HEADER = "X-Tenant-Id";
    private static final String BEARER_PREFIX = "Bearer ";

    private static final long WINDOW_MILLIS = 60_000L;
    private static final Pattern VALID_TENANT_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");

    private static final Set<Role> ADMIN_ONLY = EnumSet.of(Role.ADMIN);
    private static final Set<Role> EDITOR_OR_ADMIN = EnumSet.of(Role.EDITOR, Role.ADMIN);
    private static final Set<Role> ANY_ROLE = EnumSet.of(Role.VIEWER, Role.EDITOR, Role.ADMIN);

    private final AppSecurityProperties securityProperties;
    private final JwtVerifier jwtVerifier;
    private final AuditService auditService;

    private final ConcurrentHashMap<String, RateLimitBucket> rateLimitBuckets = new ConcurrentHashMap<>();
    private final AtomicLong lastCleanupTime = new AtomicLong(System.currentTimeMillis());

    public SecurityFilter(
            AppSecurityProperties securityProperties,
            JwtVerifier jwtVerifier,
            AuditService auditService) {
        this.securityProperties = securityProperties;
        this.jwtVerifier = jwtVerifier;
        this.auditService = auditService;
        if (securityProperties.isEnabled() && effectiveApiKeys().isEmpty() && !jwtVerifier.isConfigured()) {
            log.warn("API security is enabled but neither APP_API_KEYS nor APP_JWT_SECRET (32+ bytes) is configured. All /api/** requests will be rejected with 401.");
        }
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        addSecurityHeaders(request, response);

        String path = request.getRequestURI();
        String method = request.getMethod();
        String clientIp = request.getRemoteAddr();

        if (!path.startsWith("/api/")) {
            filterChain.doFilter(request, response);
            return;
        }

        // Validate optional X-Tenant-Id format up front
        String headerTenantId = null;
        String rawTenantHeader = request.getHeader(TENANT_ID_HEADER);
        if (rawTenantHeader != null && !rawTenantHeader.isBlank()) {
            String trimmed = rawTenantHeader.trim();
            if (!VALID_TENANT_PATTERN.matcher(trimmed).matches()) {
                auditService.record(
                        TenantContext.DEFAULT_TENANT, "anonymous", "",
                        "INVALID_TENANT_HEADER", method, path, null,
                        HttpStatus.BAD_REQUEST.value(), "DENIED", clientIp,
                        "Invalid X-Tenant-Id header format.");
                writeJsonError(response, HttpStatus.BAD_REQUEST, "Bad Request", "Invalid X-Tenant-Id header format.");
                return;
            }
            headerTenantId = trimmed;
        }

        // 1. Authenticate (JWT Bearer or API Key)
        SecurityPrincipal principal;
        if (securityProperties.isEnabled()) {
            try {
                principal = authenticate(request, headerTenantId);
            } catch (JwtVerificationException ex) {
                auditService.record(
                        headerTenantId, "anonymous", "",
                        "AUTH_FAILURE", method, path, null,
                        HttpStatus.UNAUTHORIZED.value(), "DENIED", clientIp,
                        ex.getMessage());
                writeJsonError(response, HttpStatus.UNAUTHORIZED, "Unauthorized", ex.getMessage());
                return;
            }

            if (principal == null) {
                auditService.record(
                        headerTenantId, "anonymous", "",
                        "AUTH_FAILURE", method, path, null,
                        HttpStatus.UNAUTHORIZED.value(), "DENIED", clientIp,
                        "Missing or invalid authentication credentials.");
                writeJsonError(response, HttpStatus.UNAUTHORIZED, "Unauthorized", "Missing or invalid authentication credentials.");
                return;
            }
        } else {
            String devTenant = headerTenantId == null ? TenantContext.DEFAULT_TENANT : headerTenantId;
            principal = new SecurityPrincipal("anonymous", devTenant, ANY_ROLE, "DISABLED", false);
        }

        // 2. Enforce tenant binding (prevents X-Tenant-Id header spoofing)
        if (principal.tenantLocked() && headerTenantId != null && !headerTenantId.equals(principal.tenantId())) {
            auditService.record(
                    principal.tenantId(), principal.subject(), principal.rolesCsv(),
                    "TENANT_MISMATCH", method, path, headerTenantId,
                    HttpStatus.FORBIDDEN.value(), "DENIED", clientIp,
                    "X-Tenant-Id header does not match authenticated tenant.");
            writeJsonError(response, HttpStatus.FORBIDDEN, "Forbidden", "Tenant header does not match authenticated tenant.");
            return;
        }

        // 3. Rate limiting
        if (securityProperties.getRateLimit().isEnabled()) {
            String rateKey = resolveRateLimitKey(request, principal);
            if (!tryAcquireRateLimit(rateKey)) {
                auditService.record(
                        principal.tenantId(), principal.subject(), principal.rolesCsv(),
                        "RATE_LIMIT_EXCEEDED", method, path, null,
                        HttpStatus.TOO_MANY_REQUESTS.value(), "DENIED", clientIp,
                        "Rate limit exceeded.");
                response.setHeader("Retry-After", "60");
                writeJsonError(response, HttpStatus.TOO_MANY_REQUESTS, "Too Many Requests", "Rate limit exceeded. Please retry later.");
                return;
            }
        }

        // 4. RBAC authorization
        Set<Role> requiredRoles = resolveRequiredRoles(method, path);
        if (!principal.hasAnyRole(requiredRoles)) {
            auditService.record(
                    principal.tenantId(), principal.subject(), principal.rolesCsv(),
                    "ACCESS_DENIED", method, path, resolveResource(path),
                    HttpStatus.FORBIDDEN.value(), "DENIED", clientIp,
                    "Insufficient role for endpoint.");
            writeJsonError(response, HttpStatus.FORBIDDEN, "Forbidden", "Insufficient permissions for this action.");
            return;
        }

        SecurityContext.setPrincipal(principal);
        TenantContext.setTenantId(principal.tenantId());
        String action = resolveAction(method, path, request);
        String resource = resolveResource(path);
        boolean threw = false;

        try {
            filterChain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException ex) {
            threw = true;
            throw ex;
        } finally {
            int status = threw && response.getStatus() < 400
                    ? HttpStatus.INTERNAL_SERVER_ERROR.value()
                    : response.getStatus();
            String outcome = status < 400 ? "SUCCESS" : (status == 422 ? "BLOCKED" : "FAILURE");
            auditService.record(
                    principal.tenantId(), principal.subject(), principal.rolesCsv(),
                    action, method, path, resource,
                    status, outcome, clientIp, null);
            SecurityContext.clear();
            TenantContext.clear();
        }
    }

    private SecurityPrincipal authenticate(HttpServletRequest request, String headerTenantId) {
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader != null && authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            String token = authHeader.substring(BEARER_PREFIX.length()).trim();
            return jwtVerifier.verify(token);
        }

        String apiKey = request.getHeader(API_KEY_HEADER);
        if (apiKey != null && !apiKey.isBlank()) {
            String trimmedKey = apiKey.trim();
            if (!isValidApiKey(trimmedKey)) {
                return null;
            }
            Map<String, String> keyTenants = securityProperties.getApiKeyTenants();
            String boundTenant = keyTenants == null ? null : keyTenants.get(trimmedKey);
            boolean tenantLocked = boundTenant != null && !boundTenant.isBlank();
            String tenantId = tenantLocked
                    ? boundTenant.trim()
                    : (headerTenantId == null ? TenantContext.DEFAULT_TENANT : headerTenantId);
            String actor = "apikey:" + sha256Hex(trimmedKey).substring(0, 12);
            return new SecurityPrincipal(actor, tenantId, ADMIN_ONLY, "API_KEY", tenantLocked);
        }

        return null;
    }

    private Set<Role> resolveRequiredRoles(String method, String path) {
        if (path.startsWith("/api/audit-logs")) {
            return ADMIN_ONLY;
        }
        if ("DELETE".equalsIgnoreCase(method) && path.startsWith("/api/documents/")) {
            return ADMIN_ONLY;
        }
        if (path.equals("/api/documents/upload")
                || (path.startsWith("/api/documents/") && path.contains("/rollback/"))
                || path.startsWith("/api/embeddings/")) {
            return EDITOR_OR_ADMIN;
        }
        return ANY_ROLE;
    }

    private String resolveAction(String method, String path, HttpServletRequest request) {
        if (path.equals("/api/rag/ask")) {
            return "RAG_ASK";
        }
        if (path.equals("/api/rag/ask/stream")) {
            return "RAG_STREAM";
        }
        if (path.equals("/api/documents/upload")) {
            return "DOCUMENT_UPLOAD";
        }
        if (path.equals("/api/documents") && "GET".equalsIgnoreCase(method)) {
            return "DOCUMENT_LIST";
        }
        if (path.startsWith("/api/documents/") && path.endsWith("/versions")) {
            return "DOCUMENT_VERSIONS_LIST";
        }
        if (path.startsWith("/api/documents/") && path.contains("/rollback/")) {
            return "DOCUMENT_ROLLBACK";
        }
        if ("DELETE".equalsIgnoreCase(method) && path.startsWith("/api/documents/")) {
            return Boolean.parseBoolean(request.getParameter("purge")) ? "DOCUMENT_PURGE" : "DOCUMENT_DELETE";
        }
        if (path.startsWith("/api/audit-logs")) {
            return "AUDIT_LOG_READ";
        }
        if (path.equals("/api/embeddings/generate")) {
            return "EMBEDDING_GENERATE";
        }
        if (path.equals("/api/embeddings/store")) {
            return "EMBEDDING_STORE";
        }
        if (path.equals("/api/embeddings/search")) {
            return "EMBEDDING_SEARCH";
        }
        return method + "_API";
    }

    private String resolveResource(String path) {
        if (path.startsWith("/api/documents/") && !path.equals("/api/documents/upload")) {
            String remainder = path.substring("/api/documents/".length());
            int slash = remainder.indexOf('/');
            return slash > 0 ? remainder.substring(0, slash) : remainder;
        }
        return null;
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

    private String resolveRateLimitKey(HttpServletRequest request, SecurityPrincipal principal) {
        if (principal != null && !"anonymous".equals(principal.subject())) {
            return principal.authType() + ":" + principal.tenantId() + ":" + principal.subject();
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
