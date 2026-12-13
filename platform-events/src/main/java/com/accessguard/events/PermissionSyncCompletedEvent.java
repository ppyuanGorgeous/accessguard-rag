package com.accessguard.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Confirms the vector store's ACL metadata for a document matches the source
 * of truth as of this sync. chunksUpdated may legitimately be zero: a
 * permission can be granted before a document finishes embedding.
 */
public record PermissionSyncCompletedEvent(
        UUID documentId,
        UUID tenantId,
        long chunksUpdated,
        Instant occurredAt) {
}
