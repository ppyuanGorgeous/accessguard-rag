package com.accessguard.events;

public enum PermissionChangeType {
    GRANTED,
    REVOKED,

    /**
     * The reconciliation job found the vector store's ACL metadata drifted
     * from Postgres and republished this as a pure trigger to re-sync -
     * nothing was actually granted or revoked. Kept distinct from GRANTED so
     * the audit trail never implies a grant that didn't happen.
     */
    RECONCILED
}
