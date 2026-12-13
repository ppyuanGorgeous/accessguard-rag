package com.accessguard.audit.service;

import com.accessguard.events.PermissionChangedEvent;

import java.time.Instant;
import java.util.UUID;

/**
 * Not a Kafka contract - never published, only written directly into this
 * service's own audit_log as the SYNC_REPLAYED payload. Records which stored
 * failure a manual replay resolved and what was republished.
 */
public record SyncReplayedEvent(
        UUID sourceAuditLogId,
        PermissionChangedEvent republishedTrigger,
        Instant occurredAt) {
}
