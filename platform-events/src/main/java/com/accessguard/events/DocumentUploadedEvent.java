package com.accessguard.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Published by ingestion-service after a document is stored in S3 and its
 * metadata row committed. Carries everything the chunking pipeline needs so
 * the consumer never has to read the producer's tables.
 *
 * @param contentType derived from the validated file extension, not from the
 *                    client-supplied multipart header
 */
public record DocumentUploadedEvent(
        UUID documentId,
        UUID tenantId,
        UUID ownerPrincipalId,
        String s3Key,
        String title,
        String contentType,
        Instant occurredAt) {
}
