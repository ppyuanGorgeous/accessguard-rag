package com.accessguard.events;

import java.time.Instant;
import java.util.UUID;

/**
 * Published by identity-service on every grant and revoke, keyed by document
 * id so all changes to one document are consumed in order.
 *
 * This event is a TRIGGER, not the data: the Permission Sync Service
 * re-reads the full permission set from the source of truth and writes a
 * complete snapshot, so replaying or reordering these events always
 * converges to the current correct state. The payload fields exist for
 * logging, auditing and DLQ diagnostics.
 */
public record PermissionChangedEvent(
        UUID documentId,
        UUID tenantId,
        UUID principalId,
        AccessLevel accessLevel,
        PermissionChangeType changeType,
        Instant occurredAt) {
}
