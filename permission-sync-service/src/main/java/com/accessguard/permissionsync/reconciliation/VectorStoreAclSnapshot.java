package com.accessguard.permissionsync.reconciliation;

import java.util.List;
import java.util.UUID;

/** One document's ACL arrays as currently stored across its chunks in the vector store. */
public record VectorStoreAclSnapshot(UUID documentId, List<String> allowedPrincipalIds, List<String> deniedPrincipalIds) {
}
