package com.learning.rag.security;

public final class SecurityContext {

    private static final ThreadLocal<SecurityPrincipal> CURRENT_PRINCIPAL = new ThreadLocal<>();

    private SecurityContext() {
    }

    public static void setPrincipal(SecurityPrincipal principal) {
        CURRENT_PRINCIPAL.set(principal);
    }

    public static SecurityPrincipal getPrincipal() {
        return CURRENT_PRINCIPAL.get();
    }

    public static void clear() {
        CURRENT_PRINCIPAL.remove();
    }
}

