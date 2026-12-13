package com.accessguard.permissionsync.reconciliation;

import com.accessguard.events.PermissionChangeType;
import com.accessguard.events.PermissionChangedEvent;
import com.accessguard.events.PermissionDriftDetectedEvent;
import com.accessguard.events.Topics;
import com.accessguard.permissionsync.TestcontainersConfiguration;
import com.accessguard.permissionsync.sync.SyncTestSupport;
import org.apache.kafka.clients.consumer.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class ReconciliationIntegrationTest extends SyncTestSupport {

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void manuallyCorruptedAclIsDetectedAndCorrectedByReconciliation() throws Exception {
        UUID tenantId = seedTenant();
        UUID owner = seedPrincipal(tenantId, "USER");
        UUID documentId = seedDocument(tenantId, owner);
        seedChunks(documentId, tenantId, owner, 2);

        // A drift a Kafka replay could never explain: the vector store now
        // grants a principal Postgres never heard of, written directly and
        // bypassing ChunkAclUpdater/the sync path entirely.
        UUID phantomPrincipal = UUID.randomUUID();
        corruptChunkAcls(documentId, List.of(owner.toString(), phantomPrincipal.toString()), List.of());

        try (Consumer<String, PermissionDriftDetectedEvent> driftConsumer =
                     newConsumer(PermissionDriftDetectedEvent.class, Topics.PERMISSION_RECONCILIATION_DRIFT);
             Consumer<String, PermissionChangedEvent> changedConsumer =
                     newConsumer(PermissionChangedEvent.class, Topics.PERMISSION_CHANGED)) {

            ResponseEntity<ReconciliationResult> response = restTemplate.postForEntity(
                    "/api/reconciliation/trigger", null, ReconciliationResult.class);
            assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
            assertThat(response.getBody().documentsDrifted()).isGreaterThanOrEqualTo(1);

            PermissionDriftDetectedEvent drift = awaitEvent(driftConsumer,
                    e -> documentId.equals(e.documentId()), Duration.ofSeconds(30));
            assertThat(drift.tenantId()).isEqualTo(tenantId);
            assertThat(drift.expectedAllowedPrincipalIds()).containsExactly(owner.toString());
            assertThat(drift.foundAllowedPrincipalIds())
                    .containsExactlyInAnyOrder(owner.toString(), phantomPrincipal.toString());

            PermissionChangedEvent trigger = awaitEvent(changedConsumer,
                    e -> documentId.equals(e.documentId()) && e.changeType() == PermissionChangeType.RECONCILED,
                    Duration.ofSeconds(30));
            // A pure resync trigger - no single grant/principal to attribute it to.
            assertThat(trigger.principalId()).isNull();
        }

        // The republished trigger flows through the normal, idempotent sync
        // path and corrects the vector store - reconciliation itself never
        // writes to OpenSearch.
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(fetchChunkAcls(documentId)).allSatisfy(chunk ->
                        assertThat(chunk.allowed()).containsExactly(owner.toString())));
    }
}
