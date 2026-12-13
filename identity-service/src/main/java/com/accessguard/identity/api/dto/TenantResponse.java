package com.accessguard.identity.api.dto;

import com.accessguard.identity.domain.Tenant;

import java.time.Instant;
import java.util.UUID;

public record TenantResponse(UUID id, String name, Instant createdAt) {

    public static TenantResponse from(Tenant tenant) {
        return new TenantResponse(tenant.getId(), tenant.getName(), tenant.getCreatedAt());
    }
}
