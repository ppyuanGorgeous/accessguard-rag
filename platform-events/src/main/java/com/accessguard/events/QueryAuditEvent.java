package com.accessguard.events;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Published by retrieval-service on every query: who asked, exactly what
 * filter was applied (the resolved principal set, not just the caller's own
 * id), which documents were actually retrieved, and a summary of what came
 * back. This is the record a security review points to as proof retrieval
 * was permission-filtered, not just answered. Full storage/query API is
 * Week 5's Audit Service; this service only publishes.
 */
public record QueryAuditEvent(
        UUID principalId,
        UUID tenantId,
        List<UUID> resolvedPrincipalSet,
        String question,
        List<UUID> retrievedDocumentIds,
        boolean answered,
        Instant occurredAt) {
}
