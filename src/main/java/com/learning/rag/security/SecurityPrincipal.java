package com.learning.rag.security;

import java.util.Set;
import java.util.stream.Collectors;

public record SecurityPrincipal(
        String subject,
        String tenantId,
        Set<Role> roles,
        String authType,
        boolean tenantLocked
) {
    public boolean hasAnyRole(Set<Role> requiredRoles) {
        if (requiredRoles == null || requiredRoles.isEmpty()) {
            return true;
        }
        if (roles == null || roles.isEmpty()) {
            return false;
        }
        return roles.stream().anyMatch(requiredRoles::contains);
    }

    public String rolesCsv() {
        if (roles == null || roles.isEmpty()) {
            return "";
        }
        return roles.stream()
                .map(Enum::name)
                .sorted()
                .collect(Collectors.joining(","));
    }
}

