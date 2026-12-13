package com.accessguard.retrieval.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Resolves the caller's full principal set: their own id plus every group
 * they belong to RIGHT NOW, read fresh from Postgres on every query. This is
 * the query-time half of the unexpanded-group design (Week 3, option B):
 * membership changes take effect on the member's next query with no vector
 * store re-sync, and the token can never serve stale group claims because it
 * carries none.
 */
@Component
public class PrincipalSetResolver {

    private final JdbcTemplate jdbcTemplate;

    public PrincipalSetResolver(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<UUID> resolve(AuthContext context) {
        // Defense in depth: the token's tenant claim must match what the
        // database says about this principal. A mismatch (or a principal
        // that no longer exists - e.g. deprovisioned after token issuance)
        // fails closed.
        UUID actualTenant = jdbcTemplate.query(
                        "SELECT tenant_id FROM identity.principals WHERE id = ?",
                        (rs, rowNum) -> rs.getObject("tenant_id", UUID.class),
                        context.principalId())
                .stream().findFirst().orElse(null);
        if (!context.tenantId().equals(actualTenant)) {
            throw new AccessDeniedException(
                    "Principal %s does not belong to tenant %s".formatted(
                            context.principalId(), context.tenantId()));
        }

        List<UUID> principalSet = new ArrayList<>();
        principalSet.add(context.principalId());
        principalSet.addAll(jdbcTemplate.query("""
                        SELECT group_id
                        FROM identity.group_memberships
                        WHERE member_id = ?
                        """,
                (rs, rowNum) -> rs.getObject("group_id", UUID.class),
                context.principalId()));
        return principalSet;
    }
}
