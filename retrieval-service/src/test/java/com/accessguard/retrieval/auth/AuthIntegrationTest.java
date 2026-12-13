package com.accessguard.retrieval.auth;

import com.accessguard.retrieval.TestTokens;
import com.accessguard.retrieval.TestcontainersConfiguration;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class AuthIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Value("${accessguard.auth.secret}")
    private String secret;

    @Test
    void requestWithoutTokenIsRejectedWith401() {
        ResponseEntity<String> response = restTemplate.getForEntity("/api/me", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void tokenSignedWithWrongKeyIsRejectedWith401() {
        String forged = TestTokens.issue(
                "wrong-secret-wrong-secret-wrong-secret-123", UUID.randomUUID(), UUID.randomUUID());

        ResponseEntity<String> response = call("/api/me", forged, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void validTokenResolvesSelfPlusCurrentGroups() {
        UUID tenantId = seedTenant();
        UUID alice = seedPrincipal(tenantId, "USER");
        UUID engineering = seedPrincipal(tenantId, "GROUP");
        UUID finance = seedPrincipal(tenantId, "GROUP");
        seedMembership(engineering, alice);
        seedMembership(finance, alice);

        ResponseEntity<JsonNode> response = call(
                "/api/me", TestTokens.issue(secret, alice, tenantId), JsonNode.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody().get("principalId").asText()).isEqualTo(alice.toString());
        assertThat(response.getBody().get("tenantId").asText()).isEqualTo(tenantId.toString());
        assertThat(response.getBody().get("principalSet")).hasSize(3);
        assertThat(response.getBody().get("principalSet").toString())
                .contains(alice.toString(), engineering.toString(), finance.toString());
    }

    @Test
    void membershipChangeIsVisibleOnTheVeryNextRequest() {
        UUID tenantId = seedTenant();
        UUID bob = seedPrincipal(tenantId, "USER");
        UUID group = seedPrincipal(tenantId, "GROUP");
        String token = TestTokens.issue(secret, bob, tenantId);

        ResponseEntity<JsonNode> before = call("/api/me", token, JsonNode.class);
        assertThat(before.getBody().get("principalSet")).hasSize(1);

        // Same token, no re-issue: the group appears because membership is
        // resolved from the database per request, never from token claims.
        seedMembership(group, bob);
        ResponseEntity<JsonNode> after = call("/api/me", token, JsonNode.class);
        assertThat(after.getBody().get("principalSet")).hasSize(2);
        assertThat(after.getBody().get("principalSet").toString()).contains(group.toString());
    }

    @Test
    void tokenWithMismatchedTenantIsRejectedWith403() {
        UUID tenantA = seedTenant();
        UUID tenantB = seedTenant();
        UUID alice = seedPrincipal(tenantA, "USER");

        // Correctly signed, but claims a tenant the principal is not in.
        String crossTenantToken = TestTokens.issue(secret, alice, tenantB);

        ResponseEntity<String> response = call("/api/me", crossTenantToken, String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void tokenForNonexistentPrincipalIsRejectedWith403() {
        String orphanToken = TestTokens.issue(secret, UUID.randomUUID(), seedTenant());

        ResponseEntity<String> response = call("/api/me", orphanToken, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    // --- helpers ---

    private <T> ResponseEntity<T> call(String url, String token, Class<T> type) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), type);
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
}
