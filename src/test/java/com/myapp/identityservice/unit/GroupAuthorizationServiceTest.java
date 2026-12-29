package com.myapp.identityservice.unit;

import com.myapp.identityservice.domain.UserGroup;
import com.myapp.identityservice.exception.NotFoundException;
import com.myapp.identityservice.repository.UserGroupMembershipRepository;
import com.myapp.identityservice.repository.UserGroupRepository;
import com.myapp.identityservice.security.SecurityUtils;
import com.myapp.identityservice.service.GroupAuthorizationService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GroupAuthorizationServiceTest {

    @Mock
    private UserGroupRepository groupRepository;

    @Mock
    private UserGroupMembershipRepository membershipRepository;

    @Mock
    private SecurityUtils securityUtils;

    @InjectMocks
    private GroupAuthorizationService authorization;

    private UserGroup group;

    @BeforeEach
    void setUp() {
        group = new UserGroup();
        group.setId("g1");
        group.setName("Trip");
        group.setActive(true);
        group.setCreatedBy("creator");
        lenient().when(groupRepository.findById("g1")).thenReturn(Optional.of(group));
    }

    private void caller(String userId, boolean admin) {
        lenient().when(securityUtils.getCurrentUserId()).thenReturn(userId);
        lenient().when(securityUtils.isAdmin()).thenReturn(admin);
    }

    @Nested
    @DisplayName("requireMember")
    class RequireMemberTests {

        @Test
        @DisplayName("Current member passes")
        void memberPasses() {
            caller("member", false);
            when(membershipRepository.isUserInGroup("member", "g1")).thenReturn(true);

            assertDoesNotThrow(() -> authorization.requireMember("g1"));
        }

        @Test
        @DisplayName("Creator passes without a membership row")
        void creatorPasses() {
            caller("creator", false);

            assertDoesNotThrow(() -> authorization.requireMember("g1"));
            verify(membershipRepository, never()).findLatestByUserIdAndGroupId(any(), any());
        }

        @Test
        @DisplayName("Platform admin passes")
        void adminPasses() {
            caller("boss", true);

            assertDoesNotThrow(() -> authorization.requireMember("g1"));
            verifyNoInteractions(membershipRepository);
        }

        @Test
        @DisplayName("Outsider is masked as 404 'Group not found'")
        void outsiderMaskedAs404() {
            caller("stranger", false);
            when(membershipRepository.isUserInGroup("stranger", "g1")).thenReturn(false);

            NotFoundException ex = assertThrows(NotFoundException.class, () -> authorization.requireMember("g1"));
            assertEquals("Group not found", ex.getMessage());
        }

        @Test
        @DisplayName("Anonymous caller (no userId in context) is masked as 404")
        void anonymousMaskedAs404() {
            caller(null, false);

            assertThrows(NotFoundException.class, () -> authorization.requireMember("g1"));
            verifyNoInteractions(membershipRepository);
        }

        @Test
        @DisplayName("Unknown group -> 404")
        void unknownGroup() {
            when(groupRepository.findById("missing")).thenReturn(Optional.empty());

            assertThrows(NotFoundException.class, () -> authorization.requireMember("missing"));
        }
    }

    @Nested
    @DisplayName("requireManager")
    class RequireManagerTests {

        @Test
        @DisplayName("Creator and platform admin pass")
        void creatorAndAdminPass() {
            caller("creator", false);
            assertDoesNotThrow(() -> authorization.requireManager("g1"));

            caller("boss", true);
            assertDoesNotThrow(() -> authorization.requireManager("g1"));
        }

        @Test
        @DisplayName("Member who is not the creator -> 403")
        void memberGets403() {
            caller("member", false);
            when(membershipRepository.isUserInGroup("member", "g1")).thenReturn(true);

            assertThrows(AccessDeniedException.class, () -> authorization.requireManager("g1"));
        }

        @Test
        @DisplayName("Outsider is masked as 404 'Group not found'")
        void outsiderMaskedAs404() {
            caller("stranger", false);
            when(membershipRepository.isUserInGroup("stranger", "g1")).thenReturn(false);

            NotFoundException ex = assertThrows(NotFoundException.class, () -> authorization.requireManager("g1"));
            assertEquals("Group not found", ex.getMessage());
        }

        @Test
        @DisplayName("Unknown group -> 404")
        void unknownGroup() {
            when(groupRepository.findById("missing")).thenReturn(Optional.empty());

            assertThrows(NotFoundException.class, () -> authorization.requireManager("missing"));
        }
    }

    @Nested
    @DisplayName("canManage")
    class CanManageTests {

        @Test
        @DisplayName("Creator and admin can manage; others and null callers cannot")
        void canManageMatrix() {
            caller("creator", false);
            assertTrue(authorization.canManage(group, "creator"));

            caller("other", false);
            assertFalse(authorization.canManage(group, "other"));
            assertFalse(authorization.canManage(group, null));

            caller("boss", true);
            assertTrue(authorization.canManage(group, "boss"));
        }

        @Test
        @DisplayName("Legacy group without createdBy is creator-managed by nobody (admin only)")
        void legacyGroupWithoutCreator() {
            group.setCreatedBy(null);
            caller("someone", false);

            assertFalse(authorization.canManage(group, "someone"));
        }
    }
}
