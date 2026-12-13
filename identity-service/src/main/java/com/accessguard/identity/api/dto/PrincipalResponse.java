package com.accessguard.identity.api.dto;

import com.accessguard.identity.domain.Principal;
import com.accessguard.identity.domain.PrincipalType;

import java.util.UUID;

public record PrincipalResponse(
        UUID id,
        UUID tenantId,
        PrincipalType type,
        String externalId,
        String displayName) {

    public static PrincipalResponse from(Principal principal) {
        return new PrincipalResponse(
                principal.getId(),
                principal.getTenantId(),
                principal.getType(),
                principal.getExternalId(),
                principal.getDisplayName());
    }
}
