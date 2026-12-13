package com.accessguard.permissionsync.api;

import com.accessguard.permissionsync.reconciliation.ReconciliationResult;
import com.accessguard.permissionsync.reconciliation.ReconciliationService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reconciliation")
class ReconciliationController {

    private final ReconciliationService reconciliationService;

    ReconciliationController(ReconciliationService reconciliationService) {
        this.reconciliationService = reconciliationService;
    }

    /**
     * Runs synchronously on the request thread: an operator-triggered
     * "run now" is expected to be an occasional manual action, not a hot
     * path, so a blocking call is the right amount of machinery. The scan
     * result is returned directly since there is no async step to wait on.
     */
    @PostMapping("/trigger")
    ReconciliationResult trigger() {
        return reconciliationService.reconcile();
    }
}
