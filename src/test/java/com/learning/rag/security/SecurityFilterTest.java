package com.learning.rag.security;

import com.learning.rag.config.AppSecurityProperties;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class SecurityFilterTest {

    private AppSecurityProperties props(List<String> keys, int rpm) {
        AppSecurityProperties props = new AppSecurityProperties();
        props.setEnabled(true);
        props.setApiKeys(keys);
        props.getRateLimit().setEnabled(true);
        props.getRateLimit().setRequestsPerMinute(rpm);
        return props;
    }

    @Test
    void rejectsMissingOrInvalidApiKeyAndSetsSecurityHeaders() throws Exception {
        SecurityFilter filter = new SecurityFilter(props(List.of("valid-key"), 60));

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
    }

    @Test
    void propagatesAndClearsTenantIdForValidRequest() throws Exception {
        SecurityFilter filter = new SecurityFilter(props(List.of("valid-key"), 60));

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/rag/ask");
        req.addHeader(SecurityFilter.API_KEY_HEADER, "valid-key");
        req.addHeader(SecurityFilter.TENANT_ID_HEADER, "team_alpha-1");
        MockHttpServletResponse res = new MockHttpServletResponse();

        AtomicReference<String> observedTenant = new AtomicReference<>();
        filter.doFilter(req, res, (request, response) -> observedTenant.set(TenantContext.getTenantId()));

        assertThat(res.getStatus()).isEqualTo(200);
        assertThat(observedTenant.get()).isEqualTo("team_alpha-1");
        assertThat(TenantContext.getTenantId()).isEqualTo(TenantContext.DEFAULT_TENANT);
    }

    @Test
    void rejectsInvalidTenantIdAndEnforcesRateLimit() throws Exception {
        SecurityFilter filter = new SecurityFilter(props(List.of("valid-key"), 1));

        MockHttpServletRequest badTenantReq = new MockHttpServletRequest("POST", "/api/rag/ask");
        badTenantReq.addHeader(SecurityFilter.API_KEY_HEADER, "valid-key");
        badTenantReq.addHeader(SecurityFilter.TENANT_ID_HEADER, "bad tenant;drop table");
        MockHttpServletResponse badTenantRes = new MockHttpServletResponse();
        filter.doFilter(badTenantReq, badTenantRes, new MockFilterChain());
        assertThat(badTenantRes.getStatus()).isEqualTo(400);

        MockHttpServletRequest secondReq = new MockHttpServletRequest("POST", "/api/rag/ask");
        secondReq.addHeader(SecurityFilter.API_KEY_HEADER, "valid-key");
        MockHttpServletResponse rateLimitedRes = new MockHttpServletResponse();
        filter.doFilter(secondReq, rateLimitedRes, new MockFilterChain());
        assertThat(rateLimitedRes.getStatus()).isEqualTo(429);
        assertThat(rateLimitedRes.getHeader("Retry-After")).isEqualTo("60");
    }
}

