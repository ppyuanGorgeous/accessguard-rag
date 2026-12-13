package com.accessguard.identity.service;

import com.accessguard.identity.domain.Tenant;
import com.accessguard.identity.repository.TenantRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class TenantService {

    private final TenantRepository tenantRepository;

    public TenantService(TenantRepository tenantRepository) {
        this.tenantRepository = tenantRepository;
    }

    @Transactional
    public Tenant create(String name) {
        return tenantRepository.save(new Tenant(name));
    }

    public Tenant get(UUID tenantId) {
        return tenantRepository.findById(tenantId)
                .orElseThrow(() -> new ResourceNotFoundException("Tenant %s not found".formatted(tenantId)));
    }

    public List<Tenant> list() {
        return tenantRepository.findAll();
    }

    public void requireExists(UUID tenantId) {
        if (!tenantRepository.existsById(tenantId)) {
            throw new ResourceNotFoundException("Tenant %s not found".formatted(tenantId));
        }
    }
}
