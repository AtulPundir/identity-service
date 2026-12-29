package com.myapp.identityservice.service;

import com.myapp.identityservice.domain.UserGroup;
import com.myapp.identityservice.exception.NotFoundException;
import com.myapp.identityservice.repository.UserGroupMembershipRepository;
import com.myapp.identityservice.repository.UserGroupRepository;
import com.myapp.identityservice.security.SecurityUtils;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Object-level authorization for the group API.
 *
 * <p>Reads require the caller to be a current member of the group (the creator and
 * platform ADMINs always qualify). Writes require the caller to be the group's
 * creator or a platform ADMIN (the membership entity has no role column, so there
 * are no per-group admins).</p>
 *
 * <p>Unauthorized access by a non-member is masked as 404 (the same pattern the
 * group API already uses for cross-group invitation access), so outsiders cannot
 * probe for group ids. A member who is not allowed to write gets 403.</p>
 */
@Service
public class GroupAuthorizationService {

    private final UserGroupRepository groupRepository;
    private final UserGroupMembershipRepository membershipRepository;
    private final SecurityUtils securityUtils;

    public GroupAuthorizationService(UserGroupRepository groupRepository,
                                     UserGroupMembershipRepository membershipRepository,
                                     SecurityUtils securityUtils) {
        this.groupRepository = groupRepository;
        this.membershipRepository = membershipRepository;
        this.securityUtils = securityUtils;
    }

    /**
     * Require the current caller to be allowed to read the group
     * (current member, creator, or platform ADMIN). Masked as 404 otherwise.
     */
    @Transactional(readOnly = true)
    public void requireMember(String groupId) {
        UserGroup group = groupRepository.findById(groupId)
                .orElseThrow(() -> NotFoundException.group(groupId));

        if (securityUtils.isAdmin()) {
            return;
        }

        String callerId = securityUtils.getCurrentUserId();
        if (callerId != null
                && (callerId.equals(group.getCreatedBy()) || membershipRepository.isUserInGroup(callerId, groupId))) {
            return;
        }

        throw NotFoundException.group(groupId);
    }

    /**
     * Require the current caller to be allowed to modify the group
     * (creator or platform ADMIN). Members get 403; outsiders are masked as 404.
     */
    @Transactional(readOnly = true)
    public void requireManager(String groupId) {
        UserGroup group = groupRepository.findById(groupId)
                .orElseThrow(() -> NotFoundException.group(groupId));

        String callerId = securityUtils.getCurrentUserId();
        if (canManage(group, callerId)) {
            return;
        }

        if (callerId != null && membershipRepository.isUserInGroup(callerId, groupId)) {
            throw new AccessDeniedException("Only the group creator can modify this group");
        }

        throw NotFoundException.group(groupId);
    }

    /**
     * True when the given caller may modify the given group (creator or platform ADMIN).
     */
    public boolean canManage(UserGroup group, String callerUserId) {
        if (securityUtils.isAdmin()) {
            return true;
        }
        return callerUserId != null && callerUserId.equals(group.getCreatedBy());
    }
}
