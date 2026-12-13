package com.accessguard.identity.api.dto;

import com.accessguard.events.AccessLevel;
import com.accessguard.identity.domain.DocumentPermission;

import java.time.Instant;
import java.util.UUID;

public record PermissionResponse(
        UUID documentId,
        UUID principalId,
        AccessLevel accessLevel,
        Instant grantedAt) {

    public static PermissionResponse from(DocumentPermission permission) {
        return new PermissionResponse(
                permission.getDocumentId(),
                permission.getPrincipalId(),
                permission.getAccessLevel(),
                permission.getGrantedAt());
    }
}
