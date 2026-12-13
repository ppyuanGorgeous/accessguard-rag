package com.accessguard.audit.service;

import com.accessguard.audit.domain.AuditEventType;
import com.accessguard.audit.domain.AuditLogEntry;
import com.accessguard.audit.repository.AuditLogRepository;
import com.accessguard.events.PermissionChangedEvent;
import com.accessguard.events.PermissionSyncFailedEvent;
import com.accessguard.events.Topics;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.UUID;

/**
 * Manual recovery path for permission.sync.dlq entries: reconstructs the
 * original PermissionChangedEvent trigger stored in a SYNC_FAILURE row's
 * payload and republishes it to permission.changed. Safe to call more than
 * once for the same failure - PermissionSyncService always re-reads the
 * current state from Postgres rather than replaying stale data, so a
 * duplicate replay just re-syncs the (possibly already-corrected) present
 * state instead of resurrecting anything.
 */
@Service
public class DlqReplayService {

    private static final Logger log = LoggerFactory.getLogger(DlqReplayService.class);

    private final AuditLogRepository repository;
    private final AuditWriterService auditWriter;
    private final ObjectMapper objectMapper;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    public DlqReplayService(AuditLogRepository repository,
                             AuditWriterService auditWriter,
                             ObjectMapper objectMapper,
                             KafkaTemplate<String, Object> kafkaTemplate) {
        this.repository = repository;
        this.auditWriter = auditWriter;
        this.objectMapper = objectMapper;
        this.kafkaTemplate = kafkaTemplate;
    }

    /** "Show me every sync failure recorded for this tenant" - the list an operator picks a replay target from. */
    public Page<AuditLogEntry> listSyncFailures(UUID tenantId, Pageable pageable) {
        return repository.findByTenantIdAndEventTypeOrderByCreatedAtDesc(tenantId, AuditEventType.SYNC_FAILURE, pageable);
    }

    public void replay(UUID tenantId, UUID auditLogId) {
        AuditLogEntry entry = repository.findByIdAndTenantIdAndEventType(auditLogId, tenantId, AuditEventType.SYNC_FAILURE)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "No sync failure with id %s found for tenant %s".formatted(auditLogId, tenantId)));

        PermissionSyncFailedEvent failure;
        try {
            failure = objectMapper.treeToValue(entry.getPayload(), PermissionSyncFailedEvent.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(
                    "Stored SYNC_FAILURE payload for %s is not a valid PermissionSyncFailedEvent".formatted(auditLogId), e);
        }
        PermissionChangedEvent trigger = failure.trigger();

        log.warn("Replaying DLQ entry {} for document {}: republishing permission.changed", auditLogId, trigger.documentId());
        kafkaTemplate.send(Topics.PERMISSION_CHANGED, trigger.documentId().toString(), trigger);

        auditWriter.write(AuditEventType.SYNC_REPLAYED, trigger.tenantId(), trigger.principalId(),
                new SyncReplayedEvent(auditLogId, trigger, Instant.now()));
    }
}
