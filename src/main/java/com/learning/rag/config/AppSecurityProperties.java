package com.learning.rag.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@ConfigurationProperties(prefix = "app.security")
public class AppSecurityProperties {

    private boolean enabled = true;
    private List<String> apiKeys = new ArrayList<>();
    private Map<String, String> apiKeyTenants = new LinkedHashMap<>();
    private Jwt jwt = new Jwt();
    private RateLimit rateLimit = new RateLimit();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<String> getApiKeys() {
        return apiKeys;
    }

    public void setApiKeys(List<String> apiKeys) {
        this.apiKeys = apiKeys == null
                ? new ArrayList<>()
                : apiKeys.stream()
                        .filter(key -> key != null && !key.isBlank())
                        .map(String::trim)
                        .collect(Collectors.toCollection(ArrayList::new));
    }

    public Map<String, String> getApiKeyTenants() {
        return apiKeyTenants;
    }

    public void setApiKeyTenants(Map<String, String> apiKeyTenants) {
        this.apiKeyTenants = apiKeyTenants == null ? new LinkedHashMap<>() : new LinkedHashMap<>(apiKeyTenants);
    }

    public Jwt getJwt() {
        return jwt;
    }

    public void setJwt(Jwt jwt) {
        this.jwt = jwt == null ? new Jwt() : jwt;
    }

    public RateLimit getRateLimit() {
        return rateLimit;
    }

    public void setRateLimit(RateLimit rateLimit) {
        this.rateLimit = rateLimit == null ? new RateLimit() : rateLimit;
    }

    public static class Jwt {
        private boolean enabled = true;
        private String secret = "";
        private String issuer = "";
        private String audience = "";
        private String tenantClaim = "tenant_id";
        private String rolesClaim = "roles";
        private long clockSkewSeconds = 30L;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getSecret() {
            return secret;
        }

        public void setSecret(String secret) {
            this.secret = secret == null ? "" : secret.trim();
        }

        public String getIssuer() {
            return issuer;
        }

        public void setIssuer(String issuer) {
            this.issuer = issuer == null ? "" : issuer.trim();
        }

        public String getAudience() {
            return audience;
        }

        public void setAudience(String audience) {
            this.audience = audience == null ? "" : audience.trim();
        }

        public String getTenantClaim() {
            return tenantClaim;
        }

        public void setTenantClaim(String tenantClaim) {
            this.tenantClaim = (tenantClaim == null || tenantClaim.isBlank()) ? "tenant_id" : tenantClaim.trim();
        }

        public String getRolesClaim() {
            return rolesClaim;
        }

        public void setRolesClaim(String rolesClaim) {
            this.rolesClaim = (rolesClaim == null || rolesClaim.isBlank()) ? "roles" : rolesClaim.trim();
        }

        public long getClockSkewSeconds() {
            return clockSkewSeconds;
        }

        public void setClockSkewSeconds(long clockSkewSeconds) {
            this.clockSkewSeconds = Math.max(0L, clockSkewSeconds);
        }
    }

    public static class RateLimit {
        private boolean enabled = true;
        private int requestsPerMinute = 60;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getRequestsPerMinute() {
            return requestsPerMinute;
        }

        public void setRequestsPerMinute(int requestsPerMinute) {
            this.requestsPerMinute = requestsPerMinute;
        }
    }
}

