package com.accessguard.permissionsync.acl;

import com.accessguard.events.AccessLevel;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Computes the ACL snapshot from the source-of-truth rows.
 *
 * Group grants are deliberately stored UNEXPANDED (the group's principal id,
 * not its member list): the retrieval service resolves a user's full
 * principal set (own id + current group ids) fresh at query time, so group
 * membership changes take effect on the member's next query with no re-sync.
 * Expanding members here would cache membership in the vector store with no
 * invalidation signal - a removed member would keep matching on their
 * personal id indefinitely, which is an access-revocation leak, not just
 * staleness.
 *
 * DENY overrides allow across all paths: the query's must_not clause matches
 * the user's whole principal set, so a deny reachable through any group (or
 * personally) blocks access even when an allow is reachable through another.
 */
@Component
public class AclResolver {

    public AclSnapshot resolve(UUID ownerPrincipalId, List<PermissionRecord> permissions) {
        List<String> allowed = permissions.stream()
                .filter(p -> p.accessLevel() == AccessLevel.READ)
                .map(p -> p.principalId().toString())
                .collect(java.util.stream.Collectors.toCollection(java.util.ArrayList::new));
        String owner = ownerPrincipalId.toString();
        if (!allowed.contains(owner)) {
            allowed.addFirst(owner);
        }
        List<String> denied = permissions.stream()
                .filter(p -> p.accessLevel() == AccessLevel.DENY)
                .map(p -> p.principalId().toString())
                .toList();
        return new AclSnapshot(List.copyOf(allowed), denied);
    }
}
