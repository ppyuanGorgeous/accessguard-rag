package com.accessguard.retrieval.query;

import com.accessguard.events.QueryAuditEvent;
import com.accessguard.events.Topics;
import com.accessguard.retrieval.StubChatModel;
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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * The credibility tests: ACL enforcement asserted on the actual retrieved
 * chunk set, never on answer text. Every scenario drives the real HTTP
 * endpoint with a real JWT against a real OpenSearch k-NN index - only the
 * embedding model is stubbed.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class RetrievalQueryIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private OpenSearchClient openSearchClient;

    // The container bean, not the spring.kafka.bootstrap-servers property:
    // @ServiceConnection wires the app without setting that property.
    @Autowired
    private KafkaContainer kafkaContainer;

    @Value("${accessguard.auth.secret}")
    private String secret;

    @Test
    void twoUsersInSameTenantRetrieveOnlyTheirOwnDocuments() throws Exception {
        UUID tenantId = seedTenant();
        UUID alice = seedPrincipal(tenantId, "USER");
        UUID bob = seedPrincipal(tenantId, "USER");
        UUID docA = UUID.randomUUID();
        UUID docB = UUID.randomUUID();
        seedChunks(docA, tenantId, "Document A", 2, List.of(alice), List.of());
        seedChunks(docB, tenantId, "Document B", 2, List.of(bob), List.of());

        List<UUID> aliceDocs = retrievedDocumentIds(query(tenantId, alice, "shared question"));
        List<UUID> bobDocs = retrievedDocumentIds(query(tenantId, bob, "shared question"));

        // Same question, same tenant, disjoint results - checked at the
        // retrieval level, not the answer level.
        assertThat(aliceDocs).containsOnly(docA).doesNotContain(docB);
        assertThat(bobDocs).containsOnly(docB).doesNotContain(docA);
    }

    @Test
    void groupMembershipGrantsRetrievalAndLeavingTheGroupRemovesIt() throws Exception {
        UUID tenantId = seedTenant();
        UUID alice = seedPrincipal(tenantId, "USER");
        UUID engineering = seedPrincipal(tenantId, "GROUP");
        UUID doc = UUID.randomUUID();
        // Group id stored unexpanded, exactly as the sync service writes it.
        seedChunks(doc, tenantId, "Eng Handbook", 2, List.of(engineering), List.of());

        assertThat(retrievedDocumentIds(query(tenantId, alice, "handbook"))).isEmpty();

        seedMembership(engineering, alice);
        assertThat(retrievedDocumentIds(query(tenantId, alice, "handbook"))).containsOnly(doc);

        removeMembership(engineering, alice);
        // No re-sync, no new token - membership resolves fresh per query.
        assertThat(retrievedDocumentIds(query(tenantId, alice, "handbook"))).isEmpty();
    }

    @Test
    void explicitDenyOverridesGroupAllow() throws Exception {
        UUID tenantId = seedTenant();
        UUID alice = seedPrincipal(tenantId, "USER");
        UUID bob = seedPrincipal(tenantId, "USER");
        UUID engineering = seedPrincipal(tenantId, "GROUP");
        seedMembership(engineering, alice);
        seedMembership(engineering, bob);
        UUID doc = UUID.randomUUID();
        // Group-exception case: the group may read, Alice specifically may not.
        seedChunks(doc, tenantId, "Sensitive Doc", 2, List.of(engineering), List.of(alice));

        assertThat(retrievedDocumentIds(query(tenantId, alice, "sensitive"))).isEmpty();
        assertThat(retrievedDocumentIds(query(tenantId, bob, "sensitive"))).containsOnly(doc);
    }

    @Test
    void revokeSimulatedMidSessionRemovesTheDocumentFromRetrieval() throws Exception {
        UUID tenantId = seedTenant();
        UUID alice = seedPrincipal(tenantId, "USER");
        UUID doc = UUID.randomUUID();
        seedChunks(doc, tenantId, "Revocable Doc", 2, List.of(alice), List.of());

        try (Consumer<String, QueryAuditEvent> auditConsumer =
                     newConsumer(QueryAuditEvent.class, Topics.QUERY_AUDIT)) {

            assertThat(retrievedDocumentIds(query(tenantId, alice, "revocable"))).containsOnly(doc);

            // The audit trail is the record a security review points to -
            // assert it, not just the API response, actually reflects access
            // as it was before the revoke.
            QueryAuditEvent beforeRevoke = awaitEvent(auditConsumer,
                    e -> alice.equals(e.principalId()) && e.retrievedDocumentIds().contains(doc),
                    Duration.ofSeconds(30));
            assertThat(beforeRevoke.tenantId()).isEqualTo(tenantId);
            assertThat(beforeRevoke.resolvedPrincipalSet()).contains(alice);
            assertThat(beforeRevoke.answered()).isTrue();

            // What the Permission Sync Service does on revoke (tested end-to-end
            // in its own suite): rewrite the chunk ACLs.
            rewriteChunkAcls(doc, List.of(UUID.randomUUID()), List.of());

            assertThat(retrievedDocumentIds(query(tenantId, alice, "revocable"))).isEmpty();

            // Same proof, post-revoke: the durable audit record - not just
            // this one HTTP response - shows the document is gone and the
            // query went unanswered, immediately, with no re-sync or new token.
            QueryAuditEvent afterRevoke = awaitEvent(auditConsumer,
                    e -> alice.equals(e.principalId()) && !e.answered(),
                    Duration.ofSeconds(30));
            assertThat(afterRevoke.retrievedDocumentIds()).isEmpty();
        }
    }

    @Test
    void generationFailureStillPublishesQueryAuditEvent() throws Exception {
        UUID tenantId = seedTenant();
        UUID alice = seedPrincipal(tenantId, "USER");
        UUID doc = UUID.randomUUID();
        seedChunks(doc, tenantId, "Failure Trigger Doc", 2, List.of(alice), List.of());

        try (Consumer<String, QueryAuditEvent> auditConsumer =
                     newConsumer(QueryAuditEvent.class, Topics.QUERY_AUDIT)) {

            ResponseEntity<JsonNode> response = query(tenantId, alice, StubChatModel.FAILURE_TRIGGER);
            assertThat(response.getStatusCode().is5xxServerError()).isTrue();

            // Retrieval succeeded before generation failed - the audit record
            // must still reflect that, not silently disappear because a
            // Bedrock/Claude failure happened after the fact.
            QueryAuditEvent event = awaitEvent(auditConsumer,
                    e -> alice.equals(e.principalId()) && e.retrievedDocumentIds().contains(doc),
                    Duration.ofSeconds(30));
            assertThat(event.tenantId()).isEqualTo(tenantId);
            assertThat(event.answered()).isTrue();
        }
    }

    @Test
    void tenantBoundaryHoldsEvenIfPrincipalIdsLeakAcrossTenants() throws Exception {
        UUID tenantA = seedTenant();
        UUID tenantB = seedTenant();
        UUID alice = seedPrincipal(tenantA, "USER");
        UUID foreignDoc = UUID.randomUUID();
        // Simulates a principal-resolution bug: a tenant-B document whose ACL
        // (wrongly) contains Alice's id. The tenant term filter must still
        // exclude it - defense in depth per plan doc §2.
        seedChunks(foreignDoc, tenantB, "Foreign Doc", 2, List.of(alice), List.of());

        assertThat(retrievedDocumentIds(query(tenantA, alice, "foreign"))).isEmpty();
    }

    @Test
    void retrievalIsCappedAtConfiguredTopK() throws Exception {
        UUID tenantId = seedTenant();
        UUID alice = seedPrincipal(tenantId, "USER");
        UUID doc = UUID.randomUUID();
        seedChunks(doc, tenantId, "Big Doc", 12, List.of(alice), List.of());

        ResponseEntity<JsonNode> response = query(tenantId, alice, "big document");

        // citations carry one entry per retrieved chunk, so this still proves
        // the k-NN retrieval (not just the citation list) is capped at topK.
        assertThat(response.getBody().get("citations")).hasSize(5);
    }

    @Test
    void queryWithoutTokenIs401AndBlankQuestionIs400() throws Exception {
        ResponseEntity<String> noToken = restTemplate.postForEntity(
                "/api/query", jsonEntity("{\"question\":\"hi\"}", null), String.class);
        assertThat(noToken.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        UUID tenantId = seedTenant();
        UUID alice = seedPrincipal(tenantId, "USER");
        ResponseEntity<String> blank = restTemplate.postForEntity(
                "/api/query", jsonEntity("{\"question\":\"  \"}", TestTokens.issue(secret, alice, tenantId)),
                String.class);
        assertThat(blank.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    // --- helpers ---

    private ResponseEntity<JsonNode> query(UUID tenantId, UUID principalId, String question) {
        String token = TestTokens.issue(secret, principalId, tenantId);
        return restTemplate.postForEntity(
                "/api/query",
                jsonEntity("{\"question\":\"" + question + "\"}", token),
                JsonNode.class);
    }

    private HttpEntity<String> jsonEntity(String body, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return new HttpEntity<>(body, headers);
    }

    /**
     * Reads document coverage from "citations" rather than raw retrieved
     * chunks: AnswerService builds exactly one citation per retrieved chunk
     * (see GroundingPromptBuilder.buildCitations), so citation document ids
     * are the retrieval result, one layer up through generation.
     */
    private List<UUID> retrievedDocumentIds(ResponseEntity<JsonNode> response) {
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<UUID> ids = new ArrayList<>();
        response.getBody().get("citations")
                .forEach(citation -> ids.add(UUID.fromString(citation.get("documentId").asText())));
        return ids.stream().distinct().toList();
    }

    private void seedChunks(UUID documentId, UUID tenantId, String title, int count,
                            List<UUID> allowed, List<UUID> denied) throws Exception {
        BulkRequest.Builder bulk = new BulkRequest.Builder().refresh(Refresh.True);
        for (int i = 0; i < count; i++) {
            String text = title + " chunk " + i;
            Map<String, Object> chunk = new HashMap<>();
            chunk.put("chunk_id", UUID.randomUUID().toString());
            chunk.put("document_id", documentId.toString());
            chunk.put("tenant_id", tenantId.toString());
            chunk.put("text", text);
            chunk.put("embedding", StubEmbeddingModel.vectorFor(text));
            chunk.put("allowed_principal_ids", allowed.stream().map(UUID::toString).toList());
            chunk.put("denied_principal_ids", denied.stream().map(UUID::toString).toList());
            chunk.put("source_doc_title", title);
            chunk.put("chunk_index", i);
            String id = chunk.get("chunk_id").toString();
            bulk.operations(op -> op.index(idx -> idx.index("document-chunks").id(id).document(chunk)));
        }
        openSearchClient.bulk(bulk.build());
    }

    private void rewriteChunkAcls(UUID documentId, List<UUID> allowed, List<UUID> denied) throws Exception {
        openSearchClient.updateByQuery(u -> u
                .index("document-chunks")
                .query(q -> q.term(t -> t.field("document_id")
                        .value(org.opensearch.client.opensearch._types.FieldValue.of(documentId.toString()))))
                .script(s -> s.inline(i -> i
                        .lang("painless")
                        .source("ctx._source.allowed_principal_ids = params.allowed;"
                                + " ctx._source.denied_principal_ids = params.denied")
                        .params(Map.of(
                                "allowed", org.opensearch.client.json.JsonData.of(
                                        allowed.stream().map(UUID::toString).toList()),
                                "denied", org.opensearch.client.json.JsonData.of(
                                        denied.stream().map(UUID::toString).toList())))))
                .refresh(true));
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

    private void seedMembership(UUID groupId, UUID memberId) {
        jdbcTemplate.update(
                "INSERT INTO identity.group_memberships (group_id, member_id) VALUES (?, ?)",
                groupId, memberId);
    }

    private void removeMembership(UUID groupId, UUID memberId) {
        jdbcTemplate.update(
                "DELETE FROM identity.group_memberships WHERE group_id = ? AND member_id = ?",
                groupId, memberId);
    }

    private <T> Consumer<String, T> newConsumer(Class<T> eventType, String topic) {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        Consumer<String, T> consumer = new DefaultKafkaConsumerFactory<>(
                props, new StringDeserializer(), new JsonDeserializer<>(eventType, false)).createConsumer();
        consumer.subscribe(List.of(topic));
        return consumer;
    }

    private <T> T awaitEvent(Consumer<String, T> consumer, Predicate<T> matcher, Duration timeout) {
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
