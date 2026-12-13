package com.accessguard.audit.domain;

public enum AuditEventType {
    QUERY,
    PERMISSION_CHANGE,
    SYNC_FAILURE,
    /** Addition beyond the plan doc's enum: the reconciliation job's own findings are a security signal. */
    DRIFT_DETECTED,
    /** Addition beyond the plan doc's enum: a manual DLQ replay is itself an access-affecting admin action. */
    SYNC_REPLAYED
}
