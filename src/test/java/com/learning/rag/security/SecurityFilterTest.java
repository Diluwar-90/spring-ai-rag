package com.learning.rag.security;

import com.learning.rag.audit.AuditService;
import com.learning.rag.audit.AuditService;
import com.learning.rag.config.AppSecurityProperties;
import com.learning.rag.repository.InMemoryAuditLogRepository;
import com.learning.rag.scalability.InMemoryRateLimiterService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityFilterTest {

    private AppSecurityProperties props(List<String> keys, int rpm) {
        AppSecurityProperties props = new AppSecurityProperties();
        props.setEnabled(true);
        props.setApiKeys(keys);
        props.getJwt().setEnabled(true);
        props.getJwt().setSecret(JwtVerifierTest.TEST_SECRET);
        props.getRateLimit().setEnabled(true);
        props.getRateLimit().setRequestsPerMinute(rpm);
        return props;
    }

    private String jwtFor(String sub, String tenant, String rolesJson) throws Exception {
        long exp = Instant.now().plusSeconds(300).getEpochSecond();
        return JwtVerifierTest.signHs256(
                "{\"alg\":\"HS256\"}",
                "{\"sub\":\"" + sub + "\",\"tenant_id\":\"" + tenant + "\",\"roles\":" + rolesJson + ",\"exp\":" + exp + "}",
                JwtVerifierTest.TEST_SECRET);
    }

    @Test
    void rejectsMissingOrInvalidApiKeySetsSecurityHeadersAndAuditsFailure() throws Exception {
        AppSecurityProperties props = props(List.of("valid-key"), 60);
        InMemoryAuditLogRepository auditRepo = new InMemoryAuditLogRepository();
        SecurityFilter filter = new SecurityFilter(props, new JwtVerifier(props), new AuditService(auditRepo), new InMemoryRateLimiterService());

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/rag/ask");
        req.addHeader(SecurityFilter.API_KEY_HEADER, "wrong-key");
        MockHttpServletResponse res = new MockHttpServletResponse();

        filter.doFilter(req, res, new MockFilterChain());

        assertThat(res.getStatus()).isEqualTo(401);
        assertThat(res.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(res.getHeader("X-Frame-Options")).isEqualTo("DENY");
        assertThat(res.getHeader("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(res.getHeader("Cache-Control")).isEqualTo("no-store");
        assertThat(res.getHeader("Content-Security-Policy")).contains("default-src 'none'");

        assertThat(auditRepo.allEvents()).hasSize(1);
        assertThat(auditRepo.allEvents().get(0).action()).isEqualTo("AUTH_FAILURE");
        assertThat(auditRepo.allEvents().get(0).outcome()).isEqualTo("DENIED");
    }

    @Test
    void propagatesAndClearsTenantAndPrincipalWithoutLoggingRawApiKey() throws Exception {
        AppSecurityProperties props = props(List.of("super-secret-api-key"), 60);
        InMemoryAuditLogRepository auditRepo = new InMemoryAuditLogRepository();
        SecurityFilter filter = new SecurityFilter(props, new JwtVerifier(props), new AuditService(auditRepo), new InMemoryRateLimiterService());

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/rag/ask");
        req.addHeader(SecurityFilter.API_KEY_HEADER, "super-secret-api-key");
        req.addHeader(SecurityFilter.TENANT_ID_HEADER, "team_alpha-1");
        MockHttpServletResponse res = new MockHttpServletResponse();

        AtomicReference<String> observedTenant = new AtomicReference<>();
        filter.doFilter(req, res, (request, response) -> observedTenant.set(TenantContext.getTenantId()));

        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(observedTenant.get()).isEqualTo("team_alpha-1");
        assertThat(TenantContext.getTenantId()).isEqualTo(TenantContext.DEFAULT_TENANT);
        assertThat(SecurityContext.getPrincipal()).isNull();

        assertThat(auditRepo.allEvents()).hasSize(1);
        assertThat(auditRepo.allEvents().get(0).actor())
                .startsWith("apikey:")
                .doesNotContain("super-secret-api-key");
        assertThat(auditRepo.allEvents().get(0).action()).isEqualTo("RAG_ASK");
        assertThat(auditRepo.allEvents().get(0).outcome()).isEqualTo("SUCCESS");
    }

    @Test
    void enforcesRbacAndBlocksTenantHeaderSpoofingForJwt() throws Exception {
        AppSecurityProperties props = props(List.of(), 60);
        InMemoryAuditLogRepository auditRepo = new InMemoryAuditLogRepository();
        SecurityFilter filter = new SecurityFilter(props, new JwtVerifier(props), new AuditService(auditRepo), new InMemoryRateLimiterService());

        String viewerJwt = jwtFor("viewer-1", "acme", "[\"VIEWER\"]");
        String editorJwt = jwtFor("editor-1", "acme", "[\"EDITOR\"]");
        String adminJwt = jwtFor("admin-1", "acme", "[\"ADMIN\"]");

        // VIEWER can ask RAG
        MockHttpServletRequest askReq = new MockHttpServletRequest("POST", "/api/rag/ask");
        askReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt);
        MockHttpServletResponse askRes = new MockHttpServletResponse();
        filter.doFilter(askReq, askRes, new MockFilterChain());
        assertThat(askRes.getStatus()).isEqualTo(200);

        // VIEWER cannot upload document (403)
        MockHttpServletRequest uploadViewerReq = new MockHttpServletRequest("POST", "/api/documents/upload");
        uploadViewerReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt);
        MockHttpServletResponse uploadViewerRes = new MockHttpServletResponse();
        filter.doFilter(uploadViewerReq, uploadViewerRes, new MockFilterChain());
        assertThat(uploadViewerRes.getStatus()).isEqualTo(403);

        // EDITOR can upload, cannot DELETE (403)
        MockHttpServletRequest uploadEditorReq = new MockHttpServletRequest("POST", "/api/documents/upload");
        uploadEditorReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + editorJwt);
        MockHttpServletResponse uploadEditorRes = new MockHttpServletResponse();
        filter.doFilter(uploadEditorReq, uploadEditorRes, new MockFilterChain());
        assertThat(uploadEditorRes.getStatus()).isEqualTo(200);

        MockHttpServletRequest deleteEditorReq = new MockHttpServletRequest("DELETE", "/api/documents/hr-policy");
        deleteEditorReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + editorJwt);
        MockHttpServletResponse deleteEditorRes = new MockHttpServletResponse();
        filter.doFilter(deleteEditorReq, deleteEditorRes, new MockFilterChain());
        assertThat(deleteEditorRes.getStatus()).isEqualTo(403);

        // ADMIN can DELETE and read audit logs
        MockHttpServletRequest deleteAdminReq = new MockHttpServletRequest("DELETE", "/api/documents/hr-policy");
        deleteAdminReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt);
        MockHttpServletResponse deleteAdminRes = new MockHttpServletResponse();
        filter.doFilter(deleteAdminReq, deleteAdminRes, new MockFilterChain());
        assertThat(deleteAdminRes.getStatus()).isEqualTo(200);

        // Tenant header spoofing blocked (403)
        MockHttpServletRequest spoofReq = new MockHttpServletRequest("POST", "/api/rag/ask");
        spoofReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt);
        spoofReq.addHeader(SecurityFilter.TENANT_ID_HEADER, "other-tenant");
        MockHttpServletResponse spoofRes = new MockHttpServletResponse();
        filter.doFilter(spoofReq, spoofRes, new MockFilterChain());
        assertThat(spoofRes.getStatus()).isEqualTo(403);

        assertThat(auditRepo.allEvents().stream().map(e -> e.action()))
                .contains("ACCESS_DENIED", "TENANT_MISMATCH", "DOCUMENT_DELETE");
    }

    @Test
    void enforcesTenantBoundApiKeyInvalidTenantAndRateLimit() throws Exception {
        AppSecurityProperties props = props(List.of("tenant-key"), 1);
        props.setApiKeyTenants(Map.of("tenant-key", "acme"));
        InMemoryAuditLogRepository auditRepo = new InMemoryAuditLogRepository();
        SecurityFilter filter = new SecurityFilter(props, new JwtVerifier(props), new AuditService(auditRepo), new InMemoryRateLimiterService());

        MockHttpServletRequest badTenantReq = new MockHttpServletRequest("POST", "/api/rag/ask");
        badTenantReq.addHeader(SecurityFilter.API_KEY_HEADER, "tenant-key");
        badTenantReq.addHeader(SecurityFilter.TENANT_ID_HEADER, "bad tenant;drop table");
        MockHttpServletResponse badTenantRes = new MockHttpServletResponse();
        filter.doFilter(badTenantReq, badTenantRes, new MockFilterChain());
        assertThat(badTenantRes.getStatus()).isEqualTo(400);

        MockHttpServletRequest spoofKeyReq = new MockHttpServletRequest("POST", "/api/rag/ask");
        spoofKeyReq.addHeader(SecurityFilter.API_KEY_HEADER, "tenant-key");
        spoofKeyReq.addHeader(SecurityFilter.TENANT_ID_HEADER, "evil-tenant");
        MockHttpServletResponse spoofKeyRes = new MockHttpServletResponse();
        filter.doFilter(spoofKeyReq, spoofKeyRes, new MockFilterChain());
        assertThat(spoofKeyRes.getStatus()).isEqualTo(403);

        MockHttpServletRequest firstAllowed = new MockHttpServletRequest("POST", "/api/rag/ask");
        firstAllowed.addHeader(SecurityFilter.API_KEY_HEADER, "tenant-key");
        MockHttpServletResponse firstRes = new MockHttpServletResponse();
        filter.doFilter(firstAllowed, firstRes, new MockFilterChain());
        assertThat(firstRes.getStatus()).isEqualTo(200);

        MockHttpServletRequest secondReq = new MockHttpServletRequest("POST", "/api/rag/ask");
        secondReq.addHeader(SecurityFilter.API_KEY_HEADER, "tenant-key");
        MockHttpServletResponse rateLimitedRes = new MockHttpServletResponse();
        filter.doFilter(secondReq, rateLimitedRes, new MockFilterChain());
        assertThat(rateLimitedRes.getStatus()).isEqualTo(429);
        assertThat(rateLimitedRes.getHeader("Retry-After")).isEqualTo("60");
    }
}
