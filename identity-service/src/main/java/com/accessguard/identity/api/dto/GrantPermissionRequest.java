package com.accessguard.identity.api.dto;

import com.accessguard.events.AccessLevel;
import jakarta.validation.constraints.NotNull;

public record GrantPermissionRequest(@NotNull AccessLevel accessLevel) {
}
