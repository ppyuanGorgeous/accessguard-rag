package com.accessguard.audit.service;

import com.accessguard.audit.domain.AuditEventType;
import com.accessguard.audit.domain.AuditLogEntry;
import com.accessguard.audit.repository.AuditLogRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
public class AuditQueryService {

    private final AuditLogRepository repository;

    public AuditQueryService(AuditLogRepository repository) {
        this.repository = repository;
    }

    /** "Show me every query principal X made." */
    public Page<AuditLogEntry> queriesByPrincipal(UUID tenantId, UUID principalId, Pageable pageable) {
        return repository.findByTenantIdAndEventTypeAndPrincipalIdOrderByCreatedAtDesc(
                tenantId, AuditEventType.QUERY, principalId, pageable);
    }

    /**
     * "Show me every permission change to document Y" - includes
     * DRIFT_DETECTED alongside PERMISSION_CHANGE, since a reconciliation fix
     * is itself a change in that document's effective permissions history.
     */
    public Page<AuditLogEntry> permissionHistoryByDocument(UUID tenantId, UUID documentId, Pageable pageable) {
        return repository.findByTenantAndDocumentId(
                tenantId,
                List.of(AuditEventType.PERMISSION_CHANGE.name(), AuditEventType.DRIFT_DETECTED.name()),
                documentId.toString(),
                pageable);
    }
}
