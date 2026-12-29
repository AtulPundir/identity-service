package com.myapp.identityservice.unit;

import com.myapp.identityservice.domain.*;
import com.myapp.identityservice.dto.request.BulkAddUsersRequest;
import com.myapp.identityservice.dto.request.BulkAddUsersToGroupsRequest;
import com.myapp.identityservice.dto.request.CreateGroupWithUsersRequest;
import com.myapp.identityservice.dto.request.UpdateGroupRequest;
import com.myapp.identityservice.dto.response.*;
import com.myapp.identityservice.exception.BadRequestException;
import com.myapp.identityservice.exception.ConflictException;
import com.myapp.identityservice.exception.NotFoundException;
import com.myapp.identityservice.repository.GroupInvitationRepository;
import com.myapp.identityservice.repository.UserGroupMembershipRepository;
import com.myapp.identityservice.repository.UserGroupRepository;
import com.myapp.identityservice.repository.UserRepository;
import com.myapp.identityservice.service.GroupAuthorizationService;
import com.myapp.identityservice.service.GroupService;
import com.myapp.identityservice.service.UserService;
import com.myapp.identityservice.util.CuidGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GroupServiceTest {

    @Mock
    private UserGroupRepository groupRepository;

    @Mock
    private UserGroupMembershipRepository membershipRepository;

    @Mock
    private GroupInvitationRepository invitationRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private UserService userService;

    @Mock
    private CuidGenerator cuidGenerator;

    @Mock
    private GroupAuthorizationService groupAuthorization;

    @InjectMocks
    private GroupService groupService;

    private UserGroup testGroup;
    private User testUser;

    @BeforeEach
    void setUp() {
        testGroup = group("test-group-id", "Test Group", true);
        testGroup.setDescription("Test Description");
        testUser = user("test-user-id", "+1234567890", UserStatus.ACTIVE);
    }

    // ------------------------------------------------------------------ helpers

    private static UserGroup group(String id, String name, boolean active) {
        UserGroup g = new UserGroup();
        g.setId(id);
        g.setName(name);
        g.setActive(active);
        g.setCreatedAt(Instant.now());
        g.setUpdatedAt(Instant.now());
        return g;
    }

    private static User user(String id, String phone, UserStatus status) {
        User u = new User();
        u.setId(id);
        u.setAuthUserId(id);
        u.setName("Name " + id);
        u.setEmail(id + "@example.com");
        u.setPhone(phone);
        u.setStatus(status);
        u.setDefaultMonthlyTaskLimit(50);
        u.setCreatedAt(Instant.now());
        u.setUpdatedAt(Instant.now());
        return u;
    }

    private static UserGroupMembership membership(String id, UserGroup g, User u, GroupMembershipAction action) {
        UserGroupMembership m = new UserGroupMembership();
        m.setId(id);
        m.setGroup(g);
        m.setUser(u);
        m.setAction(action);
        m.setPerformedBy("someone");
        m.setCreatedAt(Instant.now());
        return m;
    }

    private void stubGroupSave() {
        lenient().when(groupRepository.save(any())).thenAnswer(inv -> {
            UserGroup g = inv.getArgument(0);
            g.setCreatedAt(Instant.now());
            g.setUpdatedAt(Instant.now());
            return g;
        });
    }

    private void stubMembershipSave() {
        lenient().when(membershipRepository.save(any())).thenAnswer(inv -> {
            UserGroupMembership m = inv.getArgument(0);
            m.setCreatedAt(Instant.now());
            return m;
        });
    }

    private void stubInvitationSave() {
        lenient().when(invitationRepository.save(any())).thenAnswer(inv -> {
            Invitation i = inv.getArgument(0);
            i.setCreatedAt(Instant.now());
            i.setExpiresAt(Instant.now().plusSeconds(3600));
            return i;
        });
    }

    private static CreateGroupWithUsersRequest.UserInfo createInfo(String name, String phone) {
        CreateGroupWithUsersRequest.UserInfo info = new CreateGroupWithUsersRequest.UserInfo();
        info.setName(name);
        info.setPhone(phone);
        return info;
    }

    private static BulkAddUsersRequest bulkRequest(String... phones) {
        BulkAddUsersRequest request = new BulkAddUsersRequest();
        List<BulkAddUsersRequest.UserInfo> infos = new ArrayList<>();
        for (String phone : phones) {
            BulkAddUsersRequest.UserInfo info = new BulkAddUsersRequest.UserInfo();
            info.setName("N " + phone);
            info.setPhone(phone);
            infos.add(info);
        }
        request.setUsers(infos);
        return request;
    }

    // ------------------------------------------------------------------ create

    @Nested
    @DisplayName("Create Group Tests")
    class CreateGroupTests {

        @Test
        @DisplayName("Should create group successfully without users")
        void shouldCreateGroupSuccessfullyWithoutUsers() {
            CreateGroupWithUsersRequest request = new CreateGroupWithUsersRequest();
            request.setName("New Group");
            request.setDescription("New Description");

            when(cuidGenerator.generate()).thenReturn("new-group-id");
            when(groupRepository.existsByNameIgnoreCaseAndCreatedByAndIsActiveTrue("New Group", "admin-user-id"))
                    .thenReturn(false);
            stubGroupSave();

            CreateGroupWithUsersResponse result = groupService.createGroupWithUsers(request, "admin-user-id");

            assertNotNull(result);
            assertEquals("new-group-id", result.getGroup().getId());
            assertEquals("New Group", result.getGroup().getName());
            assertEquals("New Description", result.getGroup().getDescription());
            assertEquals("admin-user-id", result.getGroup().getCreatedBy());
            assertTrue(result.getGroup().isActive());
            assertNotNull(result.getUsers());
            assertEquals(0, result.getUsers().getAdded());
            assertEquals(0, result.getUsers().getInvited());
            verifyNoInteractions(userService, membershipRepository, invitationRepository);
        }

        @Test
        @DisplayName("Should treat an empty users list like no users")
        void shouldIgnoreEmptyUsersList() {
            CreateGroupWithUsersRequest request = new CreateGroupWithUsersRequest();
            request.setName("New Group");
            request.setUsers(List.of());
            when(cuidGenerator.generate()).thenReturn("g");
            stubGroupSave();

            CreateGroupWithUsersResponse result = groupService.createGroupWithUsers(request, "admin");

            assertEquals(0, result.getUsers().getAdded());
            verifyNoInteractions(userService);
        }

        @Test
        @DisplayName("Should create group successfully with users")
        void shouldCreateGroupSuccessfullyWithUsers() {
            CreateGroupWithUsersRequest request = new CreateGroupWithUsersRequest();
            request.setName("New Group");
            request.setUsers(List.of(createInfo("John Doe", "+1234567890")));

            when(cuidGenerator.generate()).thenReturn("new-group-id", "membership-id");
            stubGroupSave();
            when(userService.findByPhone("+1234567890")).thenReturn(testUser);
            when(membershipRepository.isUserInGroup("test-user-id", "new-group-id")).thenReturn(false);
            stubMembershipSave();

            CreateGroupWithUsersResponse result = groupService.createGroupWithUsers(request, "admin-user-id");

            assertEquals("new-group-id", result.getGroup().getId());
            assertEquals(1, result.getUsers().getAdded());
            BulkAddUsersResponse.AddedDetail added = result.getUsers().getDetails().getAdded().get(0);
            assertEquals("test-user-id", added.getUser().getUserId());
            assertEquals("membership-id", added.getMembership().getId());
            assertEquals(GroupMembershipAction.ADDED, added.getMembership().getAction());
            assertEquals("admin-user-id", added.getMembership().getPerformedBy());
        }

        @Test
        @DisplayName("Should invite unknown phone numbers instead of creating shadow users")
        void shouldInviteUnknownUsers() {
            CreateGroupWithUsersRequest request = new CreateGroupWithUsersRequest();
            request.setName("Trip");
            request.setUsers(List.of(createInfo("Ghost", "919876543210")));

            when(cuidGenerator.generate()).thenReturn("g1", "inv1");
            stubGroupSave();
            stubInvitationSave();
            when(invitationRepository.existsPendingInvitation(eq("+919876543210"), eq("g1"), any())).thenReturn(false);

            CreateGroupWithUsersResponse result = groupService.createGroupWithUsers(request, "admin");

            assertEquals(0, result.getUsers().getAdded());
            assertEquals(1, result.getUsers().getInvited());
            InvitationResponse inv = result.getUsers().getDetails().getInvited().get(0).getInvitation();
            assertEquals("inv1", inv.getId());
            assertEquals("+919876543210", inv.getIdentifier());
            assertEquals("PHONE", inv.getIdentifierType());
            assertEquals("Ghost", inv.getInviteeName());
            assertEquals("PENDING", inv.getStatus());
            assertEquals("admin", inv.getInvitedBy());
            assertEquals("Trip", inv.getGroupName());
            assertEquals("User will be added to the group after signup",
                    result.getUsers().getDetails().getInvited().get(0).getMessage());
            verify(userRepository, never()).save(any());
        }

        @Test
        @DisplayName("Should throw ConflictException when the same creator already has an active group with that name")
        void shouldThrowExceptionWhenGroupNameExists() {
            CreateGroupWithUsersRequest request = new CreateGroupWithUsersRequest();
            request.setName("Existing Group");

            when(groupRepository.existsByNameIgnoreCaseAndCreatedByAndIsActiveTrue("Existing Group", "admin-user-id"))
                    .thenReturn(true);

            ConflictException ex = assertThrows(ConflictException.class,
                    () -> groupService.createGroupWithUsers(request, "admin-user-id"));
            assertEquals("You have already created a group with this name", ex.getMessage());
            verify(groupRepository, never()).save(any());
        }

        @Test
        @DisplayName("Should create subgroup with valid parent")
        void shouldCreateSubgroupWithValidParent() {
            CreateGroupWithUsersRequest request = new CreateGroupWithUsersRequest();
            request.setName("Child Group");
            request.setParentGroupId("parent-group-id");

            UserGroup parentGroup = group("parent-group-id", "Parent", true);

            when(groupRepository.findById("parent-group-id")).thenReturn(Optional.of(parentGroup));
            when(cuidGenerator.generate()).thenReturn("child-group-id");
            stubGroupSave();

            CreateGroupWithUsersResponse result = groupService.createGroupWithUsers(request, "admin-user-id");

            assertEquals("child-group-id", result.getGroup().getId());
            ArgumentCaptor<UserGroup> captor = ArgumentCaptor.forClass(UserGroup.class);
            verify(groupRepository).save(captor.capture());
            assertSame(parentGroup, captor.getValue().getParentGroup());
        }

        @Test
        @DisplayName("Should throw NotFound when parent group does not exist")
        void shouldThrowWhenParentMissing() {
            CreateGroupWithUsersRequest request = new CreateGroupWithUsersRequest();
            request.setName("Child");
            request.setParentGroupId("missing");
            when(groupRepository.findById("missing")).thenReturn(Optional.empty());

            NotFoundException ex = assertThrows(NotFoundException.class,
                    () -> groupService.createGroupWithUsers(request, "admin"));
            assertEquals("Parent group not found", ex.getMessage());
        }

        @Test
        @DisplayName("Should throw exception when parent group is inactive")
        void shouldThrowExceptionWhenParentGroupInactive() {
            CreateGroupWithUsersRequest request = new CreateGroupWithUsersRequest();
            request.setName("Child Group");
            request.setParentGroupId("parent-group-id");

            when(groupRepository.findById("parent-group-id"))
                    .thenReturn(Optional.of(group("parent-group-id", "P", false)));

            BadRequestException ex = assertThrows(BadRequestException.class,
                    () -> groupService.createGroupWithUsers(request, "admin-user-id"));
            assertEquals("Parent group is not active", ex.getMessage());
        }

        @Test
        @DisplayName("Should reject a group with the same name and identical members as another active group")
        void shouldRejectDuplicateGroup() {
            CreateGroupWithUsersRequest request = new CreateGroupWithUsersRequest();
            request.setName("Goa Trip");
            request.setUsers(List.of(createInfo("A", "+1234567890")));

            UserGroup existing = group("existing-id", "goa trip", true);
            when(cuidGenerator.generate()).thenReturn("new-id");
            stubGroupSave();
            when(userService.findByPhone("+1234567890")).thenReturn(testUser);
            lenient().when(groupRepository.findByNameIgnoreCaseAndIsActiveTrueAndIdNot("Goa Trip", "new-id"))
                    .thenReturn(List.of(existing));
            lenient().when(membershipRepository.findByGroupIdWithUserOrderByCreatedAtDesc("existing-id"))
                    .thenReturn(List.of(membership("m", existing, testUser, GroupMembershipAction.ADDED)));

            ConflictException ex = assertThrows(ConflictException.class,
                    () -> groupService.createGroupWithUsers(request, "admin"));
            assertTrue(ex.getMessage().contains("existing-id"));
            assertTrue(ex.getMessage().contains("goa trip"));
            verify(membershipRepository, never()).save(any());
        }

        @Test
        @DisplayName("Should allow same name when member sets differ")
        void shouldAllowSameNameDifferentMembers() {
            CreateGroupWithUsersRequest request = new CreateGroupWithUsersRequest();
            request.setName("Goa Trip");
            request.setUsers(List.of(createInfo("A", "+1234567890")));

            UserGroup existing = group("existing-id", "Goa Trip", true);
            User other = user("other", "+1999999999", UserStatus.ACTIVE);
            when(cuidGenerator.generate()).thenReturn("new-id", "m1");
            stubGroupSave();
            stubMembershipSave();
            when(userService.findByPhone("+1234567890")).thenReturn(testUser);
            lenient().when(groupRepository.findByNameIgnoreCaseAndIsActiveTrueAndIdNot("Goa Trip", "new-id"))
                    .thenReturn(List.of(existing));
            lenient().when(membershipRepository.findByGroupIdWithUserOrderByCreatedAtDesc("existing-id"))
                    .thenReturn(List.of(
                            membership("m2", existing, other, GroupMembershipAction.ADDED),
                            membership("m3", existing, testUser, GroupMembershipAction.ADDED)));

            CreateGroupWithUsersResponse result = groupService.createGroupWithUsers(request, "admin");

            assertEquals(1, result.getUsers().getAdded());
        }

        @Test
        @DisplayName("Should skip the duplicate-group check when none of the users exist yet")
        void shouldSkipDuplicateCheckWhenNoExistingUsers() {
            CreateGroupWithUsersRequest request = new CreateGroupWithUsersRequest();
            request.setName("G");
            request.setUsers(List.of(createInfo("A", "+1234567890")));
            when(cuidGenerator.generate()).thenReturn("g", "i");
            stubGroupSave();
            stubInvitationSave();

            groupService.createGroupWithUsers(request, "admin");

            verify(groupRepository, never()).findByNameIgnoreCaseAndIsActiveTrueAndIdNot(any(), any());
        }

        @Test
        @DisplayName("Duplicate-group detection should use the normalised phone")
        void duplicateCheckShouldUseNormalisedPhone() {
            CreateGroupWithUsersRequest request = new CreateGroupWithUsersRequest();
            request.setName("Goa Trip");
            request.setUsers(List.of(createInfo("A", "1234567890")));

            UserGroup existing = group("existing-id", "Goa Trip", true);
            when(cuidGenerator.generate()).thenReturn("new-id", "m1");
            stubGroupSave();
            stubMembershipSave();
            lenient().when(userService.findByPhone("+1234567890")).thenReturn(testUser);
            lenient().when(groupRepository.findByNameIgnoreCaseAndIsActiveTrueAndIdNot("Goa Trip", "new-id"))
                    .thenReturn(List.of(existing));
            lenient().when(membershipRepository.findByGroupIdWithUserOrderByCreatedAtDesc("existing-id"))
                    .thenReturn(List.of(membership("m", existing, testUser, GroupMembershipAction.ADDED)));

            assertThrows(ConflictException.class, () -> groupService.createGroupWithUsers(request, "admin"));
        }
    }

    // ------------------------------------------------------------------ processUserForGroup branches (via bulkAddUsers)

    @Nested
    @DisplayName("Bulk Add Users Tests")
    class BulkAddUsersTests {

        @BeforeEach
        void stubs() {
            lenient().when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));
            stubMembershipSave();
            stubInvitationSave();
        }

        @Test
        @DisplayName("Should throw NotFound for unknown group")
        void shouldThrowWhenGroupMissing() {
            when(groupRepository.findById("missing")).thenReturn(Optional.empty());

            assertThrows(NotFoundException.class,
                    () -> groupService.bulkAddUsers("missing", bulkRequest("+1"), "admin"));
        }

        @Test
        @DisplayName("Should reject inactive group")
        void shouldRejectInactiveGroup() {
            testGroup.setActive(false);

            BadRequestException ex = assertThrows(BadRequestException.class,
                    () -> groupService.bulkAddUsers("test-group-id", bulkRequest("+1"), "admin"));
            assertEquals("Group is not active", ex.getMessage());
        }

        @Test
        @DisplayName("Should add, report already-member, skip inactive, invite unknown and skip duplicate invitation")
        void shouldHandleEveryUserOutcome() {
            User active = user("active", "+911111111111", UserStatus.ACTIVE);
            User member = user("member", "+912222222222", UserStatus.ACTIVE);
            User inactive = user("inactive", "+913333333333", UserStatus.INACTIVE);
            when(userService.findByPhone("+911111111111")).thenReturn(active);
            when(userService.findByPhone("+912222222222")).thenReturn(member);
            when(userService.findByPhone("+913333333333")).thenReturn(inactive);
            when(membershipRepository.isUserInGroup("active", "test-group-id")).thenReturn(false);
            when(membershipRepository.isUserInGroup("member", "test-group-id")).thenReturn(true);
            when(invitationRepository.existsPendingInvitation(eq("+914444444444"), eq("test-group-id"), any()))
                    .thenReturn(false);
            when(invitationRepository.existsPendingInvitation(eq("+915555555555"), eq("test-group-id"), any()))
                    .thenReturn(true);
            when(cuidGenerator.generate()).thenReturn("id1", "id2", "id3");

            BulkAddUsersResponse result = groupService.bulkAddUsers("test-group-id",
                    bulkRequest("+911111111111", "+912222222222", "+913333333333", "+914444444444", "+915555555555"),
                    "admin");

            assertEquals(1, result.getAdded());
            assertEquals(1, result.getAlreadyMembers());
            assertEquals(1, result.getInvited());
            assertEquals(0, result.getCreated());
            assertEquals(2, result.getDetails().getSkipped().size());
            assertEquals("User is already a member of this group",
                    result.getDetails().getAlreadyMembers().get(0).getMessage());
            assertEquals("+913333333333", result.getDetails().getSkipped().get(0).getIdentifier());
            assertEquals("User is not active", result.getDetails().getSkipped().get(0).getReason());
            assertEquals("+915555555555", result.getDetails().getSkipped().get(1).getIdentifier());
            assertEquals("Invitation already exists for this group", result.getDetails().getSkipped().get(1).getReason());
        }

        @Test
        @DisplayName("Should normalise phone variants (spaces, dashes, parens, missing +) before lookup")
        void shouldNormalisePhoneVariants() {
            when(cuidGenerator.generate()).thenReturn("i1", "i2", "i3");

            BulkAddUsersResponse result = groupService.bulkAddUsers("test-group-id",
                    bulkRequest("+91 98765 43210", "91-98765-43210", "(91) 98765.43210"), "admin");

            verify(userService, times(6)).findByPhone("+919876543210");
            verify(invitationRepository, times(3)).existsPendingInvitation(eq("+919876543210"), eq("test-group-id"), any());
            assertEquals(3, result.getInvited());
        }

        @Test
        @DisplayName("Should record a per-user processing error instead of failing the whole batch")
        void shouldRecordPerUserErrors() {
            User a = user("a", "+911111111111", UserStatus.ACTIVE);
            User b = user("b", "+912222222222", UserStatus.ACTIVE);
            when(userService.findByPhone("+911111111111")).thenReturn(a);
            when(userService.findByPhone("+912222222222")).thenReturn(b);
            when(membershipRepository.isUserInGroup(any(), eq("test-group-id"))).thenReturn(false);
            when(cuidGenerator.generate()).thenReturn("m1", "m2");
            doThrow(new RuntimeException("db hiccup"))
                    .doAnswer(inv -> inv.getArgument(0))
                    .when(membershipRepository).save(any());

            BulkAddUsersResponse result = groupService.bulkAddUsers("test-group-id",
                    bulkRequest("+911111111111", "+912222222222"), "admin");

            assertEquals(1, result.getAdded());
            assertEquals(1, result.getDetails().getSkipped().size());
            assertEquals("+911111111111", result.getDetails().getSkipped().get(0).getIdentifier());
            assertEquals("Error: db hiccup", result.getDetails().getSkipped().get(0).getReason());
        }

        @Test
        @DisplayName("A lookup failure during the duplicate pre-check aborts the whole batch")
        void shouldAbortWhenPreCheckLookupFails() {
            when(userService.findByPhone("+911111111111")).thenThrow(new RuntimeException("db hiccup"));

            assertThrows(RuntimeException.class, () -> groupService.bulkAddUsers("test-group-id",
                    bulkRequest("+911111111111"), "admin"));
            verify(membershipRepository, never()).save(any());
        }

        @Test
        @DisplayName("Should reject the batch if it would duplicate another same-name group")
        void shouldRejectDuplicateGroup() {
            User a = user("a", "+911111111111", UserStatus.ACTIVE);
            UserGroup twin = group("twin", "test group", true);
            when(userService.findByPhone("+911111111111")).thenReturn(a);
            when(membershipRepository.isUserInGroup("a", "test-group-id")).thenReturn(false);
            lenient().when(groupRepository.findByNameIgnoreCaseAndIsActiveTrueAndIdNot("Test Group", "test-group-id"))
                    .thenReturn(List.of(twin));
            lenient().when(membershipRepository.findByGroupIdWithUserOrderByCreatedAtDesc("twin"))
                    .thenReturn(List.of(membership("m", twin, a, GroupMembershipAction.ADDED)));

            assertThrows(ConflictException.class,
                    () -> groupService.bulkAddUsers("test-group-id", bulkRequest("+911111111111"), "admin"));
            verify(membershipRepository, never()).save(any());
        }

        @Test
        @DisplayName("Projected members exclude inactive users and existing members are kept")
        void shouldComputeProjectedMembers() {
            User existingMember = user("existing", "+910000000000", UserStatus.ACTIVE);
            User inactive = user("inactive", "+911111111111", UserStatus.INACTIVE);
            UserGroup twin = group("twin", "Test Group", true);
            lenient().when(membershipRepository.findByGroupIdWithUserOrderByCreatedAtDesc("test-group-id"))
                    .thenReturn(List.of(membership("m0", testGroup, existingMember, GroupMembershipAction.ADDED)));
            when(userService.findByPhone("+911111111111")).thenReturn(inactive);
            lenient().when(groupRepository.findByNameIgnoreCaseAndIsActiveTrueAndIdNot("Test Group", "test-group-id"))
                    .thenReturn(List.of(twin));
            // twin contains exactly the existing member -> projected set {existing} equals twin -> conflict
            lenient().when(membershipRepository.findByGroupIdWithUserOrderByCreatedAtDesc("twin"))
                    .thenReturn(List.of(membership("m1", twin, existingMember, GroupMembershipAction.ADDED)));

            assertThrows(ConflictException.class,
                    () -> groupService.bulkAddUsers("test-group-id", bulkRequest("+911111111111"), "admin"));
        }
    }

    // ------------------------------------------------------------------ bulk add to many groups

    @Nested
    @DisplayName("Bulk Add Users To Groups Tests")
    class BulkAddUsersToGroupsTests {

        private BulkAddUsersToGroupsRequest request(List<String> groupIds, String... phones) {
            BulkAddUsersToGroupsRequest r = new BulkAddUsersToGroupsRequest();
            r.setGroupIds(groupIds);
            List<BulkAddUsersToGroupsRequest.UserInfo> infos = new ArrayList<>();
            for (String p : phones) {
                BulkAddUsersToGroupsRequest.UserInfo i = new BulkAddUsersToGroupsRequest.UserInfo();
                i.setName("N");
                i.setPhone(p);
                infos.add(i);
            }
            r.setUsers(infos);
            return r;
        }

        @BeforeEach
        void allowManagement() {
            // These tests exercise the bulk-add mechanics; the caller is treated as
            // the manager of every group unless a test stubs otherwise.
            lenient().when(groupAuthorization.canManage(any(), eq("admin"))).thenReturn(true);
        }

        @Test
        @DisplayName("Each group is processed independently: missing, inactive, conflict, error and success")
        void shouldProcessGroupsIndependently() {
            UserGroup inactive = group("inactive", "I", false);
            UserGroup conflicting = group("conflicting", "C", true);
            UserGroup broken = group("broken", "B", true);
            UserGroup ok = group("ok", "OK", true);
            User a = user("a", "+911111111111", UserStatus.ACTIVE);

            when(groupRepository.findById("missing")).thenReturn(Optional.empty());
            when(groupRepository.findById("inactive")).thenReturn(Optional.of(inactive));
            when(groupRepository.findById("conflicting")).thenReturn(Optional.of(conflicting));
            when(groupRepository.findById("broken")).thenReturn(Optional.of(broken));
            when(groupRepository.findById("ok")).thenReturn(Optional.of(ok));
            when(userService.findByPhone("+911111111111")).thenReturn(a);
            when(membershipRepository.isUserInGroup(eq("a"), anyString())).thenReturn(false);

            UserGroup twin = group("twin", "C", true);
            lenient().when(groupRepository.findByNameIgnoreCaseAndIsActiveTrueAndIdNot("C", "conflicting")).thenReturn(List.of(twin));
            lenient().when(membershipRepository.findByGroupIdWithUserOrderByCreatedAtDesc("twin"))
                    .thenReturn(List.of(membership("m", twin, a, GroupMembershipAction.ADDED)));
            lenient().when(membershipRepository.findByGroupIdWithUserOrderByCreatedAtDesc("broken"))
                    .thenThrow(new IllegalStateException("boom"));
            when(cuidGenerator.generate()).thenReturn("m-ok");
            stubMembershipSave();

            BulkAddUsersToGroupsResponse result = groupService.bulkAddUsersToGroups(
                    request(List.of("missing", "inactive", "conflicting", "broken", "ok"), "+911111111111"), "admin");

            assertEquals(5, result.getTotalGroupsProcessed());
            assertEquals(1, result.getSuccessfulGroups());
            assertEquals(4, result.getFailedGroups());
            assertEquals("Group not found", result.getResults().get(0).getError());
            assertEquals("Group is not active", result.getResults().get(1).getError());
            assertTrue(result.getResults().get(2).getError().startsWith("A group with the same name 'C'"));
            assertEquals("Internal error: boom", result.getResults().get(3).getError());
            BulkAddUsersToGroupsResponse.GroupResult success = result.getResults().get(4);
            assertTrue(success.isSuccess());
            assertEquals("ok", success.getGroupId());
            assertEquals("OK", success.getGroupName());
            assertEquals(1, success.getUsersResult().getAdded());
        }

        @Test
        @DisplayName("Users carry over name and phone to each group")
        void shouldCarryUsersToEveryGroup() {
            UserGroup g1 = group("g1", "G1", true);
            UserGroup g2 = group("g2", "G2", true);
            when(groupRepository.findById("g1")).thenReturn(Optional.of(g1));
            when(groupRepository.findById("g2")).thenReturn(Optional.of(g2));
            when(cuidGenerator.generate()).thenReturn("i1", "i2");
            stubInvitationSave();

            BulkAddUsersToGroupsResponse result = groupService.bulkAddUsersToGroups(
                    request(List.of("g1", "g2"), "9876543210"), "admin");

            assertEquals(2, result.getSuccessfulGroups());
            verify(invitationRepository).existsPendingInvitation(eq("+9876543210"), eq("g1"), any());
            verify(invitationRepository).existsPendingInvitation(eq("+9876543210"), eq("g2"), any());
        }

        @Test
        @DisplayName("Groups the caller cannot manage are masked as 'Group not found' and left untouched")
        void shouldMaskUnmanagedGroups() {
            UserGroup foreign = group("foreign", "F", true);
            UserGroup mine = group("mine", "M", true);
            when(groupRepository.findById("foreign")).thenReturn(Optional.of(foreign));
            when(groupRepository.findById("mine")).thenReturn(Optional.of(mine));
            when(groupAuthorization.canManage(foreign, "admin")).thenReturn(false);
            when(cuidGenerator.generate()).thenReturn("i1");
            stubInvitationSave();

            BulkAddUsersToGroupsResponse result = groupService.bulkAddUsersToGroups(
                    request(List.of("foreign", "mine"), "+911111111111"), "admin");

            assertEquals(1, result.getFailedGroups());
            assertEquals("Group not found", result.getResults().get(0).getError());
            assertEquals(1, result.getSuccessfulGroups());
            verify(invitationRepository, never()).existsPendingInvitation(any(), eq("foreign"), any());
            verify(membershipRepository, never()).save(any());
        }
    }

    // ------------------------------------------------------------------ list / get / update / delete

    @Nested
    @DisplayName("List Groups Tests")
    class ListGroupsTests {

        private final Pageable pageable = PageRequest.of(0, 10);

        @Test
        @DisplayName("Admin, no filters -> findAll, with child counts and pagination")
        void shouldListAll() {
            when(groupRepository.findAllOrderByCreatedAtDesc(pageable))
                    .thenReturn(new PageImpl<>(List.of(testGroup), pageable, 11));
            when(groupRepository.countChildGroups("test-group-id")).thenReturn(3);

            ApiResponse<List<GroupResponse>> result = groupService.listGroups(1, 10, null, null, "boss", true);

            assertEquals(1, result.getData().size());
            assertEquals(3, result.getData().get(0).get_count().getChildGroups());
            assertEquals(11, result.getPagination().getTotal());
            assertEquals(2, result.getPagination().getTotalPages());
        }

        @Test
        @DisplayName("Admin, isActive filter only")
        void shouldFilterByActive() {
            when(groupRepository.findByIsActiveOrderByCreatedAtDesc(true, pageable))
                    .thenReturn(new PageImpl<>(List.of(), pageable, 0));

            assertTrue(groupService.listGroups(1, 10, true, null, "boss", true).getData().isEmpty());
        }

        @Test
        @DisplayName("Admin, parentGroupId filter only")
        void shouldFilterByParent() {
            when(groupRepository.findByParentGroupIdOrderByCreatedAtDesc("p", pageable))
                    .thenReturn(new PageImpl<>(List.of(), pageable, 0));

            assertTrue(groupService.listGroups(1, 10, null, "p", "boss", true).getData().isEmpty());
        }

        @Test
        @DisplayName("Admin, isActive + parentGroupId filter")
        void shouldFilterByActiveAndParent() {
            when(groupRepository.findByIsActiveAndParentGroupIdOrderByCreatedAtDesc(false, "p", pageable))
                    .thenReturn(new PageImpl<>(List.of(), pageable, 0));

            assertTrue(groupService.listGroups(1, 10, false, "p", "boss", true).getData().isEmpty());
        }

        @Test
        @DisplayName("Regular users only see groups they belong to, filters forwarded")
        void shouldScopeToCallerForRegularUsers() {
            when(groupRepository.findVisibleToUserOrderByCreatedAtDesc("u1", null, null, pageable))
                    .thenReturn(new PageImpl<>(List.of(testGroup), pageable, 1));

            ApiResponse<List<GroupResponse>> result = groupService.listGroups(1, 10, null, null, "u1", false);

            assertEquals(1, result.getData().size());
            verify(groupRepository, never()).findAllOrderByCreatedAtDesc(any());

            when(groupRepository.findVisibleToUserOrderByCreatedAtDesc("u1", true, "p", pageable))
                    .thenReturn(new PageImpl<>(List.of(), pageable, 0));
            assertTrue(groupService.listGroups(1, 10, true, "p", "u1", false).getData().isEmpty());
            verify(groupRepository, never()).findByIsActiveAndParentGroupIdOrderByCreatedAtDesc(anyBoolean(), anyString(), any());
        }
    }

    @Nested
    @DisplayName("Get Group Tests")
    class GetGroupTests {

        @Test
        @DisplayName("Should return parent, children, full history and only current active members")
        void shouldReturnFullGroup() {
            UserGroup parent = group("parent", "Parent", true);
            UserGroup child = group("child", "Child", true);
            testGroup.setParentGroup(parent);
            testGroup.setChildGroups(List.of(child));

            User stays = user("stays", "+911", UserStatus.ACTIVE);
            User left = user("left", "+912", UserStatus.ACTIVE);
            User deleted = user("deleted", "+913", UserStatus.DELETED);
            // newest first
            List<UserGroupMembership> history = List.of(
                    membership("m4", testGroup, left, GroupMembershipAction.REMOVED),
                    membership("m3", testGroup, deleted, GroupMembershipAction.ADDED),
                    membership("m2", testGroup, left, GroupMembershipAction.ADDED),
                    membership("m1", testGroup, stays, GroupMembershipAction.ADDED));

            when(groupRepository.findByIdWithParentAndChildren("test-group-id")).thenReturn(Optional.of(testGroup));
            lenient().when(membershipRepository.findByGroupIdWithUserOrderByCreatedAtDesc("test-group-id")).thenReturn(history);

            GroupResponse result = groupService.getGroupById("test-group-id");

            assertEquals("parent", result.getParentGroup().getId());
            assertEquals(1, result.getChildGroups().size());
            assertEquals("child", result.getChildGroups().get(0).getId());
            assertEquals(4, result.getMemberships().size());
            assertEquals("left", result.getMemberships().get(0).getUser().getId());
            assertEquals(1, result.getCurrentMembers().size());
            assertEquals("stays", result.getCurrentMembers().get(0).getId());
        }

        @Test
        @DisplayName("Should throw NotFound for unknown group")
        void shouldThrowWhenMissing() {
            when(groupRepository.findByIdWithParentAndChildren("x")).thenReturn(Optional.empty());

            NotFoundException ex = assertThrows(NotFoundException.class, () -> groupService.getGroupById("x"));
            assertEquals("Group not found", ex.getMessage());
        }

        @Test
        @DisplayName("getGroupMembers returns current members / throws for unknown group")
        void shouldGetGroupMembers() {
            when(groupRepository.existsById("test-group-id")).thenReturn(true);
            lenient().when(membershipRepository.findByGroupIdWithUserOrderByCreatedAtDesc("test-group-id"))
                    .thenReturn(List.of(membership("m1", testGroup, testUser, GroupMembershipAction.ADDED)));
            when(groupRepository.existsById("x")).thenReturn(false);

            assertEquals(1, groupService.getGroupMembers("test-group-id").size());
            assertThrows(NotFoundException.class, () -> groupService.getGroupMembers("x"));
        }
    }

    @Nested
    @DisplayName("Update Group Tests")
    class UpdateGroupTests {

        @BeforeEach
        void stubs() {
            lenient().when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));
            stubGroupSave();
        }

        @Test
        @DisplayName("Should rename a root group when the name is free at root level")
        void shouldRenameRootGroup() {
            UpdateGroupRequest request = new UpdateGroupRequest();
            request.setName("Renamed");
            when(groupRepository.existsByNameAndParentGroupIsNull("Renamed")).thenReturn(false);

            assertEquals("Renamed", groupService.updateGroup("test-group-id", request).getName());
        }

        @Test
        @DisplayName("Should reject a rename that collides at root level")
        void shouldRejectRootCollision() {
            UpdateGroupRequest request = new UpdateGroupRequest();
            request.setName("Taken");
            when(groupRepository.existsByNameAndParentGroupIsNull("Taken")).thenReturn(true);

            ConflictException ex = assertThrows(ConflictException.class,
                    () -> groupService.updateGroup("test-group-id", request));
            assertEquals("Group with this name already exists at this level", ex.getMessage());
            verify(groupRepository, never()).save(any());
        }

        @Test
        @DisplayName("Should check collisions among siblings for a subgroup")
        void shouldRejectSiblingCollision() {
            ReflectionTestUtils.setField(testGroup, "parentGroupId", "parent");
            UpdateGroupRequest request = new UpdateGroupRequest();
            request.setName("Sibling");
            when(groupRepository.existsByNameAndParentGroupId("Sibling", "parent")).thenReturn(true);

            assertThrows(ConflictException.class, () -> groupService.updateGroup("test-group-id", request));
            verify(groupRepository, never()).existsByNameAndParentGroupIsNull(any());
        }

        @Test
        @DisplayName("Should skip the collision check when the name is unchanged")
        void shouldSkipCheckForSameName() {
            UpdateGroupRequest request = new UpdateGroupRequest();
            request.setName("Test Group");

            groupService.updateGroup("test-group-id", request);

            verify(groupRepository, never()).existsByNameAndParentGroupIsNull(any());
        }

        @Test
        @DisplayName("Should update description and active flag; nulls leave fields untouched")
        void shouldUpdateDescriptionAndActive() {
            UpdateGroupRequest request = new UpdateGroupRequest();
            request.setDescription("New desc");
            request.setIsActive(false);

            GroupResponse result = groupService.updateGroup("test-group-id", request);

            assertEquals("Test Group", result.getName());
            assertEquals("New desc", result.getDescription());
            assertFalse(result.isActive());
        }

        @Test
        @DisplayName("Empty update changes nothing")
        void shouldHandleEmptyUpdate() {
            GroupResponse result = groupService.updateGroup("test-group-id", new UpdateGroupRequest());

            assertEquals("Test Group", result.getName());
            assertEquals("Test Description", result.getDescription());
            assertTrue(result.isActive());
        }

        @Test
        @DisplayName("Should throw NotFound for unknown group")
        void shouldThrowWhenMissing() {
            when(groupRepository.findById("x")).thenReturn(Optional.empty());

            assertThrows(NotFoundException.class, () -> groupService.updateGroup("x", new UpdateGroupRequest()));
        }
    }

    @Nested
    @DisplayName("Add User to Group Tests")
    class AddUserToGroupTests {

        @Test
        @DisplayName("Should add user to group successfully")
        void shouldAddUserToGroupSuccessfully() {
            when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(membershipRepository.isUserInGroup("test-user-id", "test-group-id")).thenReturn(false);
            when(cuidGenerator.generate()).thenReturn("membership-id");
            stubMembershipSave();

            MembershipResponse result = groupService.addUserToGroup("test-group-id", "test-user-id", "admin-user-id");

            assertEquals("membership-id", result.getId());
            assertEquals("test-user-id", result.getUserId());
            assertEquals("test-group-id", result.getGroupId());
            assertEquals(GroupMembershipAction.ADDED, result.getAction());
            assertEquals("admin-user-id", result.getPerformedBy());
        }

        @Test
        @DisplayName("Should throw NotFound when group missing")
        void shouldThrowWhenGroupMissing() {
            when(groupRepository.findById("x")).thenReturn(Optional.empty());

            assertThrows(NotFoundException.class, () -> groupService.addUserToGroup("x", "u", "admin"));
        }

        @Test
        @DisplayName("Should throw exception when group is inactive")
        void shouldThrowExceptionWhenGroupInactive() {
            testGroup.setActive(false);
            when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));

            assertThrows(BadRequestException.class,
                    () -> groupService.addUserToGroup("test-group-id", "test-user-id", "admin-user-id"));
            verifyNoInteractions(userRepository);
        }

        @Test
        @DisplayName("Should throw NotFound when user missing")
        void shouldThrowWhenUserMissing() {
            when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));
            when(userRepository.findById("x")).thenReturn(Optional.empty());

            NotFoundException ex = assertThrows(NotFoundException.class,
                    () -> groupService.addUserToGroup("test-group-id", "x", "admin"));
            assertEquals("User not found", ex.getMessage());
        }

        @Test
        @DisplayName("Should throw exception when user is inactive or deleted")
        void shouldThrowExceptionWhenUserInactive() {
            testUser.setStatus(UserStatus.DELETED);
            when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));

            BadRequestException ex = assertThrows(BadRequestException.class,
                    () -> groupService.addUserToGroup("test-group-id", "test-user-id", "admin-user-id"));
            assertEquals("User is not active", ex.getMessage());
        }

        @Test
        @DisplayName("Should throw exception when user already in group")
        void shouldThrowExceptionWhenUserAlreadyInGroup() {
            when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(membershipRepository.isUserInGroup("test-user-id", "test-group-id")).thenReturn(true);

            ConflictException ex = assertThrows(ConflictException.class,
                    () -> groupService.addUserToGroup("test-group-id", "test-user-id", "admin-user-id"));
            assertEquals("User is already in this group", ex.getMessage());
        }

        @Test
        @DisplayName("Should reject an add that would make the group a duplicate of another")
        void shouldRejectDuplicate() {
            UserGroup twin = group("twin", "Test Group", true);
            when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(membershipRepository.isUserInGroup("test-user-id", "test-group-id")).thenReturn(false);
            lenient().when(groupRepository.findByNameIgnoreCaseAndIsActiveTrueAndIdNot("Test Group", "test-group-id"))
                    .thenReturn(List.of(twin));
            lenient().when(membershipRepository.findByGroupIdWithUserOrderByCreatedAtDesc("twin"))
                    .thenReturn(List.of(membership("m", twin, testUser, GroupMembershipAction.ADDED)));

            assertThrows(ConflictException.class,
                    () -> groupService.addUserToGroup("test-group-id", "test-user-id", "admin"));
            verify(membershipRepository, never()).save(any());
        }
    }

    @Nested
    @DisplayName("Remove User from Group Tests")
    class RemoveUserFromGroupTests {

        @Test
        @DisplayName("Should remove user from group successfully")
        void shouldRemoveUserFromGroupSuccessfully() {
            when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(membershipRepository.isUserInGroup("test-user-id", "test-group-id")).thenReturn(true);
            when(cuidGenerator.generate()).thenReturn("membership-id");
            stubMembershipSave();

            MembershipResponse result = groupService.removeUserFromGroup("test-group-id", "test-user-id", "admin-user-id");

            assertEquals(GroupMembershipAction.REMOVED, result.getAction());
            assertEquals("admin-user-id", result.getPerformedBy());
        }

        @Test
        @DisplayName("Should throw exception when user not in group")
        void shouldThrowExceptionWhenUserNotInGroup() {
            when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(membershipRepository.isUserInGroup("test-user-id", "test-group-id")).thenReturn(false);

            BadRequestException ex = assertThrows(BadRequestException.class,
                    () -> groupService.removeUserFromGroup("test-group-id", "test-user-id", "admin-user-id"));
            assertEquals("User is not in this group", ex.getMessage());
        }

        @Test
        @DisplayName("Should throw NotFound for unknown group or user")
        void shouldThrowWhenMissing() {
            when(groupRepository.findById("x")).thenReturn(Optional.empty());
            when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));
            when(userRepository.findById("ghost")).thenReturn(Optional.empty());

            assertThrows(NotFoundException.class, () -> groupService.removeUserFromGroup("x", "u", "a"));
            assertThrows(NotFoundException.class, () -> groupService.removeUserFromGroup("test-group-id", "ghost", "a"));
        }
    }

    @Nested
    @DisplayName("Delete Group Tests")
    class DeleteGroupTests {

        @Test
        @DisplayName("Should soft delete group successfully")
        void shouldSoftDeleteGroupSuccessfully() {
            when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));
            when(groupRepository.countActiveChildGroups("test-group-id")).thenReturn(0);
            when(groupRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            var result = groupService.deleteGroup("test-group-id");

            assertFalse(result.isActive());
            verify(groupRepository, never()).delete(any());
        }

        @Test
        @DisplayName("Should throw exception when group has active children")
        void shouldThrowExceptionWhenGroupHasActiveChildren() {
            when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));
            when(groupRepository.countActiveChildGroups("test-group-id")).thenReturn(2);

            BadRequestException ex = assertThrows(BadRequestException.class,
                    () -> groupService.deleteGroup("test-group-id"));
            assertEquals("Cannot delete group with active child groups", ex.getMessage());
        }

        @Test
        @DisplayName("Should throw exception when group not found")
        void shouldThrowExceptionWhenGroupNotFound() {
            when(groupRepository.findById("non-existent")).thenReturn(Optional.empty());

            assertThrows(NotFoundException.class, () -> groupService.deleteGroup("non-existent"));
        }
    }

    @Nested
    @DisplayName("History & User Groups Tests")
    class HistoryTests {

        @Test
        @DisplayName("getGroupHistory without userId returns all memberships with user summary")
        void shouldReturnFullHistory() {
            when(groupRepository.existsById("test-group-id")).thenReturn(true);
            lenient().when(membershipRepository.findByGroupIdWithUserOrderByCreatedAtDesc("test-group-id"))
                    .thenReturn(List.of(membership("m1", testGroup, testUser, GroupMembershipAction.ADDED)));

            List<MembershipResponse> result = groupService.getGroupHistory("test-group-id", null);

            assertEquals(1, result.size());
            assertEquals("test-user-id", result.get(0).getUser().getId());
            assertEquals("ACTIVE", result.get(0).getUser().getStatus());
        }

        @Test
        @DisplayName("getGroupHistory with userId filters by user")
        void shouldFilterHistoryByUser() {
            when(groupRepository.existsById("test-group-id")).thenReturn(true);
            when(membershipRepository.findByGroupIdAndUserIdWithUserOrderByCreatedAtDesc("test-group-id", "test-user-id"))
                    .thenReturn(List.of());

            assertTrue(groupService.getGroupHistory("test-group-id", "test-user-id").isEmpty());
            verify(membershipRepository, never()).findByGroupIdWithUserOrderByCreatedAtDesc(any());
        }

        @Test
        @DisplayName("getGroupHistory throws for unknown group")
        void shouldThrowForUnknownGroup() {
            when(groupRepository.existsById("x")).thenReturn(false);

            assertThrows(NotFoundException.class, () -> groupService.getGroupHistory("x", null));
        }

        @Test
        @DisplayName("getUserGroups returns only active groups whose latest action is ADDED")
        void shouldReturnCurrentGroups() {
            UserGroup current = group("current", "Current", true);
            UserGroup left = group("left", "Left", true);
            UserGroup inactive = group("inactive", "Inactive", false);
            UserGroup vanished = group("vanished", "Vanished", true);
            when(userRepository.existsById("test-user-id")).thenReturn(true);
            when(membershipRepository.findByUserIdWithGroupOrderByCreatedAtDesc("test-user-id")).thenReturn(List.of(
                    membership("m5", left, testUser, GroupMembershipAction.REMOVED),
                    membership("m4", current, testUser, GroupMembershipAction.ADDED),
                    membership("m3", left, testUser, GroupMembershipAction.ADDED),
                    membership("m2", inactive, testUser, GroupMembershipAction.ADDED),
                    membership("m1", vanished, testUser, GroupMembershipAction.ADDED)));
            when(groupRepository.findById("current")).thenReturn(Optional.of(current));
            when(groupRepository.findById("inactive")).thenReturn(Optional.of(inactive));
            when(groupRepository.findById("vanished")).thenReturn(Optional.empty());

            List<GroupResponse> result = groupService.getUserGroups("test-user-id");

            assertEquals(1, result.size());
            assertEquals("current", result.get(0).getId());
        }

        @Test
        @DisplayName("getUserGroups throws for unknown user")
        void shouldThrowForUnknownUser() {
            when(userRepository.existsById("x")).thenReturn(false);

            assertThrows(NotFoundException.class, () -> groupService.getUserGroups("x"));
        }
    }
}
