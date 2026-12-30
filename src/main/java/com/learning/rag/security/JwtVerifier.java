package com.learning.rag.security;

import com.learning.rag.config.AppSecurityProperties;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

@Component
public class JwtVerifier {

    private static final String HMAC_SHA256 = "HmacSHA256";
    private static final int MIN_SECRET_BYTES = 32;
    private static final Pattern VALID_TENANT_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");

    private final AppSecurityProperties.Jwt jwtProperties;
    private final ObjectMapper objectMapper;

    public JwtVerifier(AppSecurityProperties securityProperties) {
        this.jwtProperties = securityProperties.getJwt();
        this.objectMapper = new ObjectMapper();
    }

    public boolean isConfigured() {
        return jwtProperties.isEnabled()
                && jwtProperties.getSecret() != null
                && jwtProperties.getSecret().getBytes(StandardCharsets.UTF_8).length >= MIN_SECRET_BYTES;
    }

    public SecurityPrincipal verify(String token) {
        if (!jwtProperties.isEnabled()) {
            throw new JwtVerificationException("JWT authentication is disabled.");
        }
        if (token == null || token.isBlank()) {
            throw new JwtVerificationException("Missing JWT token.");
        }
        byte[] secretBytes = jwtProperties.getSecret().getBytes(StandardCharsets.UTF_8);
        if (secretBytes.length < MIN_SECRET_BYTES) {
            throw new JwtVerificationException("JWT secret is not configured or shorter than 32 bytes.");
        }

        String[] parts = token.trim().split("\\.");
        if (parts.length != 3) {
            throw new JwtVerificationException("Malformed JWT token.");
        }

        byte[] headerBytes = decodeBase64Url(parts[0], "header");
        byte[] payloadBytes = decodeBase64Url(parts[1], "payload");
        byte[] providedSignature = decodeBase64Url(parts[2], "signature");

        JsonNode header = parseJson(headerBytes, "header");
        String alg = textOrNull(header, "alg");
        if (!"HS256".equals(alg)) {
            throw new JwtVerificationException("Unsupported JWT algorithm.");
        }

        String signingInput = parts[0] + "." + parts[1];
        byte[] expectedSignature = signHmacSha256(signingInput.getBytes(StandardCharsets.US_ASCII), secretBytes);
        if (!MessageDigest.isEqual(providedSignature, expectedSignature)) {
            throw new JwtVerificationException("Invalid JWT signature.");
        }

        JsonNode claims = parseJson(payloadBytes, "payload");
        long now = Instant.now().getEpochSecond();
        long skew = jwtProperties.getClockSkewSeconds();

        if (!claims.has("exp") || !claims.get("exp").isNumber()) {
            throw new JwtVerificationException("JWT exp claim is required.");
        }
        long exp = claims.get("exp").asLong();
        if (now - skew >= exp) {
            throw new JwtVerificationException("JWT token has expired.");
        }

        if (claims.has("nbf") && claims.get("nbf").isNumber()) {
            long nbf = claims.get("nbf").asLong();
            if (now + skew < nbf) {
                throw new JwtVerificationException("JWT token is not yet valid.");
            }
        }

        String expectedIssuer = jwtProperties.getIssuer();
        if (expectedIssuer != null && !expectedIssuer.isBlank()) {
            String issuer = textOrNull(claims, "iss");
            if (!expectedIssuer.equals(issuer)) {
                throw new JwtVerificationException("Invalid JWT issuer.");
            }
        }

        String expectedAudience = jwtProperties.getAudience();
        if (expectedAudience != null && !expectedAudience.isBlank()) {
            if (!audienceMatches(claims.get("aud"), expectedAudience)) {
                throw new JwtVerificationException("Invalid JWT audience.");
            }
        }

        String subject = textOrNull(claims, "sub");
        if (subject == null || subject.isBlank()) {
            throw new JwtVerificationException("JWT sub claim is required.");
        }

        String tenantId = textOrNull(claims, jwtProperties.getTenantClaim());
        if (tenantId == null || !VALID_TENANT_PATTERN.matcher(tenantId).matches()) {
            throw new JwtVerificationException("JWT tenant claim is missing or invalid.");
        }

        Set<Role> roles = extractRoles(claims.get(jwtProperties.getRolesClaim()));
        if (roles.isEmpty()) {
            throw new JwtVerificationException("JWT does not contain any recognized roles.");
        }

        return new SecurityPrincipal(subject.trim(), tenantId, roles, "JWT", true);
    }

    private byte[] decodeBase64Url(String segment, String partName) {
        try {
            return Base64.getUrlDecoder().decode(segment);
        } catch (IllegalArgumentException ex) {
            throw new JwtVerificationException("Invalid Base64URL in JWT " + partName + ".");
        }
    }

    private JsonNode parseJson(byte[] bytes, String partName) {
        try {
            return objectMapper.readTree(bytes);
        } catch (RuntimeException ex) {
            throw new JwtVerificationException("Invalid JSON in JWT " + partName + ".");
        }
    }

    private byte[] signHmacSha256(byte[] data, byte[] secret) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secret, HMAC_SHA256));
            return mac.doFinal(data);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("HMAC-SHA256 is unavailable", ex);
        }
    }

    private boolean audienceMatches(JsonNode audNode, String expectedAudience) {
        if (audNode == null || audNode.isNull()) {
            return false;
        }
        if (audNode.isString()) {
            return expectedAudience.equals(audNode.asString());
        }
        if (audNode.isArray()) {
            for (JsonNode entry : audNode) {
                if (entry.isString() && expectedAudience.equals(entry.asString())) {
                    return true;
                }
            }
        }
        return false;
    }

    private Set<Role> extractRoles(JsonNode rolesNode) {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        if (rolesNode == null || rolesNode.isNull()) {
            return roles;
        }
        if (rolesNode.isArray()) {
            for (JsonNode item : rolesNode) {
                if (item.isString()) {
                    Optional<Role> parsed = Role.parse(item.asString());
                    parsed.ifPresent(roles::add);
                }
            }
        } else if (rolesNode.isString()) {
            String[] tokens = rolesNode.asString().split("[,\\s]+");
            for (String token : tokens) {
                Role.parse(token).ifPresent(roles::add);
            }
        }
        return roles;
    }

    private String textOrNull(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        JsonNode value = node.get(field);
        return value.isString() ? value.asString() : null;
    }
}

