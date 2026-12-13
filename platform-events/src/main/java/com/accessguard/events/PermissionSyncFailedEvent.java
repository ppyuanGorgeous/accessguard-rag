package com.accessguard.events;

import java.time.Instant;

/**
 * Dead-letter payload: carries the full triggering event so the sync can be
 * replayed manually, plus enough diagnostics to explain what happened.
 */
public record PermissionSyncFailedEvent(
        PermissionChangedEvent trigger,
        String failureReason,
        int attempts,
        Instant occurredAt) {
}
