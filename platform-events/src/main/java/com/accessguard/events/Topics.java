package com.accessguard.events;

/**
 * Kafka topic names shared by producers and consumers. Each topic is declared
 * as a NewTopic bean by its producing service (brokers run with auto-creation
 * disabled), keyed as specified in the plan doc's topic table.
 */
public final class Topics {

    /** Produced by ingestion-service, consumed by chunking-embedding-service. Key: document id. */
    public static final String DOCUMENT_UPLOADED = "document.uploaded";

    /** Produced by chunking-embedding-service. Key: document id. No consumer yet (future notification service). */
    public static final String DOCUMENT_EMBEDDED = "document.embedded";

    /** Produced by identity-service on grant/revoke, consumed by permission-sync-service. Key: document id. */
    public static final String PERMISSION_CHANGED = "permission.changed";

    /** Produced by permission-sync-service after ACL metadata is rewritten. Key: document id. Audit Service consumes in Week 5. */
    public static final String PERMISSION_SYNC_COMPLETED = "permission.sync.completed";

    /**
     * Produced by permission-sync-service when a sync exhausts its retries.
     * Key: document id. A message here means the vector store may hold STALE
     * ACLs - a security condition, not a routine error. Never ignored:
     * Week 5's Audit Service consumes it and it feeds manual replay tooling.
     */
    public static final String PERMISSION_SYNC_DLQ = "permission.sync.dlq";

    /** Produced by retrieval-service on every query. Key: principal id. Audit Service consumes. */
    public static final String QUERY_AUDIT = "query.audit";

    /**
     * Produced by permission-sync-service's reconciliation job when the
     * vector store's ACL metadata disagrees with Postgres. Key: document id.
     * Audit Service consumes this into a DRIFT_DETECTED row; separately, the
     * reconciliation job also republishes permission.changed (RECONCILED)
     * to trigger the actual fix through the normal sync path.
     */
    public static final String PERMISSION_RECONCILIATION_DRIFT = "permission.reconciliation.drift";

    private Topics() {
    }
}
