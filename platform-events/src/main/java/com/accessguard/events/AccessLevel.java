package com.accessguard.events;

/**
 * Explicit DENY is distinct from "no grant": it exists for the
 * group-exception case (a group may read, but one member must not) and always
 * overrides any allow at query time, whichever path it is reachable through.
 */
public enum AccessLevel {
    READ,
    DENY
}
