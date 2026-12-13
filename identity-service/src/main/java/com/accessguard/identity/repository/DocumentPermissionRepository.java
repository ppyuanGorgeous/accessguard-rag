package com.accessguard.identity.repository;

import com.accessguard.identity.domain.DocumentPermission;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DocumentPermissionRepository extends JpaRepository<DocumentPermission, UUID> {

    Optional<DocumentPermission> findByDocumentIdAndPrincipalId(UUID documentId, UUID principalId);

    List<DocumentPermission> findByDocumentId(UUID documentId);

    long deleteByDocumentIdAndPrincipalId(UUID documentId, UUID principalId);
}
