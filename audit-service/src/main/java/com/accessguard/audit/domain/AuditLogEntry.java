package com.accessguard.audit.domain;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

/**
 * Append-only by construction: this class exposes no setters and the
 * repository is never given an update/delete method (backed by a DB-level
 * BEFORE UPDATE/DELETE trigger as a second layer - see V1__audit_log.sql;
 * a REVOKE alone doesn't work here since Postgres table owners bypass ACL
 * checks entirely). payload is schemaless on purpose: each event_type
 * carries a differently-shaped record, and forcing one Java type across all
 * of them would mean a column per event type or a lossy common superset.
 */
@Entity
@Table(name = "audit_log")
public class AuditLogEntry {

    @Id
    @UuidGenerator
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, updatable = false)
    private AuditEventType eventType;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "principal_id", updatable = false)
    private UUID principalId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false)
    private JsonNode payload;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AuditLogEntry() {
        // JPA only
    }

    public AuditLogEntry(AuditEventType eventType, UUID tenantId, UUID principalId, JsonNode payload) {
        this.eventType = eventType;
        this.tenantId = tenantId;
        this.principalId = principalId;
        this.payload = payload;
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public AuditEventType getEventType() {
        return eventType;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getPrincipalId() {
        return principalId;
    }

    public JsonNode getPayload() {
        return payload;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
