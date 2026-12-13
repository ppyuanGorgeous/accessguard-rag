package com.accessguard.permissionsync.sync;

import com.accessguard.events.AccessLevel;
import com.accessguard.events.PermissionChangeType;
import com.accessguard.events.PermissionChangedEvent;
import com.accessguard.events.Topics;
import com.fasterxml.jackson.databind.JsonNode;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.opensearch.client.json.JsonData;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.Refresh;
import org.opensearch.client.opensearch.core.BulkRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.fail;

/**
 * Shared seeding/polling helpers for the sync integration tests. Seeds the
 * same rows the real services would have written (identity + documents
 * schemas, document-chunks index) and drives the flow purely via Kafka.
 */
public abstract class SyncTestSupport {

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected OpenSearchClient openSearchClient;

    @Autowired
    protected KafkaTemplate<String, Object> kafkaTemplate;

    // The container bean, not the spring.kafka.bootstrap-servers property:
    // @ServiceConnection wires the app without setting that property.
    @Autowired
    protected KafkaContainer kafkaContainer;

    protected UUID seedTenant() {
        UUID tenantId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO identity.tenants (id, name, created_at) VALUES (?, ?, now())",
                tenantId, "tenant-" + tenantId);
        return tenantId;
    }

    protected UUID seedPrincipal(UUID tenantId, String type) {
        UUID principalId = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO identity.principals (id, tenant_id, type, external_id, display_name)
                        VALUES (?, ?, ?, ?, ?)
                        """,
                principalId, tenantId, type, "ext-" + principalId, type.toLowerCase() + "-" + principalId);
        return principalId;
    }

    protected UUID seedDocument(UUID tenantId, UUID ownerId) {
        UUID documentId = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO documents.documents
                            (id, tenant_id, owner_principal_id, s3_key, title, status, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, 'EMBEDDED', now(), now())
                        """,
                documentId, tenantId, ownerId, tenantId + "/" + documentId + "/doc.txt", "doc-" + documentId);
        return documentId;
    }

    protected void seedPermission(UUID documentId, UUID principalId, AccessLevel level) {
        jdbcTemplate.update("""
                        INSERT INTO identity.document_permissions (id, document_id, principal_id, access_level, granted_at)
                        VALUES (?, ?, ?, ?, now())
                        ON CONFLICT (document_id, principal_id)
                        DO UPDATE SET access_level = EXCLUDED.access_level, granted_at = now()
                        """,
                UUID.randomUUID(), documentId, principalId, level.name());
    }

    protected void deletePermission(UUID documentId, UUID principalId) {
        jdbcTemplate.update(
                "DELETE FROM identity.document_permissions WHERE document_id = ? AND principal_id = ?",
                documentId, principalId);
    }

    protected void seedChunks(UUID documentId, UUID tenantId, UUID ownerId, int count) throws Exception {
        BulkRequest.Builder bulk = new BulkRequest.Builder().refresh(Refresh.True);
        for (int i = 0; i < count; i++) {
            Map<String, Object> chunk = new HashMap<>();
            chunk.put("chunk_id", UUID.randomUUID().toString());
            chunk.put("document_id", documentId.toString());
            chunk.put("tenant_id", tenantId.toString());
            chunk.put("text", "chunk " + i + " of document " + documentId);
            chunk.put("allowed_principal_ids", List.of(ownerId.toString()));
            chunk.put("denied_principal_ids", List.of());
            chunk.put("chunk_index", i);
            String id = chunk.get("chunk_id").toString();
            bulk.operations(op -> op.index(idx -> idx.index("document-chunks").id(id).document(chunk)));
        }
        openSearchClient.bulk(bulk.build());
    }

    /**
     * Simulates a manually-created drift: writes the ACL arrays directly,
     * bypassing ChunkAclUpdater and the sync path entirely - the same kind of
     * inconsistency a reconciliation job exists to catch (Kafka delivery
     * guarantees say nothing about this scenario).
     */
    protected void corruptChunkAcls(UUID documentId, List<String> allowed, List<String> denied) throws Exception {
        openSearchClient.updateByQuery(u -> u
                .index("document-chunks")
                .query(q -> q.term(t -> t.field("document_id").value(FieldValue.of(documentId.toString()))))
                .script(s -> s.inline(i -> i
                        .lang("painless")
                        .source("ctx._source.allowed_principal_ids = params.allowed;"
                                + " ctx._source.denied_principal_ids = params.denied")
                        .params(Map.of(
                                "allowed", JsonData.of(allowed),
                                "denied", JsonData.of(denied)))))
                .refresh(true));
    }

    protected PermissionChangedEvent publishChange(UUID documentId, UUID tenantId, UUID principalId,
                                                   AccessLevel level, PermissionChangeType type) throws Exception {
        PermissionChangedEvent event = new PermissionChangedEvent(
                documentId, tenantId, principalId, level, type, Instant.now());
        kafkaTemplate.send(Topics.PERMISSION_CHANGED, documentId.toString(), event).get();
        return event;
    }

    protected record ChunkAcls(List<String> allowed, List<String> denied) {
    }

    protected List<ChunkAcls> fetchChunkAcls(UUID documentId) throws Exception {
        return openSearchClient.search(s -> s
                                .index("document-chunks")
                                .query(q -> q.term(t -> t.field("document_id").value(FieldValue.of(documentId.toString()))))
                                .size(50),
                        JsonNode.class)
                .hits().hits().stream()
                .map(hit -> new ChunkAcls(
                        toStringList(hit.source().get("allowed_principal_ids")),
                        toStringList(hit.source().get("denied_principal_ids"))))
                .toList();
    }

    private List<String> toStringList(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.asText()));
        return values;
    }

    protected <T> Consumer<String, T> newConsumer(Class<T> eventType, String topic) {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        Consumer<String, T> consumer = new DefaultKafkaConsumerFactory<>(
                props, new StringDeserializer(), new JsonDeserializer<>(eventType, false)).createConsumer();
        consumer.subscribe(List.of(topic));
        return consumer;
    }

    protected <T> T awaitEvent(Consumer<String, T> consumer, Predicate<T> matcher, Duration timeout) {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            ConsumerRecords<String, T> records = consumer.poll(Duration.ofMillis(500));
            for (ConsumerRecord<String, T> record : records) {
                if (record.value() != null && matcher.test(record.value())) {
                    return record.value();
                }
            }
        }
        return fail("No matching event within " + timeout);
    }
}
