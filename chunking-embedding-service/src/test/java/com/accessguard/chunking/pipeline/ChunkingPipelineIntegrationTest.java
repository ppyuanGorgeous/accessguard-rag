package com.accessguard.chunking.pipeline;

import com.accessguard.chunking.TestcontainersConfiguration;
import com.accessguard.chunking.config.S3Properties;
import com.accessguard.chunking.index.ChunkDocument;
import com.accessguard.events.DocumentEmbeddedEvent;
import com.accessguard.events.DocumentUploadedEvent;
import com.accessguard.events.Topics;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.FieldValue;
import org.opensearch.client.opensearch._types.SortOrder;
import org.opensearch.client.opensearch._types.mapping.Property;
import org.opensearch.client.opensearch.core.SearchResponse;
import org.opensearch.client.opensearch.core.search.Hit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.testcontainers.kafka.KafkaContainer;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.accessguard.chunking.index.IndexInitializer.INDEX_NAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class ChunkingPipelineIntegrationTest {

    private static final String DOCX_CONTENT_TYPE =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private S3Client s3Client;

    @Autowired
    private S3Properties s3Properties;

    @Autowired
    private OpenSearchClient openSearchClient;

    @Autowired
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired
    private KafkaContainer kafkaContainer;

    @Test
    void txtDocumentIsChunkedEmbeddedAndIndexedWithAclMetadata() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        // ~5400 chars -> 3 chunks at size 2000 / overlap 200 (step 1800)
        String text = "AccessGuard permission-aware retrieval. ".repeat(135);

        try (Consumer<String, DocumentEmbeddedEvent> consumer = newEmbeddedEventConsumer()) {
            consumer.subscribe(List.of(Topics.DOCUMENT_EMBEDDED));

            DocumentUploadedEvent event = seedAndPublish(
                    tenantId, ownerId, "guide.txt", "text/plain", text.getBytes(StandardCharsets.UTF_8));

            awaitStatus(event.documentId(), "EMBEDDED");

            List<ChunkDocument> chunks = searchChunks(event.documentId());
            assertThat(chunks).hasSize(3);
            for (int i = 0; i < chunks.size(); i++) {
                ChunkDocument chunk = chunks.get(i);
                assertThat(chunk.chunkIndex()).isEqualTo(i);
                assertThat(chunk.chunkId()).isNotBlank();
                assertThat(chunk.tenantId()).isEqualTo(tenantId.toString());
                assertThat(chunk.text()).isNotBlank();
                assertThat(chunk.embedding()).hasSize(1024);
                // Week 2 ACL: owner only; grants/denies arrive with Week 3 sync.
                assertThat(chunk.allowedPrincipalIds()).containsExactly(ownerId.toString());
                assertThat(chunk.deniedPrincipalIds()).isEmpty();
                assertThat(chunk.sourceDocTitle()).isEqualTo("guide.txt");
            }

            DocumentEmbeddedEvent embedded = awaitEmbeddedEvent(consumer, event.documentId());
            assertThat(embedded.tenantId()).isEqualTo(tenantId);
            assertThat(embedded.chunkCount()).isEqualTo(3);
        }
    }

    @Test
    void initialAclIncludesGrantsAndDeniesExistingAtEmbedTime() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID aliceId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();

        // Grants registered before the document is embedded (upload-time ACL).
        seedPermission(documentId, aliceId, "READ");
        seedPermission(documentId, groupId, "READ");
        seedPermission(documentId, bobId, "DENY");

        String s3Key = "%s/%s/acl-doc.txt".formatted(tenantId, documentId);
        insertDocumentRow(documentId, tenantId, ownerId, s3Key, "acl-doc.txt");
        s3Client.putObject(PutObjectRequest.builder()
                        .bucket(s3Properties.bucket()).key(s3Key).contentType("text/plain").build(),
                RequestBody.fromBytes("initial acl coverage".getBytes(StandardCharsets.UTF_8)));
        kafkaTemplate.send(Topics.DOCUMENT_UPLOADED, documentId.toString(),
                uploadedEvent(documentId, tenantId, ownerId, s3Key, "acl-doc.txt", "text/plain")).get();

        awaitStatus(documentId, "EMBEDDED");

        assertThat(searchChunks(documentId)).isNotEmpty().allSatisfy(chunk -> {
            // Owner + READ grantees; the group id stays unexpanded (option B:
            // membership resolves at query time, never cached in the index).
            assertThat(chunk.allowedPrincipalIds()).containsExactlyInAnyOrder(
                    ownerId.toString(), aliceId.toString(), groupId.toString());
            assertThat(chunk.deniedPrincipalIds()).containsExactly(bobId.toString());
        });
    }

    @Test
    void indexMappingMatchesThePlanDoc() throws Exception {
        Map<String, Property> properties = openSearchClient.indices()
                .getMapping(m -> m.index(INDEX_NAME))
                .result().get(INDEX_NAME).mappings().properties();

        assertThat(properties.get("embedding").isKnnVector()).isTrue();
        assertThat(properties.get("embedding").knnVector().dimension()).isEqualTo(1024);
        assertThat(properties.get("allowed_principal_ids").isKeyword()).isTrue();
        assertThat(properties.get("denied_principal_ids").isKeyword()).isTrue();
        assertThat(properties.get("tenant_id").isKeyword()).isTrue();
        assertThat(properties.get("document_id").isKeyword()).isTrue();
        assertThat(properties.get("chunk_index").isInteger()).isTrue();
    }

    @Test
    void reprocessingTheSameEventIsIdempotent() throws Exception {
        String text = "Idempotency check for AccessGuard chunk storage. ".repeat(120);
        DocumentUploadedEvent event = seedAndPublish(
                UUID.randomUUID(), UUID.randomUUID(), "replay.txt", "text/plain",
                text.getBytes(StandardCharsets.UTF_8));
        awaitStatus(event.documentId(), "EMBEDDED");
        int firstCount = searchChunks(event.documentId()).size();
        Instant firstProcessedAt = updatedAt(event.documentId());

        kafkaTemplate.send(Topics.DOCUMENT_UPLOADED, event.documentId().toString(), event).get();

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            assertThat(updatedAt(event.documentId())).isAfter(firstProcessedAt);
            assertThat(status(event.documentId())).isEqualTo("EMBEDDED");
        });
        assertThat(searchChunks(event.documentId())).hasSize(firstCount);
    }

    @Test
    void missingS3ObjectMarksDocumentFailed() throws Exception {
        UUID documentId = UUID.randomUUID();
        String s3Key = "missing/" + documentId + "/ghost.txt";
        insertDocumentRow(documentId, UUID.randomUUID(), UUID.randomUUID(), s3Key, "ghost.txt");

        kafkaTemplate.send(Topics.DOCUMENT_UPLOADED, documentId.toString(),
                uploadedEvent(documentId, UUID.randomUUID(), UUID.randomUUID(), s3Key, "ghost.txt", "text/plain")).get();

        awaitStatus(documentId, "FAILED");
        assertThat(failureReason(documentId)).contains("Failed to download");
    }

    @Test
    void docxDocumentFailsWithClearTodoReason() throws Exception {
        DocumentUploadedEvent event = seedAndPublish(
                UUID.randomUUID(), UUID.randomUUID(), "contract.docx", DOCX_CONTENT_TYPE,
                "not really a docx".getBytes(StandardCharsets.UTF_8));

        awaitStatus(event.documentId(), "FAILED");
        assertThat(failureReason(event.documentId())).contains("DOCX text extraction is not implemented");
    }

    @Test
    void corruptPdfMarksDocumentFailed() throws Exception {
        DocumentUploadedEvent event = seedAndPublish(
                UUID.randomUUID(), UUID.randomUUID(), "broken.pdf", "application/pdf",
                "garbage, not a pdf".getBytes(StandardCharsets.UTF_8));

        awaitStatus(event.documentId(), "FAILED");
        assertThat(failureReason(event.documentId())).isNotBlank();
    }

    @Test
    void staleEventForUnknownDocumentIsSkippedAndConsumerSurvives() throws Exception {
        UUID unknownId = UUID.randomUUID();
        kafkaTemplate.send(Topics.DOCUMENT_UPLOADED, unknownId.toString(),
                uploadedEvent(unknownId, UUID.randomUUID(), UUID.randomUUID(),
                        "nowhere/gone.txt", "gone.txt", "text/plain")).get();

        // The consumer must survive the stale event and process the next one.
        DocumentUploadedEvent good = seedAndPublish(
                UUID.randomUUID(), UUID.randomUUID(), "after-stale.txt", "text/plain",
                "still alive after a stale event".getBytes(StandardCharsets.UTF_8));
        awaitStatus(good.documentId(), "EMBEDDED");

        Integer rowsForUnknown = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM documents.documents WHERE id = ?", Integer.class, unknownId);
        assertThat(rowsForUnknown).isZero();
    }

    // --- helpers ---

    private DocumentUploadedEvent seedAndPublish(UUID tenantId, UUID ownerId, String filename,
                                                 String contentType, byte[] content) throws Exception {
        UUID documentId = UUID.randomUUID();
        String s3Key = "%s/%s/%s".formatted(tenantId, documentId, filename);
        insertDocumentRow(documentId, tenantId, ownerId, s3Key, filename);
        s3Client.putObject(PutObjectRequest.builder()
                        .bucket(s3Properties.bucket()).key(s3Key).contentType(contentType).build(),
                RequestBody.fromBytes(content));
        DocumentUploadedEvent event = uploadedEvent(documentId, tenantId, ownerId, s3Key, filename, contentType);
        kafkaTemplate.send(Topics.DOCUMENT_UPLOADED, documentId.toString(), event).get();
        return event;
    }

    private DocumentUploadedEvent uploadedEvent(UUID documentId, UUID tenantId, UUID ownerId,
                                                String s3Key, String title, String contentType) {
        return new DocumentUploadedEvent(documentId, tenantId, ownerId, s3Key, title, contentType, Instant.now());
    }

    private void seedPermission(UUID documentId, UUID principalId, String accessLevel) {
        jdbcTemplate.update("""
                INSERT INTO identity.document_permissions (id, document_id, principal_id, access_level, granted_at)
                VALUES (?, ?, ?, ?, now())
                """, UUID.randomUUID(), documentId, principalId, accessLevel);
    }

    private void insertDocumentRow(UUID documentId, UUID tenantId, UUID ownerId, String s3Key, String title) {
        jdbcTemplate.update("""
                INSERT INTO documents.documents
                    (id, tenant_id, owner_principal_id, s3_key, title, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, 'UPLOADED', now(), now())
                """, documentId, tenantId, ownerId, s3Key, title);
    }

    private String status(UUID documentId) {
        return jdbcTemplate.queryForObject(
                "SELECT status FROM documents.documents WHERE id = ?", String.class, documentId);
    }

    private String failureReason(UUID documentId) {
        return jdbcTemplate.queryForObject(
                "SELECT failure_reason FROM documents.documents WHERE id = ?", String.class, documentId);
    }

    private Instant updatedAt(UUID documentId) {
        return jdbcTemplate.queryForObject(
                "SELECT updated_at FROM documents.documents WHERE id = ?", Instant.class, documentId);
    }

    private void awaitStatus(UUID documentId, String expected) {
        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(500))
                .untilAsserted(() -> assertThat(status(documentId)).isEqualTo(expected));
    }

    private List<ChunkDocument> searchChunks(UUID documentId) throws Exception {
        SearchResponse<ChunkDocument> response = openSearchClient.search(s -> s
                        .index(INDEX_NAME)
                        .query(q -> q.term(t -> t.field("document_id").value(FieldValue.of(documentId.toString()))))
                        .sort(sort -> sort.field(f -> f.field("chunk_index").order(SortOrder.Asc)))
                        .size(100),
                ChunkDocument.class);
        return response.hits().hits().stream().map(Hit::source).toList();
    }

    private Consumer<String, DocumentEmbeddedEvent> newEmbeddedEventConsumer() {
        Map<String, Object> props = new HashMap<>();
        // The container bean, not the spring.kafka.bootstrap-servers property:
        // @ServiceConnection wires the app without setting that property.
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        return new DefaultKafkaConsumerFactory<>(
                props,
                new StringDeserializer(),
                new JsonDeserializer<>(DocumentEmbeddedEvent.class, false))
                .createConsumer();
    }

    private DocumentEmbeddedEvent awaitEmbeddedEvent(Consumer<String, DocumentEmbeddedEvent> consumer,
                                                     UUID documentId) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(60));
        while (Instant.now().isBefore(deadline)) {
            ConsumerRecords<String, DocumentEmbeddedEvent> records = consumer.poll(Duration.ofMillis(500));
            for (ConsumerRecord<String, DocumentEmbeddedEvent> record : records) {
                if (record.value() != null && documentId.equals(record.value().documentId())) {
                    return record.value();
                }
            }
        }
        return fail("No %s event for document %s within 60s".formatted(Topics.DOCUMENT_EMBEDDED, documentId));
    }
}
