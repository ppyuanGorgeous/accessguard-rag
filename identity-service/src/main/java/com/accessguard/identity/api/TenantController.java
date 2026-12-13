package com.accessguard.identity.api;

import com.accessguard.identity.api.dto.CreateTenantRequest;
import com.accessguard.identity.api.dto.TenantResponse;
import com.accessguard.identity.domain.Tenant;
import com.accessguard.identity.service.TenantService;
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
@RequestMapping("/api/tenants")
class TenantController {

    private final TenantService tenantService;

    TenantController(TenantService tenantService) {
        this.tenantService = tenantService;
    }

    @PostMapping
    ResponseEntity<TenantResponse> create(@Valid @RequestBody CreateTenantRequest request) {
        Tenant tenant = tenantService.create(request.name());
        return ResponseEntity
                .created(URI.create("/api/tenants/" + tenant.getId()))
                .body(TenantResponse.from(tenant));
    }

    @GetMapping("/{tenantId}")
    TenantResponse get(@PathVariable UUID tenantId) {
        return TenantResponse.from(tenantService.get(tenantId));
    }

    @GetMapping
    List<TenantResponse> list() {
        return tenantService.list().stream().map(TenantResponse::from).toList();
    }
}
