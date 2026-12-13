package com.accessguard.permissionsync.sync;

import com.accessguard.events.AccessLevel;
import com.accessguard.events.PermissionChangeType;
import com.accessguard.events.PermissionChangedEvent;
import com.accessguard.events.PermissionSyncCompletedEvent;
import com.accessguard.events.PermissionSyncFailedEvent;
import com.accessguard.events.Topics;
import com.accessguard.permissionsync.TestcontainersConfiguration;
import org.apache.kafka.clients.consumer.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class PermissionSyncIntegrationTest extends SyncTestSupport {

    @Test
    void grantAddsPrincipalToAllowedIdsOnEveryChunk() throws Exception {
        UUID tenantId = seedTenant();
        UUID owner = seedPrincipal(tenantId, "USER");
        UUID alice = seedPrincipal(tenantId, "USER");
        UUID documentId = seedDocument(tenantId, owner);
        seedChunks(documentId, tenantId, owner, 3);

        try (Consumer<String, PermissionSyncCompletedEvent> completed =
                     newConsumer(PermissionSyncCompletedEvent.class, Topics.PERMISSION_SYNC_COMPLETED)) {
            seedPermission(documentId, alice, AccessLevel.READ);
            publishChange(documentId, tenantId, alice, AccessLevel.READ, PermissionChangeType.GRANTED);

            await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
                List<ChunkAcls> chunks = fetchChunkAcls(documentId);
                assertThat(chunks).hasSize(3);
                assertThat(chunks).allSatisfy(chunk -> {
                    assertThat(chunk.allowed())
                            .containsExactlyInAnyOrder(owner.toString(), alice.toString());
                    assertThat(chunk.denied()).isEmpty();
                });
            });

            PermissionSyncCompletedEvent event = awaitEvent(completed,
                    e -> documentId.equals(e.documentId()), Duration.ofSeconds(30));
            assertThat(event.chunksUpdated()).isEqualTo(3);
            assertThat(event.tenantId()).isEqualTo(tenantId);
        }
    }

    @Test
    void revokeRemovesPrincipalFromAllowedIds() throws Exception {
        UUID tenantId = seedTenant();
        UUID owner = seedPrincipal(tenantId, "USER");
        UUID bob = seedPrincipal(tenantId, "USER");
        UUID documentId = seedDocument(tenantId, owner);
        seedChunks(documentId, tenantId, owner, 2);

        seedPermission(documentId, bob, AccessLevel.READ);
        publishChange(documentId, tenantId, bob, AccessLevel.READ, PermissionChangeType.GRANTED);
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(fetchChunkAcls(documentId))
                        .allSatisfy(chunk -> assertThat(chunk.allowed()).contains(bob.toString())));

        deletePermission(documentId, bob);
        publishChange(documentId, tenantId, bob, AccessLevel.READ, PermissionChangeType.REVOKED);

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(fetchChunkAcls(documentId)).allSatisfy(chunk ->
                        assertThat(chunk.allowed()).containsExactly(owner.toString())));
    }

    @Test
    void groupGrantIsStoredUnexpandedAndDenyIsSeparate() throws Exception {
        UUID tenantId = seedTenant();
        UUID owner = seedPrincipal(tenantId, "USER");
        UUID group = seedPrincipal(tenantId, "GROUP");
        UUID carol = seedPrincipal(tenantId, "USER");
        UUID documentId = seedDocument(tenantId, owner);
        seedChunks(documentId, tenantId, owner, 2);

        // Group-exception case: the group may read, Carol explicitly may not.
        seedPermission(documentId, group, AccessLevel.READ);
        seedPermission(documentId, carol, AccessLevel.DENY);
        publishChange(documentId, tenantId, carol, AccessLevel.DENY, PermissionChangeType.GRANTED);

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(fetchChunkAcls(documentId)).allSatisfy(chunk -> {
                    // The group id itself, never its member list (option B):
                    // membership is resolved at query time.
                    assertThat(chunk.allowed())
                            .containsExactlyInAnyOrder(owner.toString(), group.toString());
                    assertThat(chunk.denied()).containsExactly(carol.toString());
                }));
    }

    @Test
    void replayingTheSameEventConvergesToTheSameState() throws Exception {
        UUID tenantId = seedTenant();
        UUID owner = seedPrincipal(tenantId, "USER");
        UUID dave = seedPrincipal(tenantId, "USER");
        UUID documentId = seedDocument(tenantId, owner);
        seedChunks(documentId, tenantId, owner, 2);

        try (Consumer<String, PermissionSyncCompletedEvent> completed =
                     newConsumer(PermissionSyncCompletedEvent.class, Topics.PERMISSION_SYNC_COMPLETED)) {
            seedPermission(documentId, dave, AccessLevel.READ);
            PermissionChangedEvent event =
                    publishChange(documentId, tenantId, dave, AccessLevel.READ, PermissionChangeType.GRANTED);
            awaitEvent(completed, e -> documentId.equals(e.documentId()), Duration.ofSeconds(60));

            // Replay the exact same event (duplicate delivery / manual replay).
            kafkaTemplate.send(Topics.PERMISSION_CHANGED, documentId.toString(), event).get();
            awaitEvent(completed, e -> documentId.equals(e.documentId()), Duration.ofSeconds(60));

            // No duplicates, no drift: the snapshot is recomputed, not appended.
            assertThat(fetchChunkAcls(documentId)).allSatisfy(chunk ->
                    assertThat(chunk.allowed())
                            .containsExactlyInAnyOrder(owner.toString(), dave.toString()));
        }
    }

    @Test
    void eventForUnknownDocumentLandsOnDlqAfterRetries() throws Exception {
        UUID unknownDocument = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();

        try (Consumer<String, PermissionSyncFailedEvent> dlq =
                     newConsumer(PermissionSyncFailedEvent.class, Topics.PERMISSION_SYNC_DLQ)) {
            publishChange(unknownDocument, tenantId, UUID.randomUUID(),
                    AccessLevel.READ, PermissionChangeType.GRANTED);

            PermissionSyncFailedEvent failed = awaitEvent(dlq,
                    e -> unknownDocument.equals(e.trigger().documentId()), Duration.ofSeconds(60));
            assertThat(failed.attempts()).isEqualTo(3);
            assertThat(failed.failureReason()).contains("not found in source of truth");
            assertThat(failed.trigger().changeType()).isEqualTo(PermissionChangeType.GRANTED);
        }
    }
}
