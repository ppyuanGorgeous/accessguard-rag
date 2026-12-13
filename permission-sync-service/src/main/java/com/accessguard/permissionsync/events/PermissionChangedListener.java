package com.accessguard.permissionsync.events;

import com.accessguard.events.PermissionChangedEvent;
import com.accessguard.events.Topics;
import com.accessguard.permissionsync.sync.PermissionSyncService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class PermissionChangedListener {

    private static final Logger log = LoggerFactory.getLogger(PermissionChangedListener.class);

    private final PermissionSyncService syncService;

    public PermissionChangedListener(PermissionSyncService syncService) {
        this.syncService = syncService;
    }

    @KafkaListener(topics = Topics.PERMISSION_CHANGED)
    public void onPermissionChanged(PermissionChangedEvent event) {
        log.info("Received {} {} {} for document {} principal {}",
                Topics.PERMISSION_CHANGED, event.changeType(), event.accessLevel(),
                event.documentId(), event.principalId());
        syncService.sync(event);
    }
}
