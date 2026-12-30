package com.learning.rag.audit;

import com.learning.rag.dto.AuditEvent;
import com.learning.rag.repository.AuditLogRepository;
import com.learning.rag.security.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    private final AuditLogRepository repository;

    public AuditService(AuditLogRepository repository) {
        this.repository = repository;
    }

    public void record(
            String tenantId,
            String actor,
            String roles,
            String action,
            String method,
            String path,
            String resource,
            int status,
            String outcome,
            String ipAddress,
            String details) {
        AuditEvent event = new AuditEvent(
                null,
                truncate(tenantId == null || tenantId.isBlank() ? TenantContext.DEFAULT_TENANT : tenantId, 64),
                truncate(actor == null || actor.isBlank() ? "anonymous" : actor, 160),
                truncate(roles == null ? "" : roles, 120),
                truncate(action, 64),
                truncate(method, 10),
                truncate(path, 255),
                truncate(resource, 200),
                status,
                truncate(outcome, 32),
                truncate(ipAddress, 64),
                truncate(details, 500),
                Instant.now()
        );

        try {
            repository.save(event);
            log.info("AUDIT tenant={} actor={} roles={} action={} method={} path={} status={} outcome={}",
                    event.tenantId(), event.actor(), event.roles(), event.action(),
                    event.method(), event.path(), event.status(), event.outcome());
        } catch (RuntimeException ex) {
            log.warn("Failed to persist audit event action={} path={}: {}", action, path, ex.getMessage());
        }
    }

    public List<AuditEvent> listRecentForCurrentTenant(int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 500));
        return repository.findRecentByTenant(TenantContext.getTenantId(), safeLimit);
    }

    private String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}

