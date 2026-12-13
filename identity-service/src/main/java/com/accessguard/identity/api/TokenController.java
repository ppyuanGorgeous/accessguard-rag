package com.accessguard.identity.api;

import com.accessguard.identity.api.dto.TokenResponse;
import com.accessguard.identity.service.TokenService;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/tenants/{tenantId}/principals/{principalId}/token")
class TokenController {

    private final TokenService tokenService;

    TokenController(TokenService tokenService) {
        this.tokenService = tokenService;
    }

    @PostMapping
    TokenResponse issue(@PathVariable UUID tenantId, @PathVariable UUID principalId) {
        return TokenResponse.from(tokenService.issueFor(tenantId, principalId));
    }
}
