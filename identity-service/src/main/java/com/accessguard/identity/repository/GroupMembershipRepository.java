package com.accessguard.identity.repository;

import com.accessguard.identity.domain.GroupMembership;
import com.accessguard.identity.domain.GroupMembershipId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface GroupMembershipRepository extends JpaRepository<GroupMembership, GroupMembershipId> {

    List<GroupMembership> findByIdGroupId(UUID groupId);
}
