package com.accessguard.identity.service;

import com.accessguard.identity.config.AuthProperties;
import com.accessguard.identity.domain.Principal;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Dev-only stand-in for a real IdP (Okta / Azure AD): this service plays the
 * token issuer so the demo has a genuine Bearer flow with signature
 * validation. Production swaps the shared HS256 secret for the IdP's JWKS
 * endpoint on the resource-server side - config, not code.
 *
 * Deliberately NOT in the token: group memberships. The token asserts who
 * you are; the database decides what you're in, resolved fresh on every
 * query by the retrieval service. Group claims in a token would make the
 * token TTL a membership-staleness window - the exact leak the unexpanded-
 * group design (Week 3, option B) exists to prevent.
 */
@Service
@EnableConfigurationProperties(AuthProperties.class)
public class TokenService {

    public static final String TENANT_CLAIM = "tenant_id";
    public static final String ISSUER = "accessguard-identity";

    private final PrincipalService principalService;
    private final AuthProperties authProperties;

    public TokenService(PrincipalService principalService, AuthProperties authProperties) {
        this.principalService = principalService;
        this.authProperties = authProperties;
    }

    public IssuedToken issueFor(UUID tenantId, UUID principalId) {
        // Tenant-scoped lookup: minting a token for a foreign tenant's
        // principal is impossible by construction (404).
        Principal principal = principalService.get(tenantId, principalId);
        Instant now = Instant.now();
        Instant expiresAt = now.plus(authProperties.tokenTtl());
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(principal.getId().toString())
                .claim(TENANT_CLAIM, principal.getTenantId().toString())
                .issuer(ISSUER)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(expiresAt))
                .build();
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
            jwt.sign(new MACSigner(authProperties.secret().getBytes(StandardCharsets.UTF_8)));
            return new IssuedToken(jwt.serialize(), expiresAt);
        } catch (JOSEException e) {
            throw new IllegalStateException("Failed to sign token - check accessguard.auth.secret length (>= 32 bytes)", e);
        }
    }

    public record IssuedToken(String token, Instant expiresAt) {
    }
}
