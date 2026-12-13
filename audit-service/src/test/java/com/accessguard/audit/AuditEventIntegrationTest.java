package com.accessguard.audit;

import com.accessguard.events.AccessLevel;
import com.accessguard.events.PermissionChangeType;
import com.accessguard.events.PermissionChangedEvent;
import com.accessguard.events.PermissionSyncCompletedEvent;
import com.accessguard.events.QueryAuditEvent;
import com.accessguard.events.Topics;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.UncategorizedSQLException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.awaitility.Awaitility.await;
import static java.time.temporal.ChronoUnit.SECONDS;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class AuditEventIntegrationTest {

    private static final ParameterizedTypeReference<PageResponse> PAGE_TYPE =
            new ParameterizedTypeReference<>() {
            };

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void queryAuditEventProducesRowRetrievableByPrincipal() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID principalId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        QueryAuditEvent event = new QueryAuditEvent(
                principalId, tenantId, List.of(principalId), "what is the policy?",
                List.of(documentId), true, Instant.now());

        kafkaTemplate.send(Topics.QUERY_AUDIT, principalId.toString(), event).get();

        await().atMost(java.time.Duration.ofSeconds(30)).untilAsserted(() -> {
            PageResponse page = getQueries(tenantId, principalId);
            assertThat(page.content).hasSize(1);
            JsonNode payload = page.content.getFirst().payload;
            assertThat(payload.get("question").asText()).isEqualTo("what is the policy?");
            assertThat(payload.get("answered").asBoolean()).isTrue();
            assertThat(payload.get("retrievedDocumentIds").get(0).asText()).isEqualTo(documentId.toString());
        });
    }

    @Test
    void permissionChangedEventProducesRowRetrievableByDocument() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID principalId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        PermissionChangedEvent event = new PermissionChangedEvent(
                documentId, tenantId, principalId, AccessLevel.READ, PermissionChangeType.GRANTED, Instant.now());

        kafkaTemplate.send(Topics.PERMISSION_CHANGED, documentId.toString(), event).get();

        await().atMost(java.time.Duration.ofSeconds(30)).untilAsserted(() -> {
            PageResponse page = getPermissionChanges(tenantId, documentId);
            assertThat(page.content).hasSize(1);
            AuditRow row = page.content.getFirst();
            assertThat(row.eventType).isEqualTo("PERMISSION_CHANGE");
            assertThat(row.principalId).isEqualTo(principalId);
            assertThat(row.payload.get("accessLevel").asText()).isEqualTo("READ");
            assertThat(row.payload.get("changeType").asText()).isEqualTo("GRANTED");
        });
    }

    @Test
    void permissionSyncCompletedIsLoggedButWritesNoAuditRow() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        PermissionSyncCompletedEvent event = new PermissionSyncCompletedEvent(documentId, tenantId, 3, Instant.now());

        kafkaTemplate.send(Topics.PERMISSION_SYNC_COMPLETED, documentId.toString(), event).get();

        // Give the consumer a moment to process, then confirm no row landed
        // for this document - permission.sync.completed is correlation-only.
        Thread.sleep(3000);
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit.audit_log WHERE payload ->> 'documentId' = ?",
                Integer.class, documentId.toString());
        assertThat(count).isZero();
    }

    @Test
    void queryApiPaginatesNewestFirst() {
        UUID tenantId = UUID.randomUUID();
        UUID principalId = UUID.randomUUID();
        Instant base = Instant.now().minus(10, SECONDS);
        for (int i = 0; i < 3; i++) {
            insertQueryRow(tenantId, principalId, "question " + i, base.plusSeconds(i));
        }

        PageResponse page0 = getQueries(tenantId, principalId, 0, 2);
        assertThat(page0.content).hasSize(2);
        assertThat(page0.content.get(0).payload.get("question").asText()).isEqualTo("question 2");
        assertThat(page0.content.get(1).payload.get("question").asText()).isEqualTo("question 1");

        PageResponse page1 = getQueries(tenantId, principalId, 1, 2);
        assertThat(page1.content).hasSize(1);
        assertThat(page1.content.getFirst().payload.get("question").asText()).isEqualTo("question 0");
    }

    @Test
    void auditLogRejectsUpdateAndDeleteAtTheDatabaseLevel() {
        // Belt-and-suspenders check: even though the application never
        // exposes update/delete, a BEFORE UPDATE/DELETE trigger must refuse
        // them regardless of who connects - a plain REVOKE doesn't work here
        // since the connecting role owns the table, and Postgres owners
        // bypass ACL checks entirely (verified empirically before writing
        // the migration). The trigger's RAISE EXCEPTION has no assigned
        // SQLSTATE, so Spring can't categorize it and wraps it as
        // UncategorizedSQLException - still a hard failure, which is what
        // matters here.
        //
        // A row must exist first: an UPDATE/DELETE that matches zero rows
        // never fires a FOR EACH ROW trigger at all.
        UUID tenantId = seedOneRow();

        assertThatExceptionOfType(UncategorizedSQLException.class)
                .isThrownBy(() -> jdbcTemplate.execute(
                        "UPDATE audit.audit_log SET tenant_id = tenant_id WHERE tenant_id = '%s'".formatted(tenantId)))
                .withMessageContaining("append-only");
        assertThatExceptionOfType(UncategorizedSQLException.class)
                .isThrownBy(() -> jdbcTemplate.execute(
                        "DELETE FROM audit.audit_log WHERE tenant_id = '%s'".formatted(tenantId)))
                .withMessageContaining("append-only");
    }

    private UUID seedOneRow() {
        UUID tenantId = UUID.randomUUID();
        insertQueryRow(tenantId, UUID.randomUUID(), "trigger check", Instant.now());
        return tenantId;
    }

    // --- helpers ---

    private void insertQueryRow(UUID tenantId, UUID principalId, String question, Instant createdAt) {
        // The pgjdbc driver can't infer a SQL type for a bare java.time.Instant
        // parameter ("Can't infer the SQL type to use for an instance of
        // java.time.Instant") - convert to java.sql.Timestamp explicitly.
        jdbcTemplate.update("""
                INSERT INTO audit.audit_log (id, event_type, tenant_id, principal_id, payload, created_at)
                VALUES (?, 'QUERY', ?, ?, ?::jsonb, ?)
                """,
                UUID.randomUUID(), tenantId, principalId,
                "{\"question\":\"%s\"}".formatted(question), Timestamp.from(createdAt));
    }

    private PageResponse getQueries(UUID tenantId, UUID principalId) {
        return getQueries(tenantId, principalId, 0, 20);
    }

    private PageResponse getQueries(UUID tenantId, UUID principalId, int page, int size) {
        ResponseEntity<PageResponse> response = restTemplate.exchange(
                "/api/tenants/%s/audit/queries?principalId=%s&page=%d&size=%d"
                        .formatted(tenantId, principalId, page, size),
                HttpMethod.GET, HttpEntity.EMPTY, PageResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private PageResponse getPermissionChanges(UUID tenantId, UUID documentId) {
        ResponseEntity<PageResponse> response = restTemplate.exchange(
                "/api/tenants/%s/audit/permission-changes?documentId=%s".formatted(tenantId, documentId),
                HttpMethod.GET, HttpEntity.EMPTY, PageResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    record AuditRow(String eventType, UUID tenantId, UUID principalId, JsonNode payload) {
    }

    record PageResponse(List<AuditRow> content) {
    }
}
