package com.accessguard.retrieval.api;

import com.accessguard.events.QueryAuditEvent;
import com.accessguard.events.Topics;
import com.accessguard.retrieval.StubEmbeddingModel;
import com.accessguard.retrieval.TestTokens;
import com.accessguard.retrieval.TestcontainersConfiguration;
import com.fasterxml.jackson.databind.JsonNode;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.opensearch.client.opensearch.OpenSearchClient;
import org.opensearch.client.opensearch._types.Refresh;
import org.opensearch.client.opensearch.core.BulkRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * End-to-end through the real HTTP endpoint: retrieval, generation (stubbed
 * model, real prompt construction), citations, and the query.audit event.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class QueryApiIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private OpenSearchClient openSearchClient;

    @Autowired
    private KafkaContainer kafkaContainer;

    @Value("${accessguard.auth.secret}")
    private String secret;

    @Test
    void queryReturnsGroundedAnswerWithCitationsAndPublishesAudit() throws Exception {
        UUID tenantId = seedTenant();
        UUID alice = seedPrincipal(tenantId, "USER");
        UUID documentId = UUID.randomUUID();
        seedChunks(documentId, tenantId, "Vacation Policy", "Employees get 20 days PTO per year.",
                List.of(alice));

        try (Consumer<String, QueryAuditEvent> auditConsumer = newAuditConsumer()) {
            ResponseEntity<JsonNode> response = query(tenantId, alice, "how many PTO days do I get?");

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            JsonNode body = response.getBody();
            assertThat(body.get("answer").asText()).contains("Vacation Policy");
            assertThat(body.get("citations")).hasSize(1);
            JsonNode citation = body.get("citations").get(0);
            assertThat(citation.get("index").asInt()).isEqualTo(1);
            assertThat(citation.get("documentId").asText()).isEqualTo(documentId.toString());
            assertThat(citation.get("title").asText()).isEqualTo("Vacation Policy");

            QueryAuditEvent audit = awaitAuditEvent(auditConsumer, alice);
            assertThat(audit.tenantId()).isEqualTo(tenantId);
            assertThat(audit.resolvedPrincipalSet()).containsExactly(alice);
            assertThat(audit.retrievedDocumentIds()).containsExactly(documentId);
            assertThat(audit.answered()).isTrue();
            assertThat(audit.question()).isEqualTo("how many PTO days do I get?");
        }
    }

    @Test
    void queryWithNoAccessibleChunksReturnsExplicitRefusalNotAHallucination() throws Exception {
        UUID tenantId = seedTenant();
        UUID bob = seedPrincipal(tenantId, "USER");
        // No documents granted to bob at all.

        try (Consumer<String, QueryAuditEvent> auditConsumer = newAuditConsumer()) {
            ResponseEntity<JsonNode> response = query(tenantId, bob, "what is the vacation policy?");

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody().get("answer").asText()).contains("No accessible information found");
            assertThat(response.getBody().get("citations")).isEmpty();

            QueryAuditEvent audit = awaitAuditEvent(auditConsumer, bob);
            assertThat(audit.retrievedDocumentIds()).isEmpty();
            assertThat(audit.answered()).isFalse();
        }
    }

    @Test
    void twoUsersSameQuestionGetDifferentAnswersReflectingTheirOwnAccess() throws Exception {
        UUID tenantId = seedTenant();
        UUID alice = seedPrincipal(tenantId, "USER");
        UUID bob = seedPrincipal(tenantId, "USER");
        UUID aliceDoc = UUID.randomUUID();
        seedChunks(aliceDoc, tenantId, "Alice-Only Report", "Confidential figures for Alice's team.",
                List.of(alice));

        ResponseEntity<JsonNode> aliceResponse = query(tenantId, alice, "summarize the report");
        ResponseEntity<JsonNode> bobResponse = query(tenantId, bob, "summarize the report");

        assertThat(aliceResponse.getBody().get("citations")).hasSize(1);
        assertThat(aliceResponse.getBody().get("answer").asText()).contains("Alice-Only Report");
        assertThat(bobResponse.getBody().get("citations")).isEmpty();
        assertThat(bobResponse.getBody().get("answer").asText()).contains("No accessible information found");
    }

    // --- helpers ---

    private ResponseEntity<JsonNode> query(UUID tenantId, UUID principalId, String question) {
        String token = TestTokens.issue(secret, principalId, tenantId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return restTemplate.postForEntity(
                "/api/query", new HttpEntity<>("{\"question\":\"" + question + "\"}", headers), JsonNode.class);
    }

    private void seedChunks(UUID documentId, UUID tenantId, String title, String text,
                            List<UUID> allowed) throws Exception {
        Map<String, Object> chunk = new HashMap<>();
        chunk.put("chunk_id", UUID.randomUUID().toString());
        chunk.put("document_id", documentId.toString());
        chunk.put("tenant_id", tenantId.toString());
        chunk.put("text", text);
        chunk.put("embedding", StubEmbeddingModel.vectorFor(text));
        chunk.put("allowed_principal_ids", allowed.stream().map(UUID::toString).toList());
        chunk.put("denied_principal_ids", List.of());
        chunk.put("source_doc_title", title);
        chunk.put("chunk_index", 0);
        BulkRequest bulk = new BulkRequest.Builder()
                .refresh(Refresh.True)
                .operations(op -> op.index(idx -> idx
                        .index("document-chunks").id(chunk.get("chunk_id").toString()).document(chunk)))
                .build();
        openSearchClient.bulk(bulk);
    }

    private UUID seedTenant() {
        UUID tenantId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO identity.tenants (id, name, created_at) VALUES (?, ?, now())",
                tenantId, "tenant-" + tenantId);
        return tenantId;
    }

    private UUID seedPrincipal(UUID tenantId, String type) {
        UUID principalId = UUID.randomUUID();
        jdbcTemplate.update("""
                        INSERT INTO identity.principals (id, tenant_id, type, external_id, display_name)
                        VALUES (?, ?, ?, ?, ?)
                        """,
                principalId, tenantId, type, "ext-" + principalId, type.toLowerCase());
        return principalId;
    }

    private Consumer<String, QueryAuditEvent> newAuditConsumer() {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        Consumer<String, QueryAuditEvent> consumer = new DefaultKafkaConsumerFactory<>(
                props, new StringDeserializer(), new JsonDeserializer<>(QueryAuditEvent.class, false))
                .createConsumer();
        consumer.subscribe(List.of(Topics.QUERY_AUDIT));
        return consumer;
    }

    private QueryAuditEvent awaitAuditEvent(Consumer<String, QueryAuditEvent> consumer, UUID principalId) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (Instant.now().isBefore(deadline)) {
            ConsumerRecords<String, QueryAuditEvent> records = consumer.poll(Duration.ofMillis(500));
            for (ConsumerRecord<String, QueryAuditEvent> record : records) {
                if (record.value() != null && principalId.equals(record.value().principalId())) {
                    return record.value();
                }
            }
        }
        return fail("No %s event for principal %s within 30s".formatted(Topics.QUERY_AUDIT, principalId));
    }
}
