package com.accessguard.permissionsync.reconciliation;

import com.accessguard.events.PermissionChangeType;
import com.accessguard.events.PermissionChangedEvent;
import com.accessguard.events.PermissionDriftDetectedEvent;
import com.accessguard.events.Topics;
import com.accessguard.permissionsync.acl.AclRepository;
import com.accessguard.permissionsync.acl.AclResolver;
import com.accessguard.permissionsync.acl.AclSnapshot;
import com.accessguard.permissionsync.acl.DocumentRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Belt-and-suspenders check on top of the Kafka-driven sync path: Kafka
 * guarantees delivery, not correctness of this service's own consumer logic,
 * so a periodic full scan catches drift Kafka delivery alone can't (a missed
 * event, a bug in a past sync, a manual data change). Never writes to
 * OpenSearch directly - a drifted document is corrected only by republishing
 * permission.changed and letting PermissionSyncService's existing, idempotent
 * resync path run, so there remains exactly one writer of ACL metadata onto
 * chunks.
 */
@Service
public class ReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(ReconciliationService.class);

    private final VectorStoreAclScanner scanner;
    private final AclRepository aclRepository;
    private final AclResolver aclResolver;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    public ReconciliationService(VectorStoreAclScanner scanner,
                                  AclRepository aclRepository,
                                  AclResolver aclResolver,
                                  KafkaTemplate<String, Object> kafkaTemplate) {
        this.scanner = scanner;
        this.aclRepository = aclRepository;
        this.aclResolver = aclResolver;
        this.kafkaTemplate = kafkaTemplate;
    }

    public ReconciliationResult reconcile() {
        List<VectorStoreAclSnapshot> found = scanner.scan();
        long drifted = found.stream().filter(this::checkDocument).count();
        log.info("Reconciliation scan complete: {} documents checked, {} drifted", found.size(), drifted);
        return new ReconciliationResult(found.size(), (int) drifted);
    }

    /** @return true if drift was found (and a correction was triggered) for this document. */
    private boolean checkDocument(VectorStoreAclSnapshot found) {
        Optional<DocumentRecord> document = aclRepository.findDocument(found.documentId());
        if (document.isEmpty()) {
            // The vector store still holds chunks for a document Postgres no
            // longer knows about - a real inconsistency, but not an ACL drift
            // this job can correct (there is no source-of-truth ACL to
            // resync to). Surfaced via logs; cleanup is a separate concern.
            log.warn("Document {} has chunks in the vector store but no source-of-truth record - skipping",
                    found.documentId());
            return false;
        }

        DocumentRecord record = document.get();
        AclSnapshot expected = aclResolver.resolve(
                record.ownerPrincipalId(), aclRepository.findPermissions(found.documentId()));

        Set<String> expectedAllowed = new HashSet<>(expected.allowedPrincipalIds());
        Set<String> expectedDenied = new HashSet<>(expected.deniedPrincipalIds());
        Set<String> foundAllowed = new HashSet<>(found.allowedPrincipalIds());
        Set<String> foundDenied = new HashSet<>(found.deniedPrincipalIds());

        if (expectedAllowed.equals(foundAllowed) && expectedDenied.equals(foundDenied)) {
            return false;
        }

        log.warn("ACL drift detected for document {}: expected allowed={} denied={}, found allowed={} denied={}",
                found.documentId(), expectedAllowed, expectedDenied, foundAllowed, foundDenied);

        kafkaTemplate.send(Topics.PERMISSION_RECONCILIATION_DRIFT, found.documentId().toString(),
                new PermissionDriftDetectedEvent(
                        found.documentId(), record.tenantId(),
                        expected.allowedPrincipalIds(), expected.deniedPrincipalIds(),
                        found.allowedPrincipalIds(), found.deniedPrincipalIds(),
                        Instant.now()));

        // A pure trigger, not data: principalId/accessLevel don't describe a
        // single grant here, so they're left null (the same convention
        // DRIFT_DETECTED audit rows use) - changeType=RECONCILED is the real
        // signal, and PermissionSyncService recomputes the full snapshot from
        // Postgres regardless of these fields.
        kafkaTemplate.send(Topics.PERMISSION_CHANGED, found.documentId().toString(),
                new PermissionChangedEvent(
                        found.documentId(), record.tenantId(), null, null,
                        PermissionChangeType.RECONCILED, Instant.now()));
        return true;
    }
}
