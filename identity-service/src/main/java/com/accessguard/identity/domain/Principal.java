package com.accessguard.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.UuidGenerator;

import java.util.UUID;

/**
 * A user or a group, unified in one table per the plan doc. The tenant is held
 * as a plain id rather than a JPA association: every access path is already
 * scoped by tenant id, and nothing in this service navigates from a principal
 * back to tenant attributes.
 */
@Entity
@Table(name = "principals")
public class Principal {

    @Id
    @UuidGenerator
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private PrincipalType type;

    @Column(name = "external_id", nullable = false)
    private String externalId;

    @Column(name = "display_name", nullable = false)
    private String displayName;

    protected Principal() {
        // JPA only
    }

    public Principal(UUID tenantId, PrincipalType type, String externalId, String displayName) {
        this.tenantId = tenantId;
        this.type = type;
        this.externalId = externalId;
        this.displayName = displayName;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public PrincipalType getType() {
        return type;
    }

    public String getExternalId() {
        return externalId;
    }

    public String getDisplayName() {
        return displayName;
    }
}
