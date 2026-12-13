package com.accessguard.identity.api;

import com.accessguard.identity.api.dto.CreatePrincipalRequest;
import com.accessguard.identity.api.dto.PrincipalResponse;
import com.accessguard.identity.domain.Principal;
import com.accessguard.identity.service.PrincipalService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/tenants/{tenantId}/principals")
class PrincipalController {

    private final PrincipalService principalService;

    PrincipalController(PrincipalService principalService) {
        this.principalService = principalService;
    }

    @PostMapping
    ResponseEntity<PrincipalResponse> create(@PathVariable UUID tenantId,
                                             @Valid @RequestBody CreatePrincipalRequest request) {
        Principal principal = principalService.create(
                tenantId, request.type(), request.externalId(), request.displayName());
        URI location = URI.create("/api/tenants/%s/principals/%s".formatted(tenantId, principal.getId()));
        return ResponseEntity.created(location).body(PrincipalResponse.from(principal));
    }

    @GetMapping("/{principalId}")
    PrincipalResponse get(@PathVariable UUID tenantId, @PathVariable UUID principalId) {
        return PrincipalResponse.from(principalService.get(tenantId, principalId));
    }

    @GetMapping
    List<PrincipalResponse> list(@PathVariable UUID tenantId) {
        return principalService.list(tenantId).stream().map(PrincipalResponse::from).toList();
    }
}
