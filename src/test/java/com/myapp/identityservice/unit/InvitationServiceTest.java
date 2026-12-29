package com.myapp.identityservice.unit;

import com.myapp.identityservice.client.WowServiceClient;
import com.myapp.identityservice.domain.*;
import com.myapp.identityservice.dto.request.OnboardUserRequest;
import com.myapp.identityservice.dto.response.InvitationResponse;
import com.myapp.identityservice.dto.response.OnboardUserResponse;
import com.myapp.identityservice.event.EventPublisher;
import com.myapp.identityservice.exception.BadRequestException;
import com.myapp.identityservice.exception.ConflictException;
import com.myapp.identityservice.exception.NotFoundException;
import com.myapp.identityservice.repository.GroupInvitationRepository;
import com.myapp.identityservice.repository.UserGroupMembershipRepository;
import com.myapp.identityservice.repository.UserGroupRepository;
import com.myapp.identityservice.repository.UserRepository;
import com.myapp.identityservice.service.ContextInvitationService;
import com.myapp.identityservice.service.InvitationService;
import com.myapp.identityservice.util.CuidGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InvitationServiceTest {

    @Mock
    private GroupInvitationRepository invitationRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private UserGroupRepository groupRepository;

    @Mock
    private UserGroupMembershipRepository membershipRepository;

    @Mock
    private CuidGenerator cuidGenerator;

    @Mock
    private ContextInvitationService contextInvitationService;

    @Mock
    private EventPublisher eventPublisher;

    @Mock
    private WowServiceClient wowServiceClient;

    @InjectMocks
    private InvitationService invitationService;

    private UserGroup testGroup;
    private User testUser;
    private Invitation testInvitation;

    @BeforeEach
    void setUp() {
        testGroup = new UserGroup();
        testGroup.setId("test-group-id");
        testGroup.setName("Test Group");
        testGroup.setActive(true);
        testGroup.setCreatedAt(Instant.now());
        testGroup.setUpdatedAt(Instant.now());

        testUser = new User();
        testUser.setId("test-user-id");
        testUser.setAuthUserId("test-auth-user-id");
        testUser.setName("Test User");
        testUser.setEmail("test@example.com");
        testUser.setPhone("+1234567890");
        testUser.setIdentityKey("+1234567890");
        testUser.setIdentityType(IdentityType.PHONE);
        testUser.setStatus(UserStatus.ACTIVE);
        testUser.setVerified(true);
        testUser.setCreatedAt(Instant.now());
        testUser.setUpdatedAt(Instant.now());

        testInvitation = new Invitation();
        testInvitation.setId("test-invitation-id");
        testInvitation.setGroup(testGroup);
        testInvitation.setIdentifier("+1234567890");
        testInvitation.setIdentifierType(Invitation.IdentifierType.PHONE);
        testInvitation.setInviteeName("Invited User");
        testInvitation.setStatus(InvitationStatus.PENDING);
        testInvitation.setInvitedBy("inviter-user-id");
        testInvitation.setCreatedAt(Instant.now());
        testInvitation.setExpiresAt(Instant.now().plus(30, ChronoUnit.DAYS));
    }

    private OnboardUserRequest onboardRequest(String authUserId, String email, String phone) {
        OnboardUserRequest request = new OnboardUserRequest();
        request.setAuthUserId(authUserId);
        request.setName("New User");
        request.setEmail(email);
        request.setPhone(phone);
        return request;
    }

    private void stubUserSave() {
        lenient().when(userRepository.save(any())).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            u.setCreatedAt(Instant.now());
            u.setUpdatedAt(Instant.now());
            return u;
        });
    }

    private void stubNoPendingInvitations() {
        lenient().when(invitationRepository.findPendingByEmailOrPhoneWithGroup(any(), any(), any()))
                .thenReturn(Collections.emptyList());
    }

    private User captureSavedUser() {
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        return captor.getValue();
    }

    @Nested
    @DisplayName("Create Invitation Tests")
    class CreateInvitationTests {

        private void stubHappyPath() {
            when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));
            when(invitationRepository.existsPendingInvitation(any(), eq("test-group-id"), any())).thenReturn(false);
            when(cuidGenerator.generate()).thenReturn("new-invitation-id");
            when(invitationRepository.save(any())).thenAnswer(inv -> {
                Invitation i = inv.getArgument(0);
                i.setCreatedAt(Instant.now());
                i.setExpiresAt(Instant.now().plus(30, ChronoUnit.DAYS));
                return i;
            });
        }

        @Test
        @DisplayName("Should create invitation successfully")
        void shouldCreateInvitationSuccessfully() {
            stubHappyPath();

            InvitationResponse result = invitationService.createInvitation(
                    "test-group-id", "+1234567890", "John Doe", "inviter-id");

            assertEquals("new-invitation-id", result.getId());
            assertEquals("PENDING", result.getStatus());
            assertEquals("Test Group", result.getGroupName());
            assertEquals("+1234567890", result.getIdentifier());
            assertEquals("PHONE", result.getIdentifierType());
            assertEquals("John Doe", result.getInviteeName());
            assertEquals("inviter-id", result.getInvitedBy());
        }

        @Test
        @DisplayName("Should throw exception when group not found")
        void shouldThrowExceptionWhenGroupNotFound() {
            when(groupRepository.findById("non-existent")).thenReturn(Optional.empty());

            assertThrows(NotFoundException.class, () ->
                    invitationService.createInvitation("non-existent", "+1234567890", "John", "inviter"));
        }

        @Test
        @DisplayName("Should throw exception when group is inactive")
        void shouldThrowExceptionWhenGroupInactive() {
            testGroup.setActive(false);
            when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));

            BadRequestException ex = assertThrows(BadRequestException.class, () ->
                    invitationService.createInvitation("test-group-id", "+1234567890", "John", "inviter"));
            assertEquals("Group is not active", ex.getMessage());
        }

        @Test
        @DisplayName("Should throw exception when pending invitation already exists")
        void shouldThrowExceptionWhenInvitationExists() {
            when(groupRepository.findById("test-group-id")).thenReturn(Optional.of(testGroup));
            when(invitationRepository.existsPendingInvitation(eq("+1234567890"), eq("test-group-id"), any()))
                    .thenReturn(true);

            ConflictException ex = assertThrows(ConflictException.class, () ->
                    invitationService.createInvitation("test-group-id", "+1234567890", "John", "inviter"));
            assertEquals("An invitation for this identifier already exists for this group", ex.getMessage());
            verify(invitationRepository, never()).save(any());
        }

        @Test
        @DisplayName("Should normalize email identifier")
        void shouldNormalizeEmailIdentifier() {
            stubHappyPath();

            invitationService.createInvitation("test-group-id", "  TEST@EXAMPLE.COM ", "John", "inviter");

            ArgumentCaptor<Invitation> captor = ArgumentCaptor.forClass(Invitation.class);
            verify(invitationRepository).save(captor.capture());
            assertEquals("test@example.com", captor.getValue().getIdentifier());
            assertEquals(Invitation.IdentifierType.EMAIL, captor.getValue().getIdentifierType());
        }

        @ParameterizedTest(name = "''{0}'' -> {1}")
        @CsvSource(delimiter = '|', value = {
                "+91 98765 43210 | +919876543210",
                "91-98765-43210  | +919876543210",
                "(91) 98765.43210| +919876543210",
                "+1-(555)-123-4567| +15551234567"
        })
        @DisplayName("Should normalise phone identifier variants to E.164-ish form")
        void shouldNormalisePhoneVariants(String raw, String expected) {
            stubHappyPath();

            invitationService.createInvitation("test-group-id", raw, null, "inviter");

            ArgumentCaptor<Invitation> captor = ArgumentCaptor.forClass(Invitation.class);
            verify(invitationRepository).save(captor.capture());
            assertEquals(expected, captor.getValue().getIdentifier());
            assertEquals(Invitation.IdentifierType.PHONE, captor.getValue().getIdentifierType());
            assertNull(captor.getValue().getInviteeName());
        }
    }

    @Nested
    @DisplayName("Onboard User Tests")
    class OnboardUserTests {

        @Test
        @DisplayName("Should create new user and resolve invitations")
        void shouldCreateUserAndResolveInvitations() {
            OnboardUserRequest request = onboardRequest("new-auth-user-id", "newuser@example.com", "+9876543210");
            request.setIsVerified(true);

            when(userRepository.findByAuthUserId("new-auth-user-id")).thenReturn(Optional.empty());
            when(userRepository.findByIdentityKey("+9876543210")).thenReturn(Optional.empty());
            when(userRepository.findByPhone("+9876543210")).thenReturn(Optional.empty());
            when(userRepository.findByEmail("newuser@example.com")).thenReturn(Optional.empty());
            stubUserSave();
            when(invitationRepository.findPendingByEmailOrPhoneWithGroup(eq("newuser@example.com"), eq("+9876543210"), any()))
                    .thenReturn(Collections.singletonList(testInvitation));
            when(membershipRepository.isUserInGroup("new-auth-user-id", "test-group-id")).thenReturn(false);
            when(cuidGenerator.generate()).thenReturn("membership-id");
            when(membershipRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(invitationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            OnboardUserResponse result = invitationService.onboardUser(request);

            assertTrue(result.isUserCreated());
            assertEquals(1, result.getInvitationsResolved());
            assertEquals("new-auth-user-id", result.getUser().getId());
            assertEquals("new-auth-user-id", result.getUser().getAuthUserId());
            OnboardUserResponse.ResolvedInvitation resolved = result.getResolvedInvitations().get(0);
            assertTrue(resolved.isMembershipCreated());
            assertEquals("test-group-id", resolved.getGroupId());
            assertEquals("Test Group", resolved.getGroupName());
            assertEquals("inviter-user-id", resolved.getInvitedBy());
            assertEquals(InvitationStatus.ACCEPTED, testInvitation.getStatus());
            assertEquals("new-auth-user-id", testInvitation.getResolvedUserId());
            assertNotNull(testInvitation.getResolvedAt());

            ArgumentCaptor<UserGroupMembership> m = ArgumentCaptor.forClass(UserGroupMembership.class);
            verify(membershipRepository).save(m.capture());
            assertEquals("inviter-user-id", m.getValue().getPerformedBy());
            assertEquals(GroupMembershipAction.ADDED, m.getValue().getAction());
            verify(contextInvitationService).autoAcceptPendingInvitations("new-auth-user-id");
        }

        @Test
        @DisplayName("New user gets id=authUserId, phone identity, verified by default, ACTIVE, limit 50")
        void shouldPopulateNewUserFields() {
            OnboardUserRequest request = onboardRequest("auth-1", "  Mixed@Case.COM ", "91 98765-43210");
            when(userRepository.findByAuthUserId("auth-1")).thenReturn(Optional.empty());
            stubUserSave();
            stubNoPendingInvitations();

            invitationService.onboardUser(request);

            User saved = captureSavedUser();
            assertEquals("auth-1", saved.getId());
            assertEquals("auth-1", saved.getAuthUserId());
            assertEquals("New User", saved.getName());
            assertEquals("mixed@case.com", saved.getEmail());
            assertEquals("+919876543210", saved.getPhone());
            assertEquals("+919876543210", saved.getIdentityKey());
            assertEquals(IdentityType.PHONE, saved.getIdentityType());
            assertTrue(saved.isVerified());
            assertEquals(UserStatus.ACTIVE, saved.getStatus());
            assertEquals(50, saved.getDefaultMonthlyTaskLimit());
        }

        @Test
        @DisplayName("Email-only onboarding uses the email as identity key")
        void shouldUseEmailIdentityWhenNoPhone() {
            OnboardUserRequest request = onboardRequest("auth-1", "Only@Email.com", null);
            when(userRepository.findByAuthUserId("auth-1")).thenReturn(Optional.empty());
            when(userRepository.findByIdentityKey("only@email.com")).thenReturn(Optional.empty());
            when(userRepository.findByEmail("only@email.com")).thenReturn(Optional.empty());
            stubUserSave();
            stubNoPendingInvitations();

            invitationService.onboardUser(request);

            User saved = captureSavedUser();
            assertEquals("only@email.com", saved.getIdentityKey());
            assertEquals(IdentityType.EMAIL, saved.getIdentityType());
            assertNull(saved.getPhone());
            verify(userRepository, never()).findByPhone(any());
        }

        @Test
        @DisplayName("Blank phone/email are treated as absent")
        void shouldTreatBlankAsAbsent() {
            OnboardUserRequest request = onboardRequest("auth-1", "   ", "+919876543210");
            when(userRepository.findByAuthUserId("auth-1")).thenReturn(Optional.empty());
            stubUserSave();
            stubNoPendingInvitations();

            invitationService.onboardUser(request);

            User saved = captureSavedUser();
            assertNull(saved.getEmail());
            verify(userRepository, never()).findByEmail(any());
            verify(invitationRepository).findPendingByEmailOrPhoneWithGroup(isNull(), eq("+919876543210"), any());
        }

        @Test
        @DisplayName("Explicit isVerified=false is respected for new users")
        void shouldRespectIsVerifiedFalse() {
            OnboardUserRequest request = onboardRequest("auth-1", null, "+919876543210");
            request.setIsVerified(false);
            when(userRepository.findByAuthUserId("auth-1")).thenReturn(Optional.empty());
            stubUserSave();
            stubNoPendingInvitations();

            invitationService.onboardUser(request);

            assertFalse(captureSavedUser().isVerified());
        }

        @Test
        @DisplayName("Should be idempotent - return existing user on retry without saving")
        void shouldBeIdempotentOnRetry() {
            OnboardUserRequest request = onboardRequest("test-auth-user-id", "test@example.com", "+1234567890");
            request.setName("Test User"); // unchanged name: nothing to overwrite

            when(userRepository.findByAuthUserId("test-auth-user-id")).thenReturn(Optional.of(testUser));
            stubNoPendingInvitations();

            OnboardUserResponse result = invitationService.onboardUser(request);

            assertFalse(result.isUserCreated());
            assertEquals(0, result.getInvitationsResolved());
            assertEquals("test-user-id", result.getUser().getId());
            verify(userRepository, never()).save(any());
            verify(userRepository, never()).findByIdentityKey(any());
            verifyNoInteractions(eventPublisher);
        }

        @Test
        @DisplayName("Registration overwrites a placeholder-seeded name with the user's own chosen name " +
                "and publishes USER_NAME_UPDATED")
        void shouldOverwritePlaceholderSeededName() {
            // Another user's contact alias seeded this name via resolve-or-create
            testUser.setName("Mom (ghost name)");
            OnboardUserRequest request = onboardRequest("test-auth-user-id", "test@example.com", "+1234567890");
            request.setName("Real Name");

            when(userRepository.findByAuthUserId("test-auth-user-id")).thenReturn(Optional.of(testUser));
            stubUserSave();
            stubNoPendingInvitations();

            invitationService.onboardUser(request);

            assertEquals("Real Name", testUser.getName());
            verify(userRepository).save(testUser);
            verify(eventPublisher).publishUserNameUpdated(eq("test-user-id"), eq("Real Name"), anyLong());
        }

        @Test
        @DisplayName("A blank onboarding name never clears the existing name")
        void shouldIgnoreBlankNameOnRepeatOnboarding() {
            OnboardUserRequest request = onboardRequest("test-auth-user-id", "test@example.com", "+1234567890");
            request.setName("   ");

            when(userRepository.findByAuthUserId("test-auth-user-id")).thenReturn(Optional.of(testUser));
            stubNoPendingInvitations();

            invitationService.onboardUser(request);

            assertEquals("Test User", testUser.getName());
            verify(userRepository, never()).save(any());
            verifyNoInteractions(eventPublisher);
        }

        @Test
        @DisplayName("Existing user: backfills identityKey (phone), verified flag, missing phone and email")
        void shouldBackfillExistingUser() {
            testUser.setIdentityKey(null);
            testUser.setIdentityType(null);
            testUser.setVerified(false);
            testUser.setPhone(null);
            testUser.setEmail(null);
            OnboardUserRequest request = onboardRequest("test-auth-user-id", "Test@Example.com", "+91 98765 43210");
            when(userRepository.findByAuthUserId("test-auth-user-id")).thenReturn(Optional.of(testUser));
            stubUserSave();
            stubNoPendingInvitations();

            OnboardUserResponse result = invitationService.onboardUser(request);

            assertFalse(result.isUserCreated());
            assertEquals("+919876543210", testUser.getIdentityKey());
            assertEquals(IdentityType.PHONE, testUser.getIdentityType());
            assertTrue(testUser.isVerified());
            assertEquals("+919876543210", testUser.getPhone());
            assertEquals("test@example.com", testUser.getEmail());
            verify(userRepository).save(testUser);
        }

        @Test
        @DisplayName("Existing user: backfills email identity when no phone is given")
        void shouldBackfillEmailIdentity() {
            testUser.setIdentityKey(null);
            OnboardUserRequest request = onboardRequest("test-auth-user-id", "test@example.com", null);
            when(userRepository.findByAuthUserId("test-auth-user-id")).thenReturn(Optional.of(testUser));
            stubUserSave();
            stubNoPendingInvitations();

            invitationService.onboardUser(request);

            assertEquals("test@example.com", testUser.getIdentityKey());
            assertEquals(IdentityType.EMAIL, testUser.getIdentityType());
        }

        @Test
        @DisplayName("Existing user: verified flag alone triggers a save; existing phone/email are not overwritten")
        void shouldOnlyVerifyExistingUser() {
            testUser.setVerified(false);
            OnboardUserRequest request = onboardRequest("test-auth-user-id", "other@example.com", "+19999999999");
            when(userRepository.findByAuthUserId("test-auth-user-id")).thenReturn(Optional.of(testUser));
            stubUserSave();
            stubNoPendingInvitations();

            invitationService.onboardUser(request);

            assertTrue(testUser.isVerified());
            assertEquals("+1234567890", testUser.getPhone());
            assertEquals("test@example.com", testUser.getEmail());
            assertEquals("+1234567890", testUser.getIdentityKey());
            verify(userRepository).save(testUser);
        }

        @Test
        @DisplayName("Links an unlinked placeholder found by identityKey (not counted as created)")
        void shouldLinkPlaceholderByIdentityKey() {
            User placeholder = new User();
            placeholder.setId("placeholder-id");
            placeholder.setIdentityKey("+919876543210");
            placeholder.setIdentityType(IdentityType.PHONE);
            placeholder.setPhone("+919876543210");
            placeholder.setVerified(false);
            placeholder.setDefaultMonthlyTaskLimit(0);
            OnboardUserRequest request = onboardRequest("auth-1", "Real@User.com", "+919876543210");

            when(userRepository.findByAuthUserId("auth-1")).thenReturn(Optional.empty());
            when(userRepository.findByIdentityKey("+919876543210")).thenReturn(Optional.of(placeholder));
            stubUserSave();
            stubNoPendingInvitations();

            OnboardUserResponse result = invitationService.onboardUser(request);

            assertFalse(result.isUserCreated());
            assertEquals("placeholder-id", result.getUser().getId());
            assertEquals("auth-1", placeholder.getAuthUserId());
            assertEquals("New User", placeholder.getName());
            assertEquals("real@user.com", placeholder.getEmail());
            assertTrue(placeholder.isVerified());
            assertEquals(50, placeholder.getDefaultMonthlyTaskLimit());
            verify(userRepository, never()).findByPhone(any());
            verify(contextInvitationService).autoAcceptPendingInvitations("placeholder-id");
        }

        @Test
        @DisplayName("Placeholder linking honours explicit isVerified=false")
        void shouldLinkPlaceholderUnverified() {
            User placeholder = new User();
            placeholder.setId("placeholder-id");
            placeholder.setIdentityKey("+919876543210");
            OnboardUserRequest request = onboardRequest("auth-1", null, "+919876543210");
            request.setIsVerified(false);
            when(userRepository.findByAuthUserId("auth-1")).thenReturn(Optional.empty());
            when(userRepository.findByIdentityKey("+919876543210")).thenReturn(Optional.of(placeholder));
            stubUserSave();
            stubNoPendingInvitations();

            invitationService.onboardUser(request);

            assertFalse(placeholder.isVerified());
        }

        @Test
        @DisplayName("Links a legacy placeholder found by phone column, backfilling identity fields")
        void shouldLinkLegacyPlaceholderByPhone() {
            User legacy = new User();
            legacy.setId("legacy-id");
            legacy.setPhone("+919876543210");
            OnboardUserRequest request = onboardRequest("auth-1", "a@b.com", "+919876543210");
            when(userRepository.findByAuthUserId("auth-1")).thenReturn(Optional.empty());
            when(userRepository.findByIdentityKey("+919876543210")).thenReturn(Optional.empty());
            when(userRepository.findByPhone("+919876543210")).thenReturn(Optional.of(legacy));
            stubUserSave();
            stubNoPendingInvitations();

            OnboardUserResponse result = invitationService.onboardUser(request);

            assertFalse(result.isUserCreated());
            assertEquals("legacy-id", result.getUser().getId());
            assertEquals("auth-1", legacy.getAuthUserId());
            assertEquals("+919876543210", legacy.getIdentityKey());
            assertEquals(IdentityType.PHONE, legacy.getIdentityType());
            assertEquals("a@b.com", legacy.getEmail());
            assertTrue(legacy.isVerified());
            assertEquals(50, legacy.getDefaultMonthlyTaskLimit());
            verify(userRepository, never()).findByEmail(any());
        }

        @Test
        @DisplayName("Falls back to the email column when no legacy placeholder matches the phone")
        void shouldLinkLegacyPlaceholderByEmail() {
            User legacy = new User();
            legacy.setId("legacy-id");
            legacy.setEmail("a@b.com");
            OnboardUserRequest request = onboardRequest("auth-1", "A@B.com", "+919876543210");
            when(userRepository.findByAuthUserId("auth-1")).thenReturn(Optional.empty());
            when(userRepository.findByIdentityKey("+919876543210")).thenReturn(Optional.empty());
            when(userRepository.findByPhone("+919876543210")).thenReturn(Optional.empty());
            when(userRepository.findByEmail("a@b.com")).thenReturn(Optional.of(legacy));
            stubUserSave();
            stubNoPendingInvitations();

            OnboardUserResponse result = invitationService.onboardUser(request);

            assertFalse(result.isUserCreated());
            assertEquals("auth-1", legacy.getAuthUserId());
            assertEquals("+919876543210", legacy.getPhone());
            assertEquals("+919876543210", legacy.getIdentityKey());
        }

        @Test
        @DisplayName("Identity-key match that is already linked to another auth user falls through to the conflict checks")
        void shouldNotRelinkLinkedIdentityKeyMatch() {
            User linked = new User();
            linked.setId("other");
            linked.setAuthUserId("other-auth");
            linked.setPhone("+919876543210");
            OnboardUserRequest request = onboardRequest("auth-1", null, "+919876543210");
            when(userRepository.findByAuthUserId("auth-1")).thenReturn(Optional.empty());
            when(userRepository.findByIdentityKey("+919876543210")).thenReturn(Optional.of(linked));
            when(userRepository.findByPhone("+919876543210")).thenReturn(Optional.of(linked));

            ConflictException ex = assertThrows(ConflictException.class, () -> invitationService.onboardUser(request));
            assertEquals("User with this phone already exists", ex.getMessage());
            assertEquals("other-auth", linked.getAuthUserId());
            verify(userRepository, never()).save(any());
        }

        @Test
        @DisplayName("Should throw phone conflict when a verified user already owns the phone")
        void shouldThrowPhoneConflict() {
            User owner = new User();
            owner.setId("owner");
            owner.setAuthUserId("owner-auth");
            owner.setPhone("+919876543210");
            OnboardUserRequest request = onboardRequest("auth-1", "x@y.com", "+919876543210");
            when(userRepository.findByAuthUserId("auth-1")).thenReturn(Optional.empty());
            when(userRepository.findByIdentityKey("+919876543210")).thenReturn(Optional.empty());
            when(userRepository.findByPhone("+919876543210")).thenReturn(Optional.of(owner));

            ConflictException ex = assertThrows(ConflictException.class, () -> invitationService.onboardUser(request));
            assertEquals("User with this phone already exists", ex.getMessage());
        }

        @Test
        @DisplayName("Should throw exception when email already exists for different user")
        void shouldThrowExceptionWhenEmailExists() {
            User owner = new User();
            owner.setId("owner");
            owner.setAuthUserId("owner-auth");
            owner.setEmail("existing@example.com");
            owner.setPhone("+911111111111");
            OnboardUserRequest request = onboardRequest("new-auth-user-id", "existing@example.com", "+9999999999");

            when(userRepository.findByAuthUserId("new-auth-user-id")).thenReturn(Optional.empty());
            when(userRepository.findByIdentityKey("+9999999999")).thenReturn(Optional.empty());
            when(userRepository.findByPhone("+9999999999")).thenReturn(Optional.empty());
            when(userRepository.findByEmail("existing@example.com")).thenReturn(Optional.of(owner));

            ConflictException ex = assertThrows(ConflictException.class, () -> invitationService.onboardUser(request));
            assertEquals("User with this email already exists", ex.getMessage());
            verify(userRepository, never()).save(any());
            verifyNoInteractions(contextInvitationService);
        }

        @Test
        @DisplayName("Should resolve multiple invitations for same user")
        void shouldResolveMultipleInvitations() {
            OnboardUserRequest request = onboardRequest("new-auth-user-id", "newuser@example.com", "+9876543210");

            UserGroup group2 = new UserGroup();
            group2.setId("group-2-id");
            group2.setName("Group 2");
            group2.setActive(true);

            Invitation invitation2 = new Invitation();
            invitation2.setId("invitation-2-id");
            invitation2.setGroup(group2);
            invitation2.setIdentifier("newuser@example.com");
            invitation2.setIdentifierType(Invitation.IdentifierType.EMAIL);
            invitation2.setStatus(InvitationStatus.PENDING);
            invitation2.setInvitedBy("inviter-2");
            invitation2.setCreatedAt(Instant.now());
            invitation2.setExpiresAt(Instant.now().plus(30, ChronoUnit.DAYS));

            when(userRepository.findByAuthUserId("new-auth-user-id")).thenReturn(Optional.empty());
            stubUserSave();
            when(invitationRepository.findPendingByEmailOrPhoneWithGroup(any(), any(), any()))
                    .thenReturn(Arrays.asList(testInvitation, invitation2));
            when(membershipRepository.isUserInGroup(any(), any())).thenReturn(false);
            when(cuidGenerator.generate()).thenReturn("membership-1", "membership-2");
            when(membershipRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
            when(invitationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            OnboardUserResponse result = invitationService.onboardUser(request);

            assertTrue(result.isUserCreated());
            assertEquals(2, result.getInvitationsResolved());
            verify(membershipRepository, times(2)).save(any());
        }

        @Test
        @DisplayName("Should skip invitation for inactive group and expire it")
        void shouldSkipInvitationForInactiveGroup() {
            OnboardUserRequest request = onboardRequest("new-auth-user-id", "newuser@example.com", "+9876543210");
            testGroup.setActive(false);

            when(userRepository.findByAuthUserId("new-auth-user-id")).thenReturn(Optional.empty());
            stubUserSave();
            when(invitationRepository.findPendingByEmailOrPhoneWithGroup(any(), any(), any()))
                    .thenReturn(Collections.singletonList(testInvitation));
            when(invitationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            OnboardUserResponse result = invitationService.onboardUser(request);

            assertTrue(result.isUserCreated());
            assertEquals(1, result.getResolvedInvitations().size());
            OnboardUserResponse.ResolvedInvitation r = result.getResolvedInvitations().get(0);
            assertFalse(r.isMembershipCreated());
            assertEquals("Group is no longer active", r.getError());
            assertEquals(InvitationStatus.EXPIRED, testInvitation.getStatus());
            verify(membershipRepository, never()).save(any());
        }

        @Test
        @DisplayName("Should handle user already in group - mark invitation accepted without creating membership")
        void shouldHandleUserAlreadyInGroup() {
            OnboardUserRequest request = onboardRequest("new-auth-user-id", "newuser@example.com", "+9876543210");

            when(userRepository.findByAuthUserId("new-auth-user-id")).thenReturn(Optional.empty());
            stubUserSave();
            when(invitationRepository.findPendingByEmailOrPhoneWithGroup(any(), any(), any()))
                    .thenReturn(Collections.singletonList(testInvitation));
            when(membershipRepository.isUserInGroup(any(), any())).thenReturn(true);
            when(invitationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            OnboardUserResponse result = invitationService.onboardUser(request);

            assertEquals(1, result.getInvitationsResolved());
            assertTrue(result.getResolvedInvitations().get(0).isMembershipCreated());
            assertEquals(InvitationStatus.ACCEPTED, testInvitation.getStatus());
            verify(membershipRepository, never()).save(any());
        }

        @Test
        @DisplayName("A failing invitation is reported as a failure without aborting onboarding")
        void shouldReportFailedInvitation() {
            OnboardUserRequest request = onboardRequest("auth-1", null, "+9876543210");
            when(userRepository.findByAuthUserId("auth-1")).thenReturn(Optional.empty());
            stubUserSave();
            when(invitationRepository.findPendingByEmailOrPhoneWithGroup(any(), any(), any()))
                    .thenReturn(Collections.singletonList(testInvitation));
            when(membershipRepository.isUserInGroup(any(), any())).thenThrow(new RuntimeException("db down"));

            OnboardUserResponse result = invitationService.onboardUser(request);

            assertEquals(1, result.getInvitationsResolved());
            OnboardUserResponse.ResolvedInvitation r = result.getResolvedInvitations().get(0);
            assertFalse(r.isMembershipCreated());
            assertEquals("db down", r.getError());
            assertEquals("test-invitation-id", r.getInvitationId());
        }

        @Test
        @DisplayName("Context-invitation auto-accept failures are swallowed")
        void shouldSwallowContextInvitationFailure() {
            OnboardUserRequest request = onboardRequest("auth-1", null, "+9876543210");
            when(userRepository.findByAuthUserId("auth-1")).thenReturn(Optional.empty());
            stubUserSave();
            stubNoPendingInvitations();
            when(contextInvitationService.autoAcceptPendingInvitations("auth-1"))
                    .thenThrow(new RuntimeException("wow-service down"));

            OnboardUserResponse result = assertDoesNotThrow(() -> invitationService.onboardUser(request));
            assertTrue(result.isUserCreated());
        }

        @Test
        @DisplayName("Should reject onboarding without phone and email with BadRequestException")
        void shouldRejectOnboardingWithoutIdentifiers() {
            OnboardUserRequest request = onboardRequest("auth-1", null, null);
            lenient().when(userRepository.findByAuthUserId("auth-1")).thenReturn(Optional.empty());
            stubUserSave();
            stubNoPendingInvitations();

            assertThrows(BadRequestException.class, () -> invitationService.onboardUser(request));
            verify(userRepository, never()).save(any());
        }
    }

    @Nested
    @DisplayName("Cancel Invitation Tests")
    class CancelInvitationTests {

        @Test
        @DisplayName("Should cancel pending invitation")
        void shouldCancelPendingInvitation() {
            when(invitationRepository.findById("test-invitation-id")).thenReturn(Optional.of(testInvitation));
            when(invitationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            InvitationResponse result = invitationService.cancelInvitation("test-invitation-id");

            assertEquals("EXPIRED", result.getStatus());
            assertNotNull(result.getResolvedAt());
        }

        @Test
        @DisplayName("Should throw exception when invitation not found")
        void shouldThrowExceptionWhenNotFound() {
            when(invitationRepository.findById("non-existent")).thenReturn(Optional.empty());

            NotFoundException ex = assertThrows(NotFoundException.class, () ->
                    invitationService.cancelInvitation("non-existent"));
            assertEquals("Invitation not found: non-existent", ex.getMessage());
        }

        @Test
        @DisplayName("Should throw exception when invitation is accepted or already expired")
        void shouldThrowExceptionWhenNotPending() {
            testInvitation.setStatus(InvitationStatus.ACCEPTED);
            when(invitationRepository.findById("test-invitation-id")).thenReturn(Optional.of(testInvitation));

            BadRequestException ex = assertThrows(BadRequestException.class, () ->
                    invitationService.cancelInvitation("test-invitation-id"));
            assertEquals("Can only cancel pending invitations", ex.getMessage());

            testInvitation.setStatus(InvitationStatus.EXPIRED);
            assertThrows(BadRequestException.class, () -> invitationService.cancelInvitation("test-invitation-id"));
            verify(invitationRepository, never()).save(any());
        }
    }

    @Nested
    @DisplayName("Expire Invitations Tests")
    class ExpireInvitationsTests {

        @Test
        @DisplayName("Should expire overdue invitations")
        void shouldExpireOverdueInvitations() {
            when(invitationRepository.expireOverdueInvitations(any())).thenReturn(5);

            assertEquals(5, invitationService.expireOverdueInvitations());
        }

        @Test
        @DisplayName("Should return 0 when nothing is overdue")
        void shouldReturnZero() {
            when(invitationRepository.expireOverdueInvitations(any())).thenReturn(0);

            assertEquals(0, invitationService.expireOverdueInvitations());
        }
    }

    @Nested
    @DisplayName("Get Group Invitations Tests")
    class GetGroupInvitationsTests {

        @Test
        @DisplayName("Should return all invitations for group")
        void shouldReturnAllInvitationsForGroup() {
            when(groupRepository.existsById("test-group-id")).thenReturn(true);
            when(invitationRepository.findByGroupIdOrderByCreatedAtDesc("test-group-id"))
                    .thenReturn(Collections.singletonList(testInvitation));

            List<InvitationResponse> result = invitationService.getGroupInvitations("test-group-id");

            assertEquals(1, result.size());
            assertEquals("test-invitation-id", result.get(0).getId());
        }

        @Test
        @DisplayName("Should throw exception when group not found")
        void shouldThrowExceptionWhenGroupNotFound() {
            when(groupRepository.existsById("non-existent")).thenReturn(false);

            assertThrows(NotFoundException.class, () -> invitationService.getGroupInvitations("non-existent"));
            assertThrows(NotFoundException.class, () -> invitationService.getPendingGroupInvitations("non-existent"));
        }

        @Test
        @DisplayName("Should return only pending invitations")
        void shouldReturnOnlyPendingInvitations() {
            when(groupRepository.existsById("test-group-id")).thenReturn(true);
            when(invitationRepository.findByGroupIdAndStatusOrderByCreatedAtDesc("test-group-id", InvitationStatus.PENDING))
                    .thenReturn(Collections.singletonList(testInvitation));

            List<InvitationResponse> result = invitationService.getPendingGroupInvitations("test-group-id");

            assertEquals(1, result.size());
        }
    }
}
