package com.accessguard.identity.api;

import com.accessguard.identity.TestcontainersConfiguration;
import com.accessguard.identity.api.dto.CreatePrincipalRequest;
import com.accessguard.identity.api.dto.CreateTenantRequest;
import com.accessguard.identity.api.dto.PrincipalResponse;
import com.accessguard.identity.api.dto.TenantResponse;
import com.accessguard.identity.api.dto.TokenResponse;
import com.accessguard.identity.domain.PrincipalType;
import com.accessguard.identity.service.TokenService;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.SignedJWT;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class TokenApiIntegrationTest {

    @Autowired
    private TestRestTemplate restTemplate;

    @Value("${accessguard.auth.secret}")
    private String signingSecret;

    @Test
    void issuesVerifiableTokenWithIdentityClaimsOnly() throws Exception {
        UUID tenantId = restTemplate.postForObject(
                "/api/tenants", new CreateTenantRequest("Token-T1"), TenantResponse.class).id();
        PrincipalResponse alice = restTemplate.postForObject(
                "/api/tenants/%s/principals".formatted(tenantId),
                new CreatePrincipalRequest(PrincipalType.USER, "okta|token-alice", "Alice"),
                PrincipalResponse.class);

        TokenResponse response = restTemplate.postForObject(
                "/api/tenants/%s/principals/%s/token".formatted(tenantId, alice.id()),
                null, TokenResponse.class);

        assertThat(response.tokenType()).isEqualTo("Bearer");
        assertThat(response.expiresAt()).isAfter(Instant.now());

        SignedJWT jwt = SignedJWT.parse(response.token());
        assertThat(jwt.verify(new MACVerifier(signingSecret.getBytes(StandardCharsets.UTF_8)))).isTrue();
        assertThat(jwt.getJWTClaimsSet().getSubject()).isEqualTo(alice.id().toString());
        assertThat(jwt.getJWTClaimsSet().getStringClaim(TokenService.TENANT_CLAIM))
                .isEqualTo(tenantId.toString());
        assertThat(jwt.getJWTClaimsSet().getIssuer()).isEqualTo(TokenService.ISSUER);
        // Deliberately no group claims: membership is resolved fresh at query
        // time so it can never go stale inside a token's lifetime.
        assertThat(jwt.getJWTClaimsSet().getClaim("group_ids")).isNull();
    }

    @Test
    void refusesTokenForUnknownPrincipal() {
        UUID tenantId = restTemplate.postForObject(
                "/api/tenants", new CreateTenantRequest("Token-T2"), TenantResponse.class).id();

        ResponseEntity<ProblemDetail> response = restTemplate.postForEntity(
                "/api/tenants/%s/principals/%s/token".formatted(tenantId, UUID.randomUUID()),
                null, ProblemDetail.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void refusesTokenForPrincipalFromAnotherTenant() {
        UUID tenantA = restTemplate.postForObject(
                "/api/tenants", new CreateTenantRequest("Token-T3a"), TenantResponse.class).id();
        UUID tenantB = restTemplate.postForObject(
                "/api/tenants", new CreateTenantRequest("Token-T3b"), TenantResponse.class).id();
        PrincipalResponse foreign = restTemplate.postForObject(
                "/api/tenants/%s/principals".formatted(tenantB),
                new CreatePrincipalRequest(PrincipalType.USER, "okta|token-eve", "Eve"),
                PrincipalResponse.class);

        ResponseEntity<ProblemDetail> response = restTemplate.postForEntity(
                "/api/tenants/%s/principals/%s/token".formatted(tenantA, foreign.id()),
                null, ProblemDetail.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
