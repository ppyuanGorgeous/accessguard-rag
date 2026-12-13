package com.accessguard.identity.service;

import com.accessguard.identity.domain.Principal;
import com.accessguard.identity.domain.PrincipalType;
import com.accessguard.identity.repository.PrincipalRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class PrincipalService {

    private final PrincipalRepository principalRepository;
    private final TenantService tenantService;

    public PrincipalService(PrincipalRepository principalRepository, TenantService tenantService) {
        this.principalRepository = principalRepository;
        this.tenantService = tenantService;
    }

    @Transactional
    public Principal create(UUID tenantId, PrincipalType type, String externalId, String displayName) {
        tenantService.requireExists(tenantId);
        // Pre-check for a clean 409; the unique constraint on
        // (tenant_id, external_id) remains the backstop under concurrency.
        if (principalRepository.existsByTenantIdAndExternalId(tenantId, externalId)) {
            throw new DuplicateExternalIdException(
                    "Principal with external id '%s' already exists in tenant %s".formatted(externalId, tenantId));
        }
        return principalRepository.save(new Principal(tenantId, type, externalId, displayName));
    }

    public Principal get(UUID tenantId, UUID principalId) {
        return principalRepository.findByIdAndTenantId(principalId, tenantId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Principal %s not found in tenant %s".formatted(principalId, tenantId)));
    }

    public List<Principal> list(UUID tenantId) {
        tenantService.requireExists(tenantId);
        return principalRepository.findByTenantId(tenantId);
    }
}
