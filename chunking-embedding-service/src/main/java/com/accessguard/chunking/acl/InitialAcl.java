package com.accessguard.chunking.acl;

import java.util.List;

/** ACL state written onto chunks at embed time. */
public record InitialAcl(List<String> allowedPrincipalIds, List<String> deniedPrincipalIds) {
}
