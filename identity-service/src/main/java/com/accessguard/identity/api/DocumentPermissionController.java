package com.accessguard.identity.api;

import com.accessguard.identity.api.dto.GrantPermissionRequest;
import com.accessguard.identity.api.dto.PermissionResponse;
import com.accessguard.identity.service.DocumentPermissionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/tenants/{tenantId}/documents/{documentId}/permissions")
class DocumentPermissionController {

    private final DocumentPermissionService permissionService;

    DocumentPermissionController(DocumentPermissionService permissionService) {
        this.permissionService = permissionService;
    }

    /** Idempotent upsert: granting a new level replaces the existing one. */
    @PutMapping("/{principalId}")
    PermissionResponse grant(@PathVariable UUID tenantId,
                             @PathVariable UUID documentId,
                             @PathVariable UUID principalId,
                             @Valid @RequestBody GrantPermissionRequest request) {
        return PermissionResponse.from(
                permissionService.grant(tenantId, documentId, principalId, request.accessLevel()));
    }

    /** Idempotent: revoking an absent grant is a no-op. */
    @DeleteMapping("/{principalId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@PathVariable UUID tenantId,
                @PathVariable UUID documentId,
                @PathVariable UUID principalId) {
        permissionService.revoke(tenantId, documentId, principalId);
    }

    @GetMapping
    List<PermissionResponse> list(@PathVariable UUID tenantId, @PathVariable UUID documentId) {
        return permissionService.list(tenantId, documentId).stream()
                .map(PermissionResponse::from)
                .toList();
    }
}
