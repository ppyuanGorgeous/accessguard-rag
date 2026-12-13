package com.accessguard.permissionsync.sync;

import com.accessguard.events.PermissionChangedEvent;
import com.accessguard.permissionsync.acl.AclRepository;
import com.accessguard.permissionsync.acl.AclResolver;
import com.accessguard.permissionsync.acl.AclSnapshot;
import com.accessguard.permissionsync.acl.DocumentRecord;
import com.accessguard.permissionsync.events.SyncEventPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * IDEMPOTENCY IS THE LOAD-BEARING PROPERTY HERE. The triggering event is
 * never used as data: every sync re-reads the full permission set from the
 * source of truth and writes a complete snapshot onto the chunks. Nothing is
 * incremental, so processing the same event twice - or two events out of
 * order after a rebalance, redelivery or manual DLQ replay - always converges
 * to the current correct state. A revoke replayed after a later grant cannot
 * "resurrect" the revoked access, because the replay writes what the
 * database says NOW, not what the event said then. In an access-control
 * system, a non-idempotent consumer wouldn't just double-count something -
 * it could reinstate revoked permissions, which is a breach, not a bug.
 */
@Service
public class PermissionSyncService {

    static final int MAX_ATTEMPTS = 3;

    private static final Logger log = LoggerFactory.getLogger(PermissionSyncService.class);

    private final AclRepository aclRepository;
    private final AclResolver aclResolver;
    private final ChunkAclUpdater chunkAclUpdater;
    private final SyncEventPublisher eventPublisher;
    private final RetryTemplate retryTemplate = RetryTemplate.builder()
            .maxAttempts(MAX_ATTEMPTS)
            .exponentialBackoff(Duration.ofSeconds(1), 2.0, Duration.ofSeconds(8))
            .build();

    public PermissionSyncService(AclRepository aclRepository,
                                 AclResolver aclResolver,
                                 ChunkAclUpdater chunkAclUpdater,
                                 SyncEventPublisher eventPublisher) {
        this.aclRepository = aclRepository;
        this.aclResolver = aclResolver;
        this.chunkAclUpdater = chunkAclUpdater;
        this.eventPublisher = eventPublisher;
    }

    /** Never throws: success publishes sync.completed, exhausted retries publish to the DLQ. */
    public void sync(PermissionChangedEvent event) {
        try {
            long chunksUpdated = retryTemplate.execute(context -> {
                if (context.getRetryCount() > 0) {
                    log.warn("Retrying permission sync for document {} (attempt {})",
                            event.documentId(), context.getRetryCount() + 1);
                }
                return resyncFromSourceOfTruth(event);
            });
            log.info("Permission sync completed for document {}: {} chunks updated",
                    event.documentId(), chunksUpdated);
            eventPublisher.publishCompleted(event, chunksUpdated);
        } catch (Exception e) {
            String reason = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            // ERROR on purpose: an unsynced ACL means the vector store may
            // serve chunks with stale permissions until replay - this line
            // is a security signal, not noise.
            log.error("Permission sync FAILED for document {} after {} attempts - "
                            + "vector store ACLs may be STALE until DLQ replay. Reason: {}",
                    event.documentId(), MAX_ATTEMPTS, reason, e);
            eventPublisher.publishFailed(event, reason, MAX_ATTEMPTS);
        }
    }

    private long resyncFromSourceOfTruth(PermissionChangedEvent event) {
        // A permission change for a document this database doesn't know is a
        // data-integrity red flag, not a skippable stale event - it goes
        // through the retry/DLQ path so it is never silently dropped.
        DocumentRecord document = aclRepository.findDocument(event.documentId())
                .orElseThrow(() -> new SyncFailureException(
                        "Document %s not found in source of truth".formatted(event.documentId())));
        AclSnapshot snapshot = aclResolver.resolve(
                document.ownerPrincipalId(), aclRepository.findPermissions(event.documentId()));
        return chunkAclUpdater.applySnapshot(event.documentId(), snapshot);
    }
}
