package com.accessguard.identity.api;

import com.accessguard.identity.TestcontainersConfiguration;
import com.accessguard.identity.api.dto.CreatePrincipalRequest;
import com.accessguard.identity.api.dto.CreateTenantRequest;
import com.accessguard.identity.api.dto.PrincipalResponse;
import com.accessguard.identity.api.dto.TenantResponse;
import com.accessguard.identity.domain.PrincipalType;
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

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class IdentityApiIntegrationTest {

    private static final ParameterizedTypeReference<List<PrincipalResponse>> PRINCIPAL_LIST =
            new ParameterizedTypeReference<>() {
            };

    @Autowired
    private TestRestTemplate restTemplate;

    // --- tenants ---

    @Test
    void createsAndFetchesTenant() {
        ResponseEntity<TenantResponse> created = restTemplate.postForEntity(
                "/api/tenants", new CreateTenantRequest("Acme Corp"), TenantResponse.class);

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getHeaders().getLocation()).isNotNull();
        TenantResponse tenant = created.getBody();
        assertThat(tenant.id()).isNotNull();
        assertThat(tenant.name()).isEqualTo("Acme Corp");
        assertThat(tenant.createdAt()).isNotNull();

        TenantResponse fetched = restTemplate.getForObject(
                "/api/tenants/" + tenant.id(), TenantResponse.class);
        assertThat(fetched).isEqualTo(tenant);
    }

    @Test
    void unknownTenantReturns404() {
        ResponseEntity<ProblemDetail> response = restTemplate.getForEntity(
                "/api/tenants/" + UUID.randomUUID(), ProblemDetail.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void blankTenantNameReturns400() {
        ResponseEntity<ProblemDetail> response = restTemplate.postForEntity(
                "/api/tenants", new CreateTenantRequest("  "), ProblemDetail.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getDetail()).contains("name");
    }

    // --- principals ---

    @Test
    void createsAndListsPrincipalsWithinTenant() {
        UUID tenantId = createTenant("Tenant-P1");

        PrincipalResponse user = createPrincipal(tenantId, PrincipalType.USER, "okta|alice", "Alice");
        PrincipalResponse group = createPrincipal(tenantId, PrincipalType.GROUP, "grp-eng", "Engineering");

        assertThat(user.tenantId()).isEqualTo(tenantId);
        assertThat(user.type()).isEqualTo(PrincipalType.USER);

        ResponseEntity<List<PrincipalResponse>> listed = restTemplate.exchange(
                "/api/tenants/%s/principals".formatted(tenantId),
                HttpMethod.GET, HttpEntity.EMPTY, PRINCIPAL_LIST);
        assertThat(listed.getBody()).containsExactlyInAnyOrder(user, group);
    }

    @Test
    void duplicateExternalIdInSameTenantReturns409() {
        UUID tenantId = createTenant("Tenant-P2");
        createPrincipal(tenantId, PrincipalType.USER, "okta|bob", "Bob");

        ResponseEntity<ProblemDetail> duplicate = restTemplate.postForEntity(
                "/api/tenants/%s/principals".formatted(tenantId),
                new CreatePrincipalRequest(PrincipalType.USER, "okta|bob", "Bobby"),
                ProblemDetail.class);

        assertThat(duplicate.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(duplicate.getBody().getDetail()).contains("okta|bob");
    }

    @Test
    void sameExternalIdInDifferentTenantsIsAllowed() {
        UUID tenantA = createTenant("Tenant-P3a");
        UUID tenantB = createTenant("Tenant-P3b");

        PrincipalResponse inA = createPrincipal(tenantA, PrincipalType.USER, "okta|carol", "Carol");
        PrincipalResponse inB = createPrincipal(tenantB, PrincipalType.USER, "okta|carol", "Carol");

        assertThat(inA.id()).isNotEqualTo(inB.id());
    }

    @Test
    void creatingPrincipalInUnknownTenantReturns404() {
        ResponseEntity<ProblemDetail> response = restTemplate.postForEntity(
                "/api/tenants/%s/principals".formatted(UUID.randomUUID()),
                new CreatePrincipalRequest(PrincipalType.USER, "okta|dave", "Dave"),
                ProblemDetail.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void blankExternalIdReturns400() {
        UUID tenantId = createTenant("Tenant-P4");

        ResponseEntity<ProblemDetail> response = restTemplate.postForEntity(
                "/api/tenants/%s/principals".formatted(tenantId),
                new CreatePrincipalRequest(PrincipalType.USER, "", "Eve"),
                ProblemDetail.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getDetail()).contains("externalId");
    }

    // --- group memberships ---

    @Test
    void addsListsAndRemovesGroupMemberIdempotently() {
        UUID tenantId = createTenant("Tenant-G1");
        PrincipalResponse group = createPrincipal(tenantId, PrincipalType.GROUP, "grp-legal", "Legal");
        PrincipalResponse member = createPrincipal(tenantId, PrincipalType.USER, "okta|frank", "Frank");
        String memberUrl = membershipUrl(tenantId, group.id(), member.id());

        assertThat(put(memberUrl).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        // Retrying the same PUT must succeed, not fail on the duplicate key.
        assertThat(put(memberUrl).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<List<PrincipalResponse>> members = restTemplate.exchange(
                membersUrl(tenantId, group.id()), HttpMethod.GET, HttpEntity.EMPTY, PRINCIPAL_LIST);
        assertThat(members.getBody()).containsExactly(member);

        assertThat(delete(memberUrl).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        // Deleting an absent membership is also a safe no-op.
        assertThat(delete(memberUrl).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        ResponseEntity<List<PrincipalResponse>> afterRemoval = restTemplate.exchange(
                membersUrl(tenantId, group.id()), HttpMethod.GET, HttpEntity.EMPTY, PRINCIPAL_LIST);
        assertThat(afterRemoval.getBody()).isEmpty();
    }

    @Test
    void addingGroupAsMemberReturns400() {
        UUID tenantId = createTenant("Tenant-G2");
        PrincipalResponse parent = createPrincipal(tenantId, PrincipalType.GROUP, "grp-parent", "Parent");
        PrincipalResponse child = createPrincipal(tenantId, PrincipalType.GROUP, "grp-child", "Child");

        ResponseEntity<ProblemDetail> response = putForProblem(membershipUrl(tenantId, parent.id(), child.id()));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getDetail()).contains("nested groups are not supported");
    }

    @Test
    void addingMemberToNonGroupReturns400() {
        UUID tenantId = createTenant("Tenant-G3");
        PrincipalResponse notAGroup = createPrincipal(tenantId, PrincipalType.USER, "okta|grace", "Grace");
        PrincipalResponse member = createPrincipal(tenantId, PrincipalType.USER, "okta|heidi", "Heidi");

        ResponseEntity<ProblemDetail> response = putForProblem(membershipUrl(tenantId, notAGroup.id(), member.id()));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody().getDetail()).contains("not a GROUP");
    }

    @Test
    void crossTenantMembershipReturns404() {
        UUID tenantA = createTenant("Tenant-G4a");
        UUID tenantB = createTenant("Tenant-G4b");
        PrincipalResponse group = createPrincipal(tenantA, PrincipalType.GROUP, "grp-a", "Group A");
        PrincipalResponse foreignUser = createPrincipal(tenantB, PrincipalType.USER, "okta|ivan", "Ivan");

        ResponseEntity<ProblemDetail> response = putForProblem(membershipUrl(tenantA, group.id(), foreignUser.id()));

        // The foreign principal must be invisible inside tenant A, not merely rejected.
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    // --- helpers ---

    private UUID createTenant(String name) {
        return restTemplate.postForObject("/api/tenants", new CreateTenantRequest(name), TenantResponse.class).id();
    }

    private PrincipalResponse createPrincipal(UUID tenantId, PrincipalType type, String externalId, String displayName) {
        ResponseEntity<PrincipalResponse> response = restTemplate.postForEntity(
                "/api/tenants/%s/principals".formatted(tenantId),
                new CreatePrincipalRequest(type, externalId, displayName),
                PrincipalResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody();
    }

    private String membershipUrl(UUID tenantId, UUID groupId, UUID memberId) {
        return "/api/tenants/%s/groups/%s/members/%s".formatted(tenantId, groupId, memberId);
    }

    private String membersUrl(UUID tenantId, UUID groupId) {
        return "/api/tenants/%s/groups/%s/members".formatted(tenantId, groupId);
    }

    private ResponseEntity<Void> put(String url) {
        return restTemplate.exchange(url, HttpMethod.PUT, HttpEntity.EMPTY, Void.class);
    }

    private ResponseEntity<ProblemDetail> putForProblem(String url) {
        return restTemplate.exchange(url, HttpMethod.PUT, HttpEntity.EMPTY, ProblemDetail.class);
    }

    private ResponseEntity<Void> delete(String url) {
        return restTemplate.exchange(url, HttpMethod.DELETE, HttpEntity.EMPTY, Void.class);
    }
}
