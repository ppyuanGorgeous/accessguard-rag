package com.accessguard.ingestion.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

/**
 * The id is assigned by the service (not a generator) because it is embedded
 * in the S3 key, which must be built before anything is persisted.
 * Status transitions past UPLOADED are written by chunking-embedding-service
 * as the pipeline progresses.
 */
@Entity
@Table(name = "documents")
public class Document {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(name = "owner_principal_id", nullable = false, updatable = false)
    private UUID ownerPrincipalId;

    @Column(name = "s3_key", nullable = false, updatable = false)
    private String s3Key;

    @Column(nullable = false)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DocumentStatus status;

    @Column(name = "failure_reason")
    private String failureReason;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Document() {
        // JPA only
    }

    public Document(UUID id, UUID tenantId, UUID ownerPrincipalId, String s3Key, String title) {
        this.id = id;
        this.tenantId = tenantId;
        this.ownerPrincipalId = ownerPrincipalId;
        this.s3Key = s3Key;
        this.title = title;
        this.status = DocumentStatus.UPLOADED;
    }

    public UUID getId() {
        return id;
    }

    public UUID getTenantId() {
        return tenantId;
    }

    public UUID getOwnerPrincipalId() {
        return ownerPrincipalId;
    }

    public String getS3Key() {
        return s3Key;
    }

    public String getTitle() {
        return title;
    }

    public DocumentStatus getStatus() {
        return status;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
