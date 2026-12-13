package com.accessguard.identity.api;

import com.accessguard.events.AccessLevel;
import com.accessguard.events.PermissionChangeType;
import com.accessguard.events.PermissionChangedEvent;
import com.accessguard.events.Topics;
import com.accessguard.identity.TestcontainersConfiguration;
import com.accessguard.identity.api.dto.CreatePrincipalRequest;
import com.accessguard.identity.api.dto.CreateTenantRequest;
import com.accessguard.identity.api.dto.GrantPermissionRequest;
import com.accessguard.identity.api.dto.PermissionResponse;
import com.accessguard.identity.api.dto.PrincipalResponse;
import com.accessguard.identity.api.dto.TenantResponse;
import com.accessguard.identity.domain.PrincipalType;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class DocumentPermissionApiIntegrationTest {

    private static final ParameterizedTypeReference<List<PermissionResponse>> PERMISSION_LIST =
            new ParameterizedTypeReference<>() {
            };

    @Autowired
    private TestRestTemplate restTemplate;

    // The container bean, not the spring.kafka.bootstrap-servers property:
    // @ServiceConnection wires the app without setting that property.
    @Autowired
    private KafkaContainer kafkaContainer;

    @Test
    void grantPublishesEventAndAppearsInList() {
        UUID tenantId = createTenant("Perm-T1");
        PrincipalResponse alice = createPrincipal(tenantId, PrincipalType.USER, "okta|perm-alice", "Alice");
        UUID documentId = UUID.randomUUID();

        try (Consumer<String, PermissionChangedEvent> consumer = newEventConsumer()) {
            consumer.subscribe(List.of(Topics.PERMISSION_CHANGED));

            ResponseEntity<PermissionResponse> granted = grant(tenantId, documentId, alice.id(), AccessLevel.READ);

            assertThat(granted.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(granted.getBody().accessLevel()).isEqualTo(AccessLevel.READ);
            assertThat(granted.getBody().grantedAt()).isNotNull();

            assertThat(listPermissions(tenantId, documentId))
                    .extracting(PermissionResponse::principalId, PermissionResponse::accessLevel)
                    .containsExactly(org.assertj.core.groups.Tuple.tuple(alice.id(), AccessLevel.READ));

            ConsumerRecord<String, PermissionChangedEvent> record = awaitEvent(consumer,
                    e -> documentId.equals(e.documentId()) && e.changeType() == PermissionChangeType.GRANTED);
            assertThat(record.key()).isEqualTo(documentId.toString());
            assertThat(record.value().tenantId()).isEqualTo(tenantId);
            assertThat(record.value().principalId()).isEqualTo(alice.id());
            assertThat(record.value().accessLevel()).isEqualTo(AccessLevel.READ);
            assertThat(record.value().occurredAt()).isNotNull();
        }
    }

    @Test
    void grantIsAnUpsertNotADuplicate() {
        UUID tenantId = createTenant("Perm-T2");
        PrincipalResponse bob = createPrincipal(tenantId, PrincipalType.USER, "okta|perm-bob", "Bob");
        UUID documentId = UUID.randomUUID();

        grant(tenantId, documentId, bob.id(), AccessLevel.READ);
        grant(tenantId, documentId, bob.id(), AccessLevel.DENY);

        List<PermissionResponse> permissions = listPermissions(tenantId, documentId);
        assertThat(permissions).hasSize(1);
        assertThat(permissions.getFirst().accessLevel()).isEqualTo(AccessLevel.DENY);
    }

    @Test
    void denyIsDistinctFromNotGranted() {
        UUID tenantId = createTenant("Perm-T3");
        PrincipalResponse group = createPrincipal(tenantId, PrincipalType.GROUP, "grp-perm", "Perm Group");
        PrincipalResponse carol = createPrincipal(tenantId, PrincipalType.USER, "okta|perm-carol", "Carol");
        UUID documentId = UUID.randomUUID();

        // Group-exception case: the group may read, Carol explicitly may not.
        grant(tenantId, documentId, group.id(), AccessLevel.READ);
        grant(tenantId, documentId, carol.id(), AccessLevel.DENY);

        List<PermissionResponse> permissions = listPermissions(tenantId, documentId);
        assertThat(permissions)
                .extracting(PermissionResponse::principalId, PermissionResponse::accessLevel)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(group.id(), AccessLevel.READ),
                        org.assertj.core.groups.Tuple.tuple(carol.id(), AccessLevel.DENY));
    }

    @Test
    void revokeRemovesGrantAndPublishesRevokedEvent() {
        UUID tenantId = createTenant("Perm-T4");
        PrincipalResponse dave = createPrincipal(tenantId, PrincipalType.USER, "okta|perm-dave", "Dave");
        UUID documentId = UUID.randomUUID();
        grant(tenantId, documentId, dave.id(), AccessLevel.READ);

        try (Consumer<String, PermissionChangedEvent> consumer = newEventConsumer()) {
            consumer.subscribe(List.of(Topics.PERMISSION_CHANGED));

            ResponseEntity<Void> revoked = revoke(tenantId, documentId, dave.id());
            assertThat(revoked.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
            assertThat(listPermissions(tenantId, documentId)).isEmpty();

            ConsumerRecord<String, PermissionChangedEvent> record = awaitEvent(consumer,
                    e -> documentId.equals(e.documentId()) && e.changeType() == PermissionChangeType.REVOKED);
            assertThat(record.value().principalId()).isEqualTo(dave.id());
            // The revoked event carries which level was removed.
            assertThat(record.value().accessLevel()).isEqualTo(AccessLevel.READ);

            // Idempotent: revoking again is still 204.
            assertThat(revoke(tenantId, documentId, dave.id()).getStatusCode())
                    .isEqualTo(HttpStatus.NO_CONTENT);
        }
    }

    @Test
    void grantToUnknownPrincipalReturns404() {
        UUID tenantId = createTenant("Perm-T5");

        ResponseEntity<ProblemDetail> response = restTemplate.exchange(
                permissionUrl(tenantId, UUID.randomUUID(), UUID.randomUUID()),
                HttpMethod.PUT,
                new HttpEntity<>(new GrantPermissionRequest(AccessLevel.READ)),
                ProblemDetail.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void grantToPrincipalFromAnotherTenantReturns404() {
        UUID tenantA = createTenant("Perm-T6a");
        UUID tenantB = createTenant("Perm-T6b");
        PrincipalResponse foreign = createPrincipal(tenantB, PrincipalType.USER, "okta|perm-eve", "Eve");

        ResponseEntity<ProblemDetail> response = restTemplate.exchange(
                permissionUrl(tenantA, UUID.randomUUID(), foreign.id()),
                HttpMethod.PUT,
                new HttpEntity<>(new GrantPermissionRequest(AccessLevel.DENY)),
                ProblemDetail.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void missingAccessLevelReturns400() {
        UUID tenantId = createTenant("Perm-T7");
        PrincipalResponse frank = createPrincipal(tenantId, PrincipalType.USER, "okta|perm-frank", "Frank");

        ResponseEntity<ProblemDetail> response = restTemplate.exchange(
                permissionUrl(tenantId, UUID.randomUUID(), frank.id()),
                HttpMethod.PUT,
                new HttpEntity<>(new GrantPermissionRequest(null)),
                ProblemDetail.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    // --- helpers ---

    private UUID createTenant(String name) {
        return restTemplate.postForObject("/api/tenants", new CreateTenantRequest(name), TenantResponse.class).id();
    }

    private PrincipalResponse createPrincipal(UUID tenantId, PrincipalType type, String externalId, String displayName) {
        return restTemplate.postForObject(
                "/api/tenants/%s/principals".formatted(tenantId),
                new CreatePrincipalRequest(type, externalId, displayName),
                PrincipalResponse.class);
    }

    private String permissionUrl(UUID tenantId, UUID documentId, UUID principalId) {
        return "/api/tenants/%s/documents/%s/permissions/%s".formatted(tenantId, documentId, principalId);
    }

    private ResponseEntity<PermissionResponse> grant(UUID tenantId, UUID documentId, UUID principalId,
                                                     AccessLevel level) {
        return restTemplate.exchange(
                permissionUrl(tenantId, documentId, principalId),
                HttpMethod.PUT,
                new HttpEntity<>(new GrantPermissionRequest(level)),
                PermissionResponse.class);
    }

    private ResponseEntity<Void> revoke(UUID tenantId, UUID documentId, UUID principalId) {
        return restTemplate.exchange(
                permissionUrl(tenantId, documentId, principalId),
                HttpMethod.DELETE, HttpEntity.EMPTY, Void.class);
    }

    private List<PermissionResponse> listPermissions(UUID tenantId, UUID documentId) {
        return restTemplate.exchange(
                "/api/tenants/%s/documents/%s/permissions".formatted(tenantId, documentId),
                HttpMethod.GET, HttpEntity.EMPTY, PERMISSION_LIST).getBody();
    }

    private Consumer<String, PermissionChangedEvent> newEventConsumer() {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaContainer.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        return new DefaultKafkaConsumerFactory<>(
                props,
                new StringDeserializer(),
                new JsonDeserializer<>(PermissionChangedEvent.class, false))
                .createConsumer();
    }

    private ConsumerRecord<String, PermissionChangedEvent> awaitEvent(
            Consumer<String, PermissionChangedEvent> consumer,
            Predicate<PermissionChangedEvent> matcher) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (Instant.now().isBefore(deadline)) {
            ConsumerRecords<String, PermissionChangedEvent> records = consumer.poll(Duration.ofMillis(500));
            for (ConsumerRecord<String, PermissionChangedEvent> record : records) {
                if (record.value() != null && matcher.test(record.value())) {
                    return record;
                }
            }
        }
        return fail("No matching %s event within 30s".formatted(Topics.PERMISSION_CHANGED));
    }
}
