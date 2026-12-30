package com.learning.rag.repository;

import com.learning.rag.dto.AuditEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

public class InMemoryAuditLogRepository implements AuditLogRepository {

    private final List<AuditEvent> events = Collections.synchronizedList(new ArrayList<>());
    private final AtomicLong seq = new AtomicLong(1);

    @Override
    public void ensureSchema() {
        // No-op in memory
    }

    @Override
    public void save(AuditEvent event) {
        events.add(new AuditEvent(
                seq.getAndIncrement(),
                event.tenantId(),
                event.actor(),
                event.roles(),
                event.action(),
                event.method(),
                event.path(),
                event.resource(),
                event.status(),
                event.outcome(),
                event.ipAddress(),
                event.details(),
                event.createdAt()
        ));
    }

    @Override
    public List<AuditEvent> findRecentByTenant(String tenantId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 500));
        synchronized (events) {
            return events.stream()
                    .filter(e -> e.tenantId().equals(tenantId))
                    .sorted(Comparator.comparing(AuditEvent::id).reversed())
                    .limit(safeLimit)
                    .toList();
        }
    }

    public List<AuditEvent> allEvents() {
        synchronized (events) {
            return List.copyOf(events);
        }
    }
}

