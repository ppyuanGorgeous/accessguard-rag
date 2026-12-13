package com.accessguard.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Embeddable
public class GroupMembershipId implements Serializable {

    @Column(name = "group_id")
    private UUID groupId;

    @Column(name = "member_id")
    private UUID memberId;

    protected GroupMembershipId() {
        // JPA only
    }

    public GroupMembershipId(UUID groupId, UUID memberId) {
        this.groupId = groupId;
        this.memberId = memberId;
    }

    public UUID getGroupId() {
        return groupId;
    }

    public UUID getMemberId() {
        return memberId;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof GroupMembershipId that)) {
            return false;
        }
        return Objects.equals(groupId, that.groupId) && Objects.equals(memberId, that.memberId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(groupId, memberId);
    }
}
