package com.accessguard.identity.domain;

import com.accessguard.events.AccessLevel;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.UuidGenerator;

import java.time.Instant;
import java.util.UUID;

/**
 * One row per (document, principal): the unique constraint makes grants an
 * upsert, so a principal's access level is replaced, never duplicated.
 * AccessLevel is shared with the event contract on purpose - it is the same
 * concept in storage and on the wire.
 */
@Entity
@Table(name = "document_permissions")
public class DocumentPermission {

    @Id
    @UuidGenerator
    private UUID id;

    @Column(name = "document_id", nullable = false, updatable = false)
    private UUID documentId;

    @Column(name = "principal_id", nullable = false, updatable = false)
    private UUID principalId;

    @Enumerated(EnumType.STRING)
    @Column(name = "access_level", nullable = false)
    private AccessLevel accessLevel;

    @Column(name = "granted_at", nullable = false)
    private Instant grantedAt;

    protected DocumentPermission() {
        // JPA only
    }

    public DocumentPermission(UUID documentId, UUID principalId, AccessLevel accessLevel) {
        this.documentId = documentId;
        this.principalId = principalId;
        this.accessLevel = accessLevel;
        this.grantedAt = Instant.now();
    }

    /** Upsert path: replacing the level is a fresh grant, so the timestamp moves. */
    public void changeAccessLevel(AccessLevel newLevel) {
        this.accessLevel = newLevel;
        this.grantedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getDocumentId() {
        return documentId;
    }

    public UUID getPrincipalId() {
        return principalId;
    }

    public AccessLevel getAccessLevel() {
        return accessLevel;
    }

    public Instant getGrantedAt() {
        return grantedAt;
    }
}
