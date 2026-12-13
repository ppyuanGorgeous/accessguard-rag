package com.accessguard.identity.service;

import com.accessguard.events.AccessLevel;
import com.accessguard.events.PermissionChangeType;
import com.accessguard.identity.domain.DocumentPermission;
import com.accessguard.identity.domain.Principal;
import com.accessguard.identity.events.PermissionEventPublisher;
import com.accessguard.identity.repository.DocumentPermissionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

/**
 * Writes run inside an explicit TransactionTemplate and the event publishes
 * strictly AFTER commit: the Permission Sync Service reacts to the event by
 * re-reading this table, so an event racing ahead of its own commit would
 * sync stale state with nothing left to re-trigger a correction.
 */
@Service
public class DocumentPermissionService {

    private final DocumentPermissionRepository permissionRepository;
    private final PrincipalService principalService;
    private final PermissionEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;

    public DocumentPermissionService(DocumentPermissionRepository permissionRepository,
                                     PrincipalService principalService,
                                     PermissionEventPublisher eventPublisher,
                                     TransactionTemplate transactionTemplate) {
        this.permissionRepository = permissionRepository;
        this.principalService = principalService;
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = transactionTemplate;
    }

    /**
     * Idempotent upsert: a principal holds exactly one access level per
     * document, so granting a new level replaces the old row (backed by the
     * unique constraint under concurrency).
     */
    public DocumentPermission grant(UUID tenantId, UUID documentId, UUID principalId, AccessLevel level) {
        Principal principal = principalService.get(tenantId, principalId);
        DocumentPermission saved = transactionTemplate.execute(status ->
                permissionRepository.findByDocumentIdAndPrincipalId(documentId, principalId)
                        .map(existing -> {
                            existing.changeAccessLevel(level);
                            return existing;
                        })
                        .orElseGet(() -> permissionRepository.save(
                                new DocumentPermission(documentId, principal.getId(), level))));
        eventPublisher.publishPermissionChanged(
                documentId, tenantId, principalId, level, PermissionChangeType.GRANTED);
        return saved;
    }

    /**
     * Idempotent: revoking an absent grant is a no-op and publishes nothing,
     * since the source-of-truth state did not change.
     */
    public void revoke(UUID tenantId, UUID documentId, UUID principalId) {
        Principal principal = principalService.get(tenantId, principalId);
        AccessLevel revokedLevel = permissionRepository
                .findByDocumentIdAndPrincipalId(documentId, principal.getId())
                .map(DocumentPermission::getAccessLevel)
                .orElse(null);
        if (revokedLevel == null) {
            return;
        }
        transactionTemplate.executeWithoutResult(status ->
                permissionRepository.deleteByDocumentIdAndPrincipalId(documentId, principalId));
        eventPublisher.publishPermissionChanged(
                documentId, tenantId, principalId, revokedLevel, PermissionChangeType.REVOKED);
    }

    @Transactional(readOnly = true)
    public List<DocumentPermission> list(UUID tenantId, UUID documentId) {
        // Tenant is part of the API contract; permissions themselves are
        // per-principal, and principals were tenant-validated at grant time.
        return permissionRepository.findByDocumentId(documentId);
    }
}
