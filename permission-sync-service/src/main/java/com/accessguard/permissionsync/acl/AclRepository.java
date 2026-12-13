package com.accessguard.permissionsync.acl;

import com.accessguard.events.AccessLevel;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Read-only view over the source of truth: the identity schema (permissions)
 * and the documents schema (owner). Direct cross-schema reads are the agreed
 * shared-database compromise - the event that triggers a sync is never
 * trusted as data, only these tables are.
 */
@Repository
public class AclRepository {

    private final JdbcTemplate jdbcTemplate;

    public AclRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<DocumentRecord> findDocument(UUID documentId) {
        return jdbcTemplate.query("""
                        SELECT id, tenant_id, owner_principal_id
                        FROM documents.documents
                        WHERE id = ?
                        """,
                (rs, rowNum) -> new DocumentRecord(
                        rs.getObject("id", UUID.class),
                        rs.getObject("tenant_id", UUID.class),
                        rs.getObject("owner_principal_id", UUID.class)),
                documentId).stream().findFirst();
    }

    public List<PermissionRecord> findPermissions(UUID documentId) {
        return jdbcTemplate.query("""
                        SELECT principal_id, access_level
                        FROM identity.document_permissions
                        WHERE document_id = ?
                        """,
                (rs, rowNum) -> new PermissionRecord(
                        rs.getObject("principal_id", UUID.class),
                        AccessLevel.valueOf(rs.getString("access_level"))),
                documentId);
    }
}
