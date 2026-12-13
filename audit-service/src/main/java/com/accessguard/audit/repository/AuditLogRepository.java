package com.accessguard.audit.repository;

import com.accessguard.audit.domain.AuditEventType;
import com.accessguard.audit.domain.AuditLogEntry;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Deliberately extends the bare {@link Repository} marker, not
 * JpaRepository: only save() and the two read queries below are exposed, so
 * there is no update()/delete() to accidentally call. This is layered on top
 * of the DB-level REVOKE in V1__audit_log.sql, not a substitute for it.
 */
public interface AuditLogRepository extends Repository<AuditLogEntry, UUID> {

    AuditLogEntry save(AuditLogEntry entry);

    Page<AuditLogEntry> findByTenantIdAndEventTypeAndPrincipalIdOrderByCreatedAtDesc(
            UUID tenantId, AuditEventType eventType, UUID principalId, Pageable pageable);

    /** Backs the DLQ replay listing endpoint - every recorded sync failure for a tenant, newest first. */
    Page<AuditLogEntry> findByTenantIdAndEventTypeOrderByCreatedAtDesc(
            UUID tenantId, AuditEventType eventType, Pageable pageable);

    /**
     * Tenant- and event-type-scoped lookup for a single row, used by DLQ
     * replay: scoping by tenantId prevents a caller from replaying another
     * tenant's failure by guessing an id, and scoping by eventType rejects
     * attempts to "replay" a row that was never a SYNC_FAILURE in the first
     * place (e.g. a QUERY row, whose payload isn't a PermissionSyncFailedEvent).
     */
    Optional<AuditLogEntry> findByIdAndTenantIdAndEventType(UUID id, UUID tenantId, AuditEventType eventType);

    /**
     * document_id has no dedicated column (schema matches the plan doc's
     * table); it lives inside the JSONB payload, so a Spring Data derived
     * method name can't reach it - method-name derivation only walks real
     * entity attributes, not JSON contents. Uses the functional index on
     * (payload ->> 'documentId') from V1__audit_log.sql.
     *
     * Table name is schema-qualified (audit.audit_log): Hibernate's
     * default_schema config only rewrites JPQL/entity-mapped queries, not a
     * hand-written native SQL string - that goes to the driver verbatim and
     * resolves against the connection's search_path (public), not audit.
     */
    @Query(value = """
                SELECT * FROM audit.audit_log
                WHERE tenant_id = :tenantId
                  AND event_type IN (:eventTypes)
                  AND payload ->> 'documentId' = :documentId
                ORDER BY created_at DESC
                """,
            countQuery = """
                SELECT count(*) FROM audit.audit_log
                WHERE tenant_id = :tenantId
                  AND event_type IN (:eventTypes)
                  AND payload ->> 'documentId' = :documentId
                """,
            nativeQuery = true)
    Page<AuditLogEntry> findByTenantAndDocumentId(
            @Param("tenantId") UUID tenantId,
            @Param("eventTypes") List<String> eventTypes,
            @Param("documentId") String documentId,
            Pageable pageable);
}
