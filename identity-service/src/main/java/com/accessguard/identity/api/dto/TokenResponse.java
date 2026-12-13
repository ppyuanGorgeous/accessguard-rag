package com.accessguard.identity.api.dto;

import com.accessguard.identity.service.TokenService;

import java.time.Instant;

public record TokenResponse(String token, String tokenType, Instant expiresAt) {

    public static TokenResponse from(TokenService.IssuedToken issued) {
        return new TokenResponse(issued.token(), "Bearer", issued.expiresAt());
    }
}
