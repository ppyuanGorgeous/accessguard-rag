package com.accessguard.permissionsync.reconciliation;

/** Summary of one reconciliation scan, returned to both the scheduler's logs and the manual trigger endpoint. */
public record ReconciliationResult(int documentsChecked, int documentsDrifted) {
}
