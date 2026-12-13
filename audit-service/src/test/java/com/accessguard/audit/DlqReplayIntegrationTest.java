package com.accessguard.audit;

import com.accessguard.events.AccessLevel;
import com.accessguard.events.PermissionChangeType;
import com.accessguard.events.PermissionChangedEvent;
import com.accessguard.events.PermissionSyncFailedEvent;
import com.accessguard.events.Topics;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class DlqReplayIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void replayRepublishesTriggerAndRecordsReplay() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID principalId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        PermissionChangedEvent trigger = new PermissionChangedEvent(
                documentId, tenantId, principalId, AccessLevel.READ, PermissionChangeType.GRANTED, Instant.now());
        PermissionSyncFailedEvent failure = new PermissionSyncFailedEvent(trigger, "OpenSearch unavailable", 3, Instant.now());

        kafkaTemplate.send(Topics.PERMISSION_SYNC_DLQ, documentId.toString(), failure).get();

        AtomicReference<UUID> auditLogId = new AtomicReference<>();
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            PageResponse page = getSyncFailures(tenantId);
            assertThat(page.content()).hasSize(1);
            auditLogId.set(page.content().getFirst().id());
        });

        ResponseEntity<Void> replayResponse = restTemplate.postForEntity(
                "/api/tenants/%s/audit/sync-failures/%s/replay".formatted(tenantId, auditLogId.get()),
                null, Void.class);
        assertThat(replayResponse.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);

        // The republished permission.changed event round-trips through
        // audit-service's own onPermissionChanged listener, so a real
        // PERMISSION_CHANGE row is the proof the replay actually reached Kafka.
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            PageResponse changes = getPermissionChanges(tenantId, documentId);
            assertThat(changes.content()).hasSize(1);
            assertThat(changes.content().getFirst().payload().get("changeType").asText()).isEqualTo("GRANTED");
        });

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            Integer count = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM audit.audit_log WHERE event_type = 'SYNC_REPLAYED' AND tenant_id = ?",
                    Integer.class, tenantId);
            assertThat(count).isEqualTo(1);
        });
    }

    @Test
    void replayOfUnknownIdReturnsNotFound() {
        ResponseEntity<String> response = restTemplate.postForEntity(
                "/api/tenants/%s/audit/sync-failures/%s/replay".formatted(UUID.randomUUID(), UUID.randomUUID()),
                null, String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void syncFailuresEndpointListsRecordedFailures() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        PermissionChangedEvent trigger = new PermissionChangedEvent(
                documentId, tenantId, UUID.randomUUID(), AccessLevel.READ, PermissionChangeType.REVOKED, Instant.now());
        PermissionSyncFailedEvent failure = new PermissionSyncFailedEvent(trigger, "timeout", 3, Instant.now());

        kafkaTemplate.send(Topics.PERMISSION_SYNC_DLQ, documentId.toString(), failure).get();

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            PageResponse page = getSyncFailures(tenantId);
            assertThat(page.content()).hasSize(1);
            assertThat(page.content().getFirst().eventType()).isEqualTo("SYNC_FAILURE");
            assertThat(page.content().getFirst().payload().get("failureReason").asText()).isEqualTo("timeout");
        });
    }

    private PageResponse getSyncFailures(UUID tenantId) {
        ResponseEntity<PageResponse> response = restTemplate.exchange(
                "/api/tenants/%s/audit/sync-failures".formatted(tenantId),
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

    record AuditRow(UUID id, String eventType, UUID tenantId, UUID principalId, JsonNode payload) {
    }

    record PageResponse(List<AuditRow> content) {
    }
}
