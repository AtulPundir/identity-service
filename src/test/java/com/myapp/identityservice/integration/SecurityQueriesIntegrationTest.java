package com.myapp.identityservice.integration;

import com.myapp.identityservice.domain.*;
import com.myapp.identityservice.exception.TooManyRequestsException;
import com.myapp.identityservice.repository.ResolveUsageRepository;
import com.myapp.identityservice.repository.UserGroupMembershipRepository;
import com.myapp.identityservice.repository.UserGroupRepository;
import com.myapp.identityservice.repository.UserRepository;
import com.myapp.identityservice.service.ResolveUsageService;
import com.myapp.identityservice.util.CuidGenerator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Executes the new security-related queries against the real test database
 * (startup only validates JPQL syntax, not parameter typing or the native upsert):
 * <ul>
 *   <li>{@code UserGroupRepository.findVisibleToUserOrderByCreatedAtDesc} — member/creator
 *       scoped group listing with nullable filters (fix: listGroups IDOR)</li>
 *   <li>{@code ResolveUsageRepository} upsert + count via {@code ResolveUsageService}
 *       (fix: resolve-or-create daily quota)</li>
 * </ul>
 * Each test runs in a rolled-back transaction, so no cleanup is needed.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class SecurityQueriesIntegrationTest {

    private static final String MEMBER = "sqit-member";
    private static final String CREATOR = "sqit-creator";
    private static final String OUTSIDER = "sqit-outsider";

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserGroupRepository groupRepository;

    @Autowired
    private UserGroupMembershipRepository membershipRepository;

    @Autowired
    private ResolveUsageRepository resolveUsageRepository;

    @Autowired
    private ResolveUsageService resolveUsageService;

    @Autowired
    private CuidGenerator cuidGenerator;

    private User user(String id) {
        User u = new User();
        u.setId(id);
        u.setAuthUserId(id);
        u.setName("User " + id);
        u.setPhone("+91" + Math.abs(id.hashCode() % 1_000_000_000L));
        u.setIdentityKey(u.getPhone());
        u.setIdentityType(IdentityType.PHONE);
        u.setVerified(true);
        u.setStatus(UserStatus.ACTIVE);
        u.setDefaultMonthlyTaskLimit(50);
        return userRepository.save(u);
    }

    private UserGroup group(String name, String createdBy, boolean active) {
        UserGroup g = new UserGroup();
        g.setId(cuidGenerator.generate());
        g.setName(name);
        g.setCreatedBy(createdBy);
        g.setActive(active);
        return groupRepository.save(g);
    }

    private void membership(UserGroup g, User u, GroupMembershipAction action) {
        UserGroupMembership m = new UserGroupMembership();
        m.setId(cuidGenerator.generate());
        m.setGroup(g);
        m.setUser(u);
        m.setAction(action);
        m.setPerformedBy(CREATOR);
        membershipRepository.saveAndFlush(m);
    }

    @Test
    @DisplayName("findVisibleToUser returns current-member and created groups only, honouring filters")
    void visibleGroupsQuery() {
        User member = user(MEMBER);
        user(CREATOR);
        user(OUTSIDER);

        UserGroup memberGroup = group("SQIT member group", CREATOR, true);
        UserGroup removedGroup = group("SQIT removed group", CREATOR, true);
        UserGroup inactiveGroup = group("SQIT inactive group", CREATOR, false);

        membership(memberGroup, member, GroupMembershipAction.ADDED);
        membership(removedGroup, member, GroupMembershipAction.ADDED);
        membership(removedGroup, member, GroupMembershipAction.REMOVED);
        membership(inactiveGroup, member, GroupMembershipAction.ADDED);

        // member: currently ADDED groups only (latest action wins)
        Page<UserGroup> visible = groupRepository.findVisibleToUserOrderByCreatedAtDesc(
                MEMBER, null, null, PageRequest.of(0, 50));
        List<String> ids = visible.map(UserGroup::getId).getContent();
        assertTrue(ids.contains(memberGroup.getId()));
        assertFalse(ids.contains(removedGroup.getId()), "a REMOVED membership must not grant visibility");
        assertTrue(ids.contains(inactiveGroup.getId()));

        // isActive filter is applied on top of the member scope
        Page<UserGroup> activeOnly = groupRepository.findVisibleToUserOrderByCreatedAtDesc(
                MEMBER, true, null, PageRequest.of(0, 50));
        assertTrue(activeOnly.map(UserGroup::getId).getContent().contains(memberGroup.getId()));
        assertFalse(activeOnly.map(UserGroup::getId).getContent().contains(inactiveGroup.getId()));

        // parentGroupId filter: none of these groups have a parent
        Page<UserGroup> byParent = groupRepository.findVisibleToUserOrderByCreatedAtDesc(
                MEMBER, null, "no-such-parent", PageRequest.of(0, 50));
        assertEquals(0, byParent.getTotalElements());

        // creator sees their groups without any membership row
        Page<UserGroup> creatorVisible = groupRepository.findVisibleToUserOrderByCreatedAtDesc(
                CREATOR, null, null, PageRequest.of(0, 50));
        assertTrue(creatorVisible.map(UserGroup::getId).getContent().contains(memberGroup.getId()));

        // outsiders see nothing
        Page<UserGroup> outsiderVisible = groupRepository.findVisibleToUserOrderByCreatedAtDesc(
                OUTSIDER, null, null, PageRequest.of(0, 50));
        assertEquals(0, outsiderVisible.getTotalElements());
    }

    @Test
    @DisplayName("resolve_usage upsert counts per user and day; the service enforces the limit")
    void resolveUsageUpsert() {
        resolveUsageService.recordAndEnforce(MEMBER);
        resolveUsageService.recordAndEnforce(MEMBER);
        resolveUsageService.recordAndEnforce(OUTSIDER);

        assertEquals(2, resolveUsageRepository.findCount(MEMBER, LocalDate.now()));
        assertEquals(1, resolveUsageRepository.findCount(OUTSIDER, LocalDate.now()));
        assertNull(resolveUsageRepository.findCount("sqit-nobody", LocalDate.now()));

        // a tight limit trips the generic 429 once exceeded
        ResolveUsageService strict = new ResolveUsageService(resolveUsageRepository, cuidGenerator, 2);
        assertThrows(TooManyRequestsException.class, () -> strict.recordAndEnforce(MEMBER));
    }
}
