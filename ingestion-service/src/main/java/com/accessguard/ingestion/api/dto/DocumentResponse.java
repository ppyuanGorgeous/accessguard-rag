package com.accessguard.ingestion.api.dto;

import com.accessguard.ingestion.domain.Document;
import com.accessguard.ingestion.domain.DocumentStatus;

import java.time.Instant;
import java.util.UUID;

public record DocumentResponse(
        UUID id,
        UUID tenantId,
        UUID ownerPrincipalId,
        String s3Key,
        String title,
        DocumentStatus status,
        String failureReason,
        Instant createdAt,
        Instant updatedAt) {

    public static DocumentResponse from(Document document) {
        return new DocumentResponse(
                document.getId(),
                document.getTenantId(),
                document.getOwnerPrincipalId(),
                document.getS3Key(),
                document.getTitle(),
                document.getStatus(),
                document.getFailureReason(),
                document.getCreatedAt(),
                document.getUpdatedAt());
    }
}
