package com.accessguard.identity.service;

import com.accessguard.identity.domain.GroupMembership;
import com.accessguard.identity.domain.GroupMembershipId;
import com.accessguard.identity.domain.Principal;
import com.accessguard.identity.domain.PrincipalType;
import com.accessguard.identity.repository.GroupMembershipRepository;
import com.accessguard.identity.repository.PrincipalRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class GroupMembershipService {

    private final GroupMembershipRepository groupMembershipRepository;
    private final PrincipalService principalService;
    private final PrincipalRepository principalRepository;

    public GroupMembershipService(GroupMembershipRepository groupMembershipRepository,
                                  PrincipalService principalService,
                                  PrincipalRepository principalRepository) {
        this.groupMembershipRepository = groupMembershipRepository;
        this.principalService = principalService;
        this.principalRepository = principalRepository;
    }

    /**
     * Idempotent: adding an existing membership is a no-op, so a PUT can be
     * safely retried. Both principals are looked up scoped to the tenant,
     * which is what makes cross-tenant membership impossible (the foreign
     * principal is simply not found).
     */
    @Transactional
    public void addMember(UUID tenantId, UUID groupId, UUID memberId) {
        Principal group = requireGroup(tenantId, groupId);
        Principal member = principalService.get(tenantId, memberId);
        if (member.getType() != PrincipalType.USER) {
            throw new InvalidMembershipException(
                    "Principal %s is a %s; only USER principals can be group members (nested groups are not supported)"
                            .formatted(memberId, member.getType()));
        }
        groupMembershipRepository.save(new GroupMembership(new GroupMembershipId(group.getId(), member.getId())));
    }

    /** Idempotent: removing a membership that does not exist is a no-op. */
    @Transactional
    public void removeMember(UUID tenantId, UUID groupId, UUID memberId) {
        requireGroup(tenantId, groupId);
        principalService.get(tenantId, memberId);
        groupMembershipRepository.deleteById(new GroupMembershipId(groupId, memberId));
    }

    public List<Principal> listMembers(UUID tenantId, UUID groupId) {
        requireGroup(tenantId, groupId);
        List<UUID> memberIds = groupMembershipRepository.findByIdGroupId(groupId).stream()
                .map(membership -> membership.getId().getMemberId())
                .toList();
        return principalRepository.findAllById(memberIds);
    }

    private Principal requireGroup(UUID tenantId, UUID groupId) {
        Principal group = principalService.get(tenantId, groupId);
        if (group.getType() != PrincipalType.GROUP) {
            throw new InvalidMembershipException(
                    "Principal %s is a %s, not a GROUP".formatted(groupId, group.getType()));
        }
        return group;
    }
}
