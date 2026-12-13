package com.accessguard.audit.service;

import com.accessguard.audit.domain.AuditEventType;
import com.accessguard.audit.domain.AuditLogEntry;
import com.accessguard.audit.repository.AuditLogRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** The single write path into audit_log: insert-only, never update or delete (see AuditLogRepository). */
@Service
public class AuditWriterService {

    private final AuditLogRepository repository;
    private final ObjectMapper objectMapper;

    public AuditWriterService(AuditLogRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    public void write(AuditEventType eventType, UUID tenantId, UUID principalId, Object event) {
        JsonNode payload = objectMapper.valueToTree(event);
        repository.save(new AuditLogEntry(eventType, tenantId, principalId, payload));
    }
}
