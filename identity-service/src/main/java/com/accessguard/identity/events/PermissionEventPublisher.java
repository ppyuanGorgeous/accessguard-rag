package com.accessguard.identity.events;

import com.accessguard.events.AccessLevel;
import com.accessguard.events.PermissionChangeType;
import com.accessguard.events.PermissionChangedEvent;
import com.accessguard.events.Topics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

@Component
public class PermissionEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(PermissionEventPublisher.class);

    private final KafkaTemplate<String, Object> kafkaTemplate;

    public PermissionEventPublisher(KafkaTemplate<String, Object> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    public void publishPermissionChanged(UUID documentId, UUID tenantId, UUID principalId,
                                         AccessLevel accessLevel, PermissionChangeType changeType) {
        PermissionChangedEvent event = new PermissionChangedEvent(
                documentId, tenantId, principalId, accessLevel, changeType, Instant.now());
        kafkaTemplate.send(Topics.PERMISSION_CHANGED, documentId.toString(), event)
                .whenComplete((result, failure) -> {
                    if (failure != null) {
                        // A lost trigger means the vector store keeps stale ACLs
                        // until the next change or the Week 5 reconciliation job -
                        // security-relevant, hence ERROR.
                        log.error("Failed to publish {} for document {} principal {}",
                                Topics.PERMISSION_CHANGED, documentId, principalId, failure);
                    } else {
                        log.info("Published {} {} {} for document {} principal {}",
                                Topics.PERMISSION_CHANGED, changeType, accessLevel, documentId, principalId);
                    }
                });
    }
}
