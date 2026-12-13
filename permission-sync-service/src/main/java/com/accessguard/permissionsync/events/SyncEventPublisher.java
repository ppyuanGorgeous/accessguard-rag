package com.accessguard.permissionsync.events;

import com.accessguard.events.PermissionChangedEvent;
import com.accessguard.events.PermissionSyncCompletedEvent;
import com.accessguard.events.PermissionSyncFailedEvent;
import com.accessguard.events.Topics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;

@Component
public class SyncEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(SyncEventPublisher.class);

    private final KafkaTemplate<String, Object> kafkaTemplate;

    public SyncEventPublisher(KafkaTemplate<String, Object> kafkaTemplate) {
        this.kafkaTemplate = kafkaTemplate;
    }

    public void publishCompleted(PermissionChangedEvent trigger, long chunksUpdated) {
        PermissionSyncCompletedEvent event = new PermissionSyncCompletedEvent(
                trigger.documentId(), trigger.tenantId(), chunksUpdated, Instant.now());
        kafkaTemplate.send(Topics.PERMISSION_SYNC_COMPLETED, trigger.documentId().toString(), event)
                .whenComplete((result, failure) -> {
                    if (failure != null) {
                        log.error("Failed to publish {} for document {}",
                                Topics.PERMISSION_SYNC_COMPLETED, trigger.documentId(), failure);
                    }
                });
    }

    public void publishFailed(PermissionChangedEvent trigger, String reason, int attempts) {
        PermissionSyncFailedEvent event = new PermissionSyncFailedEvent(
                trigger, reason, attempts, Instant.now());
        kafkaTemplate.send(Topics.PERMISSION_SYNC_DLQ, trigger.documentId().toString(), event)
                .whenComplete((result, failure) -> {
                    if (failure != null) {
                        // Worst case for this service: the sync failed AND the
                        // failure record could not be parked for replay.
                        log.error("Failed to publish {} for document {} - sync failure is NOT parked for replay",
                                Topics.PERMISSION_SYNC_DLQ, trigger.documentId(), failure);
                    }
                });
    }
}
