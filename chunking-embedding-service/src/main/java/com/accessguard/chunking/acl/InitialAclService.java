package com.accessguard.chunking.acl;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Resolves the ACL to stamp on chunks at embed time: the owner plus any
 * grants/denies already registered in identity's document_permissions
 * (read directly - same shared-database compromise as the status writes).
 * Group grants stay UNEXPANDED (the group id, not its members): membership
 * is resolved at query time, so it can never go stale in the index.
 *
 * Known small race: a grant landing while a document is mid-embed can be
 * missed here if the Permission Sync Service's update ran before the chunks
 * existed. Week 5's reconciliation job is the designed backstop for exactly
 * this window.
 */
@Service
public class InitialAclService {

    private final JdbcTemplate jdbcTemplate;

    public InitialAclService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public InitialAcl resolve(UUID documentId, UUID ownerPrincipalId) {
        List<String> allowed = new ArrayList<>();
        List<String> denied = new ArrayList<>();
        allowed.add(ownerPrincipalId.toString());
        jdbcTemplate.query("""
                        SELECT principal_id, access_level
                        FROM identity.document_permissions
                        WHERE document_id = ?
                        """,
                rs -> {
                    String principalId = rs.getObject("principal_id", UUID.class).toString();
                    if ("READ".equals(rs.getString("access_level"))) {
                        if (!allowed.contains(principalId)) {
                            allowed.add(principalId);
                        }
                    } else {
                        denied.add(principalId);
                    }
                },
                documentId);
        return new InitialAcl(List.copyOf(allowed), List.copyOf(denied));
    }
}
