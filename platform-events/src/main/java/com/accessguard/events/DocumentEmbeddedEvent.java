package com.accessguard.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Published by chunking-embedding-service once every chunk of a document is
 * embedded and written to the vector store — the moment a document becomes
 * queryable.
 */
public record DocumentEmbeddedEvent(
        UUID documentId,
        UUID tenantId,
        int chunkCount,
        Instant occurredAt) {
}
