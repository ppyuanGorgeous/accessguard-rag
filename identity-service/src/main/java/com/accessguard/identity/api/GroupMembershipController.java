package com.accessguard.identity.api;

import com.accessguard.identity.api.dto.PrincipalResponse;
import com.accessguard.identity.service.GroupMembershipService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/tenants/{tenantId}/groups/{groupId}/members")
class GroupMembershipController {

    private final GroupMembershipService groupMembershipService;

    GroupMembershipController(GroupMembershipService groupMembershipService) {
        this.groupMembershipService = groupMembershipService;
    }

    @PutMapping("/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void addMember(@PathVariable UUID tenantId, @PathVariable UUID groupId, @PathVariable UUID memberId) {
        groupMembershipService.addMember(tenantId, groupId, memberId);
    }

    @DeleteMapping("/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void removeMember(@PathVariable UUID tenantId, @PathVariable UUID groupId, @PathVariable UUID memberId) {
        groupMembershipService.removeMember(tenantId, groupId, memberId);
    }

    @GetMapping
    List<PrincipalResponse> listMembers(@PathVariable UUID tenantId, @PathVariable UUID groupId) {
        return groupMembershipService.listMembers(tenantId, groupId).stream()
                .map(PrincipalResponse::from)
                .toList();
    }
}
