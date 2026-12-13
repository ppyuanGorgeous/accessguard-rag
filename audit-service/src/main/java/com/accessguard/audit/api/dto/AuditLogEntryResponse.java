package com.accessguard.audit.api.dto;

import com.accessguard.audit.domain.AuditEventType;
import com.accessguard.audit.domain.AuditLogEntry;
import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.UUID;

public record AuditLogEntryResponse(
        UUID id,
        AuditEventType eventType,
        UUID tenantId,
        UUID principalId,
        JsonNode payload,
        Instant createdAt) {

    public static AuditLogEntryResponse from(AuditLogEntry entry) {
        return new AuditLogEntryResponse(
                entry.getId(), entry.getEventType(), entry.getTenantId(),
                entry.getPrincipalId(), entry.getPayload(), entry.getCreatedAt());
    }
}
