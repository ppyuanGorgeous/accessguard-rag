package com.accessguard.identity.repository;

import com.accessguard.identity.domain.Principal;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PrincipalRepository extends JpaRepository<Principal, UUID> {

    List<Principal> findByTenantId(UUID tenantId);

    Optional<Principal> findByIdAndTenantId(UUID id, UUID tenantId);

    boolean existsByTenantIdAndExternalId(UUID tenantId, String externalId);
}
