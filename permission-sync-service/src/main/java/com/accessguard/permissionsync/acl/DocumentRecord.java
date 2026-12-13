package com.accessguard.permissionsync.acl;

import java.util.UUID;

public record DocumentRecord(UUID documentId, UUID tenantId, UUID ownerPrincipalId) {
}
