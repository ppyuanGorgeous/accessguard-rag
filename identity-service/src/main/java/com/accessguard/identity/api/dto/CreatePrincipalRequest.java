package com.accessguard.identity.api.dto;

import com.accessguard.identity.domain.PrincipalType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public record CreatePrincipalRequest(
        @NotNull PrincipalType type,
        @NotBlank String externalId,
        @NotBlank String displayName) {
}
