package com.accessguard.retrieval.auth;

import org.springframework.security.oauth2.jwt.Jwt;

import java.util.UUID;

/** The verified identity claims from the bearer token: who is asking. */
public record AuthContext(UUID principalId, UUID tenantId) {

    public static final String TENANT_CLAIM = "tenant_id";

    public static AuthContext from(Jwt jwt) {
        return new AuthContext(
                UUID.fromString(jwt.getSubject()),
                UUID.fromString(jwt.getClaimAsString(TENANT_CLAIM)));
    }
}
