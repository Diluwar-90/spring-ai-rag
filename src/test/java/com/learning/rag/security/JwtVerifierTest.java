package com.learning.rag.security;

import com.learning.rag.config.AppSecurityProperties;
import org.junit.jupiter.api.Test;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JwtVerifierTest {

    static final String TEST_SECRET = "super-secret-jwt-signing-key-at-least-32-bytes!";

    private AppSecurityProperties props() {
        AppSecurityProperties props = new AppSecurityProperties();
        props.getJwt().setEnabled(true);
        props.getJwt().setSecret(TEST_SECRET);
        props.getJwt().setIssuer("https://auth.example.com");
        props.getJwt().setAudience("spring-ai-rag");
        return props;
    }

    static String signHs256(String headerJson, String payloadJson, String secret) throws Exception {
        Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
        String header = encoder.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8));
        String payload = encoder.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        String signingInput = header + "." + payload;

        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = encoder.encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.US_ASCII)));
        return signingInput + "." + signature;
    }

    @Test
    void verifiesValidHs256TokenWithClaimsAndRoles() throws Exception {
        long exp = Instant.now().plusSeconds(300).getEpochSecond();
        String payload = """
                {"sub":"alice","tenant_id":"acme","roles":["VIEWER","ROLE_EDITOR"],"iss":"https://auth.example.com","aud":"spring-ai-rag","exp":%d}
                """.formatted(exp);
        String token = signHs256("{\"alg\":\"HS256\",\"typ\":\"JWT\"}", payload, TEST_SECRET);

        JwtVerifier verifier = new JwtVerifier(props());
        SecurityPrincipal principal = verifier.verify(token);

        assertThat(principal.subject()).isEqualTo("alice");
        assertThat(principal.tenantId()).isEqualTo("acme");
        assertThat(principal.roles()).containsExactlyInAnyOrder(Role.VIEWER, Role.EDITOR);
        assertThat(principal.authType()).isEqualTo("JWT");
        assertThat(principal.tenantLocked()).isTrue();
    }

    @Test
    void rejectsExpiredWrongSignatureAlgNoneAndBadClaims() throws Exception {
        JwtVerifier verifier = new JwtVerifier(props());
        long future = Instant.now().plusSeconds(300).getEpochSecond();
        long past = Instant.now().minusSeconds(300).getEpochSecond();

        String expired = signHs256(
                "{\"alg\":\"HS256\"}",
                "{\"sub\":\"alice\",\"tenant_id\":\"acme\",\"roles\":[\"ADMIN\"],\"iss\":\"https://auth.example.com\",\"aud\":\"spring-ai-rag\",\"exp\":" + past + "}",
                TEST_SECRET);
        assertThatThrownBy(() -> verifier.verify(expired))
                .isInstanceOf(JwtVerificationException.class)
                .hasMessageContaining("expired");

        String wrongSig = signHs256(
                "{\"alg\":\"HS256\"}",
                "{\"sub\":\"alice\",\"tenant_id\":\"acme\",\"roles\":[\"ADMIN\"],\"iss\":\"https://auth.example.com\",\"aud\":\"spring-ai-rag\",\"exp\":" + future + "}",
                "another-secret-key-that-is-also-32-bytes-long!!");
        assertThatThrownBy(() -> verifier.verify(wrongSig))
                .isInstanceOf(JwtVerificationException.class)
                .hasMessageContaining("signature");

        String algNone = signHs256(
                "{\"alg\":\"none\"}",
                "{\"sub\":\"alice\",\"tenant_id\":\"acme\",\"roles\":[\"ADMIN\"],\"exp\":" + future + "}",
                TEST_SECRET);
        assertThatThrownBy(() -> verifier.verify(algNone))
                .isInstanceOf(JwtVerificationException.class)
                .hasMessageContaining("Unsupported JWT algorithm");

        String badIssuer = signHs256(
                "{\"alg\":\"HS256\"}",
                "{\"sub\":\"alice\",\"tenant_id\":\"acme\",\"roles\":[\"ADMIN\"],\"iss\":\"https://evil.com\",\"aud\":\"spring-ai-rag\",\"exp\":" + future + "}",
                TEST_SECRET);
        assertThatThrownBy(() -> verifier.verify(badIssuer))
                .isInstanceOf(JwtVerificationException.class)
                .hasMessageContaining("issuer");

        String missingTenant = signHs256(
                "{\"alg\":\"HS256\"}",
                "{\"sub\":\"alice\",\"roles\":[\"ADMIN\"],\"iss\":\"https://auth.example.com\",\"aud\":\"spring-ai-rag\",\"exp\":" + future + "}",
                TEST_SECRET);
        assertThatThrownBy(() -> verifier.verify(missingTenant))
                .isInstanceOf(JwtVerificationException.class)
                .hasMessageContaining("tenant");
    }
}

