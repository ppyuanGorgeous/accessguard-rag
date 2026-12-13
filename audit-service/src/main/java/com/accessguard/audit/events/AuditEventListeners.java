package com.accessguard.audit.events;

import com.accessguard.audit.domain.AuditEventType;
import com.accessguard.audit.service.AuditWriterService;
import com.accessguard.events.PermissionChangedEvent;
import com.accessguard.events.PermissionDriftDetectedEvent;
import com.accessguard.events.PermissionSyncCompletedEvent;
import com.accessguard.events.PermissionSyncFailedEvent;
import com.accessguard.events.QueryAuditEvent;
import com.accessguard.events.Topics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * One class, one listener per topic - each method's job is just "map this
 * event onto an audit_log row" (or, for sync.completed, log-only - see the
 * class-level note below).
 */
@Component
public class AuditEventListeners {

    private static final Logger log = LoggerFactory.getLogger(AuditEventListeners.class);

    private final AuditWriterService auditWriter;

    public AuditEventListeners(AuditWriterService auditWriter) {
        this.auditWriter = auditWriter;
    }

    @KafkaListener(topics = Topics.QUERY_AUDIT)
    public void onQueryAudit(QueryAuditEvent event) {
        auditWriter.write(AuditEventType.QUERY, event.tenantId(), event.principalId(), event);
    }

    /**
     * The full detail of "what changed" (principal, access level, grant vs
     * revoke) lives on permission.changed, not permission.sync.completed
     * (which only confirms a sync finished - see the class-level note
     * below). Answering "every permission change to document Y" needs this
     * topic's detail, so it is consumed here rather than the doc's literal
     * list of permission.sync.completed/failed alone.
     */
    @KafkaListener(topics = Topics.PERMISSION_CHANGED)
    public void onPermissionChanged(PermissionChangedEvent event) {
        auditWriter.write(AuditEventType.PERMISSION_CHANGE, event.tenantId(), event.principalId(), event);
    }

    /**
     * Correlation-only: this event confirms a sync succeeded but carries no
     * detail beyond documentId/tenantId/chunksUpdated - the actual change is
     * already recorded from permission.changed above. Logged, not written as
     * its own audit_log row, to avoid a near-empty duplicate entry.
     */
    @KafkaListener(topics = Topics.PERMISSION_SYNC_COMPLETED)
    public void onPermissionSyncCompleted(PermissionSyncCompletedEvent event) {
        log.info("Permission sync confirmed for document {}: {} chunks updated",
                event.documentId(), event.chunksUpdated());
    }

    @KafkaListener(topics = Topics.PERMISSION_SYNC_DLQ)
    public void onPermissionSyncFailed(PermissionSyncFailedEvent event) {
        // ERROR: a failed sync means the vector store may serve stale ACLs
        // until this is replayed - a security-relevant condition, not noise.
        log.error("Permission sync FAILURE recorded for document {}: {} (after {} attempts)",
                event.trigger().documentId(), event.failureReason(), event.attempts());
        auditWriter.write(AuditEventType.SYNC_FAILURE,
                event.trigger().tenantId(), event.trigger().principalId(), event);
    }

    @KafkaListener(topics = Topics.PERMISSION_RECONCILIATION_DRIFT)
    public void onPermissionDriftDetected(PermissionDriftDetectedEvent event) {
        log.warn("ACL drift detected for document {}: expected allowed={} denied={}, found allowed={} denied={}",
                event.documentId(), event.expectedAllowedPrincipalIds(), event.expectedDeniedPrincipalIds(),
                event.foundAllowedPrincipalIds(), event.foundDeniedPrincipalIds());
        // No single principal owns a drift finding - it's document-level.
        auditWriter.write(AuditEventType.DRIFT_DETECTED, event.tenantId(), null, event);
    }
}
