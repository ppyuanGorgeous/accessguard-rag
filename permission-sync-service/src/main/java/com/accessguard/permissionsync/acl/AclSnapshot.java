package com.accessguard.permissionsync.acl;

import java.util.List;

/** The complete ACL state to write onto every chunk of one document. */
public record AclSnapshot(List<String> allowedPrincipalIds, List<String> deniedPrincipalIds) {
}
