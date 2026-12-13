package com.accessguard.permissionsync.acl;

import com.accessguard.events.AccessLevel;

import java.util.UUID;

public record PermissionRecord(UUID principalId, AccessLevel accessLevel) {
}
