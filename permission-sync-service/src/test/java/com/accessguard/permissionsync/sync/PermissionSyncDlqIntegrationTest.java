package com.accessguard.permissionsync.sync;

import com.accessguard.events.AccessLevel;
import com.accessguard.events.PermissionChangeType;
import com.accessguard.events.PermissionSyncFailedEvent;
import com.accessguard.events.Topics;
import com.accessguard.permissionsync.TestcontainersConfiguration;
import org.apache.kafka.clients.consumer.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Forces the OpenSearch write itself to fail by pointing the service at an
 * index that does not exist - the "vector store is broken/unreachable" case.
 * The event must land on the DLQ with diagnostics, never be silently lost.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "accessguard.opensearch.index=nonexistent-index")
class PermissionSyncDlqIntegrationTest extends SyncTestSupport {

    @Test
    void openSearchFailureParksEventOnDlqAfterRetries() throws Exception {
        UUID tenantId = seedTenant();
        UUID owner = seedPrincipal(tenantId, "USER");
        UUID alice = seedPrincipal(tenantId, "USER");
        UUID documentId = seedDocument(tenantId, owner);
        seedPermission(documentId, alice, AccessLevel.READ);

        try (Consumer<String, PermissionSyncFailedEvent> dlq =
                     newConsumer(PermissionSyncFailedEvent.class, Topics.PERMISSION_SYNC_DLQ)) {
            publishChange(documentId, tenantId, alice, AccessLevel.READ, PermissionChangeType.GRANTED);

            PermissionSyncFailedEvent failed = awaitEvent(dlq,
                    e -> documentId.equals(e.trigger().documentId()), Duration.ofSeconds(60));
            assertThat(failed.attempts()).isEqualTo(3);
            assertThat(failed.failureReason()).contains("OpenSearch ACL update failed");
            // The full trigger is preserved so the sync can be replayed manually.
            assertThat(failed.trigger().principalId()).isEqualTo(alice);
            assertThat(failed.trigger().accessLevel()).isEqualTo(AccessLevel.READ);
        }
    }
}
