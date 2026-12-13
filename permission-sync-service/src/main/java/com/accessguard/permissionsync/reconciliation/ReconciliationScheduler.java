package com.accessguard.permissionsync.reconciliation;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Default interval is 15 minutes (accessguard.reconciliation.interval-ms) -
 * frequent enough to bound the vector store's staleness window after a
 * missed or failed sync, infrequent enough that a full index scan doesn't
 * become routine load on OpenSearch. fixedDelay (not fixedRate): the next
 * scan starts N ms after the previous one FINISHES, so a slow scan can never
 * overlap with itself.
 */
@Component
public class ReconciliationScheduler {

    private final ReconciliationService reconciliationService;

    public ReconciliationScheduler(ReconciliationService reconciliationService) {
        this.reconciliationService = reconciliationService;
    }

    @Scheduled(fixedDelayString = "${accessguard.reconciliation.interval-ms:900000}")
    public void run() {
        reconciliationService.reconcile();
    }
}
