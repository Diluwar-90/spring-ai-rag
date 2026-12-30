package com.learning.rag.controller;

import com.learning.rag.audit.AuditService;
import com.learning.rag.dto.AuditEvent;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/audit-logs")
public class AuditLogController {

    private final AuditService auditService;

    public AuditLogController(AuditService auditService) {
        this.auditService = auditService;
    }

    @GetMapping
    public List<AuditEvent> getRecentAuditLogs(
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        return auditService.listRecentForCurrentTenant(limit);
    }
}
