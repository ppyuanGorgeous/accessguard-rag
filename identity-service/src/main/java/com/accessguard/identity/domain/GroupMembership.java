package com.accessguard.identity.domain;

import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "group_memberships")
public class GroupMembership {

    @EmbeddedId
    private GroupMembershipId id;

    protected GroupMembership() {
        // JPA only
    }

    public GroupMembership(GroupMembershipId id) {
        this.id = id;
    }

    public GroupMembershipId getId() {
        return id;
    }
}
