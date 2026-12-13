package com.accessguard.retrieval.api;

import com.accessguard.retrieval.auth.AuthContext;
import com.accessguard.retrieval.auth.PrincipalSetResolver;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Debug/demo endpoint: shows exactly which identity the token asserts and
 * which principal set the ACL filter would use for this caller, right now.
 */
@RestController
class MeController {

    private final PrincipalSetResolver principalSetResolver;

    MeController(PrincipalSetResolver principalSetResolver) {
        this.principalSetResolver = principalSetResolver;
    }

    @GetMapping("/api/me")
    MeResponse me(@AuthenticationPrincipal Jwt jwt) {
        AuthContext context = AuthContext.from(jwt);
        return new MeResponse(context.principalId(), context.tenantId(),
                principalSetResolver.resolve(context));
    }

    record MeResponse(UUID principalId, UUID tenantId, List<UUID> principalSet) {
    }
}
