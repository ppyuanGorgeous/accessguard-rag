package com.accessguard.events;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Published by the reconciliation job when a document's vector-store ACL
 * metadata disagrees with the Postgres source of truth. Carries the actual
 * diff (not just "drift found") so the audit trail records real evidence,
 * not a bare flag.
 */
public record PermissionDriftDetectedEvent(
        UUID documentId,
        UUID tenantId,
        List<String> expectedAllowedPrincipalIds,
        List<String> expectedDeniedPrincipalIds,
        List<String> foundAllowedPrincipalIds,
        List<String> foundDeniedPrincipalIds,
        Instant occurredAt) {
}
