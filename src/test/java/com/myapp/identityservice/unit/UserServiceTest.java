package com.myapp.identityservice.unit;

import com.myapp.identityservice.domain.IdentityType;
import com.myapp.identityservice.domain.User;
import com.myapp.identityservice.domain.UserMonthlyUsage;
import com.myapp.identityservice.domain.UserStatus;
import com.myapp.identityservice.dto.request.CreateUserRequest;
import com.myapp.identityservice.dto.request.UpdateUserRequest;
import com.myapp.identityservice.dto.request.UserFilterRequest;
import com.myapp.identityservice.dto.response.ApiResponse;
import com.myapp.identityservice.dto.response.UserResponse;
import com.myapp.identityservice.event.EventPublisher;
import com.myapp.identityservice.exception.BadRequestException;
import com.myapp.identityservice.exception.ConflictException;
import com.myapp.identityservice.exception.NotFoundException;
import com.myapp.identityservice.repository.UserMonthlyUsageRepository;
import com.myapp.identityservice.repository.UserRepository;
import com.myapp.identityservice.service.UserService;
import com.myapp.identityservice.util.CuidGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private UserMonthlyUsageRepository usageRepository;

    @Mock
    private CuidGenerator cuidGenerator;

    @Mock
    private EventPublisher eventPublisher;

    @InjectMocks
    private UserService userService;

    private User testUser;

    @BeforeEach
    void setUp() {
        testUser = new User();
        testUser.setId("test-user-id");
        testUser.setAuthUserId("test-user-id");
        testUser.setName("Test User");
        testUser.setEmail("test@example.com");
        testUser.setPhone("+1234567890");
        testUser.setVerified(false);
        testUser.setStatus(UserStatus.ACTIVE);
        testUser.setDefaultMonthlyTaskLimit(50);
        testUser.setCreatedAt(Instant.now());
        testUser.setUpdatedAt(Instant.now());
    }

    private CreateUserRequest createRequest(String id, String email, String phone) {
        CreateUserRequest request = new CreateUserRequest();
        request.setId(id);
        request.setName("New User");
        request.setEmail(email);
        request.setPhone(phone);
        return request;
    }

    private void stubNoDuplicates() {
        lenient().when(userRepository.existsById(any())).thenReturn(false);
        lenient().when(userRepository.existsByEmail(any())).thenReturn(false);
        lenient().when(userRepository.existsByPhone(any())).thenReturn(false);
        lenient().when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Nested
    @DisplayName("Create User Tests")
    class CreateUserTests {

        @Test
        @DisplayName("Should create user successfully with valid data")
        void shouldCreateUserSuccessfully() {
            CreateUserRequest request = createRequest("new-user-id", "new@example.com", "+9876543210");
            stubNoDuplicates();

            UserResponse result = userService.createUser(request);

            assertNotNull(result);
            assertEquals("new-user-id", result.getId());
            assertEquals("new-user-id", result.getAuthUserId());
            assertEquals("New User", result.getName());
            assertEquals("new@example.com", result.getEmail());
            assertEquals("+9876543210", result.getPhone());
            assertEquals(UserStatus.ACTIVE, result.getStatus());
            verify(userRepository).save(any(User.class));
        }

        @Test
        @DisplayName("Should default isVerified=false, monthly limit=50 and no subscription plan")
        void shouldApplyDefaults() {
            stubNoDuplicates();

            UserResponse result = userService.createUser(createRequest("id-1", "a@b.com", "+919876543210"));

            assertFalse(result.isVerified());
            assertEquals(50, result.getDefaultMonthlyTaskLimit());
            assertNull(result.getSubscriptionPlanId());
        }

        @Test
        @DisplayName("Should honour explicit isVerified, monthly limit (incl. unlimited -1) and subscription plan")
        void shouldHonourExplicitValues() {
            stubNoDuplicates();
            CreateUserRequest request = createRequest("id-1", "a@b.com", "+919876543210");
            request.setIsVerified(true);
            request.setDefaultMonthlyTaskLimit(-1);
            request.setSubscriptionPlanId("PRO");

            UserResponse result = userService.createUser(request);

            assertTrue(result.isVerified());
            assertEquals(-1, result.getDefaultMonthlyTaskLimit());
            assertEquals("PRO", result.getSubscriptionPlanId());
        }

        @Test
        @DisplayName("Should throw exception when neither id nor authUserId provided")
        void shouldThrowExceptionWhenNoIdProvided() {
            CreateUserRequest request = createRequest(null, "new@example.com", "+9876543210");

            BadRequestException ex = assertThrows(BadRequestException.class, () -> userService.createUser(request));
            assertEquals("Either id or authUserId must be provided", ex.getMessage());
            verify(userRepository, never()).save(any());
        }

        @Test
        @DisplayName("Should throw exception when user ID already exists")
        void shouldThrowExceptionWhenUserIdExists() {
            when(userRepository.existsById("existing-id")).thenReturn(true);

            ConflictException ex = assertThrows(ConflictException.class,
                    () -> userService.createUser(createRequest("existing-id", "new@example.com", "+9876543210")));
            assertEquals("User with this ID already exists", ex.getMessage());
            verify(userRepository, never()).save(any());
        }

        @Test
        @DisplayName("Should throw exception when email already exists")
        void shouldThrowExceptionWhenEmailExists() {
            when(userRepository.existsById(any())).thenReturn(false);
            when(userRepository.existsByEmail("existing@example.com")).thenReturn(true);

            ConflictException ex = assertThrows(ConflictException.class,
                    () -> userService.createUser(createRequest("new-id", "existing@example.com", "+9876543210")));
            assertEquals("User with this email already exists", ex.getMessage());
        }

        @Test
        @DisplayName("Should throw exception when phone already exists")
        void shouldThrowExceptionWhenPhoneExists() {
            when(userRepository.existsById(any())).thenReturn(false);
            when(userRepository.existsByEmail(any())).thenReturn(false);
            when(userRepository.existsByPhone("+1234567890")).thenReturn(true);

            ConflictException ex = assertThrows(ConflictException.class,
                    () -> userService.createUser(createRequest("new-id", "new@example.com", "+1234567890")));
            assertEquals("User with this phone already exists", ex.getMessage());
        }

        @Test
        @DisplayName("Should normalise phone (strip formatting, add +) before the duplicate check and when storing")
        void shouldNormalisePhoneForDuplicateCheck() {
            stubNoDuplicates();

            UserResponse result = userService.createUser(createRequest("id-1", "a@b.com", "91 (98765) 43210"));

            verify(userRepository).existsByPhone("+919876543210");
            assertEquals("+919876543210", result.getPhone());
        }

        @Test
        @DisplayName("Should detect duplicate phone stored in E.164 when request phone has no + prefix")
        void shouldDetectDuplicatePhoneWithoutPlus() {
            when(userRepository.existsById(any())).thenReturn(false);
            when(userRepository.existsByEmail(any())).thenReturn(false);
            when(userRepository.existsByPhone("+919876543210")).thenReturn(true);

            assertThrows(ConflictException.class,
                    () -> userService.createUser(createRequest("id-1", "a@b.com", "919876543210")));
        }

        @ParameterizedTest(name = "phone=''{0}''")
        @ValueSource(strings = {"", "   "})
        @DisplayName("Should skip the phone duplicate check and store null for blank phone")
        void shouldSkipPhoneCheckForBlankPhone(String phone) {
            stubNoDuplicates();

            UserResponse result = userService.createUser(createRequest("id-1", "a@b.com", phone));

            verify(userRepository, never()).existsByPhone(any());
            assertNull(result.getPhone());
        }

        @Test
        @DisplayName("Should skip the phone duplicate check for null phone")
        void shouldSkipPhoneCheckForNullPhone() {
            stubNoDuplicates();

            UserResponse result = userService.createUser(createRequest("id-1", "a@b.com", null));

            verify(userRepository, never()).existsByPhone(any());
            assertNull(result.getPhone());
        }

        @Test
        @DisplayName("Should prefer id over authUserId when both are provided")
        void shouldPreferIdOverAuthUserId() {
            stubNoDuplicates();
            CreateUserRequest request = createRequest("explicit-id", "a@b.com", "+919876543210");
            request.setAuthUserId("auth-id");

            UserResponse result = userService.createUser(request);

            assertEquals("explicit-id", result.getId());
            assertEquals("explicit-id", result.getAuthUserId());
        }

        @Test
        @DisplayName("Should use authUserId when id is not provided")
        void shouldUseAuthUserIdWhenIdNotProvided() {
            CreateUserRequest request = createRequest(null, "new@example.com", "+9876543210");
            request.setAuthUserId("auth-user-id");

            when(userRepository.existsById("auth-user-id")).thenReturn(false);
            when(userRepository.existsByEmail(any())).thenReturn(false);
            when(userRepository.existsByPhone(any())).thenReturn(false);
            when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserResponse result = userService.createUser(request);

            assertEquals("auth-user-id", result.getId());
            assertEquals("auth-user-id", result.getAuthUserId());
        }

        @ParameterizedTest(name = "email=''{0}''")
        @ValueSource(strings = {"ab@x.com", "a@x.com", "x"})
        @DisplayName("Should not fail while masking short emails for logging")
        void shouldHandleShortEmailsWhenMasking(String email) {
            stubNoDuplicates();

            assertDoesNotThrow(() -> userService.createUser(createRequest("id-1", email, null)));
        }

        @Test
        @DisplayName("Should populate identityKey/identityType (phone preferred, else email)")
        void shouldPopulateIdentityKey() {
            stubNoDuplicates();

            userService.createUser(createRequest("id-1", "a@b.com", "+919876543210"));

            ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
            verify(userRepository).save(captor.capture());
            assertEquals("+919876543210", captor.getValue().getIdentityKey());
            assertEquals(IdentityType.PHONE, captor.getValue().getIdentityType());
        }

        @Test
        @DisplayName("Should skip the email duplicate check when email is null")
        void shouldSkipEmailCheckWhenEmailNull() {
            stubNoDuplicates();

            userService.createUser(createRequest("id-1", null, "+919876543210"));

            verify(userRepository, never()).existsByEmail(null);
        }
    }

    @Nested
    @DisplayName("Get User Tests")
    class GetUserTests {

        @Test
        @DisplayName("Should get user by ID successfully")
        void shouldGetUserByIdSuccessfully() {
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findLast12MonthsByUserId(any())).thenReturn(Collections.emptyList());

            UserResponse result = userService.getUserById("test-user-id");

            assertNotNull(result);
            assertEquals("test-user-id", result.getId());
            assertEquals("Test User", result.getName());
            assertNotNull(result.getMonthlyUsage());
            assertTrue(result.getMonthlyUsage().isEmpty());
        }

        @Test
        @DisplayName("Should include the last 12 months of usage")
        void shouldIncludeUsageHistory() {
            UserMonthlyUsage usage = new UserMonthlyUsage();
            usage.setId("u1");
            usage.setUser(testUser);
            usage.setYear(2026);
            usage.setMonth(5);
            usage.setMonthlyLimit(50);
            usage.setUtilised(10);
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findLast12MonthsByUserId("test-user-id")).thenReturn(List.of(usage));

            UserResponse result = userService.getUserById("test-user-id");

            assertEquals(1, result.getMonthlyUsage().size());
            assertEquals(40, result.getMonthlyUsage().get(0).getRemaining());
            assertEquals("test-user-id", result.getMonthlyUsage().get(0).getUserId());
        }

        @Test
        @DisplayName("Should throw exception when user not found")
        void shouldThrowExceptionWhenUserNotFound() {
            when(userRepository.findById("non-existent")).thenReturn(Optional.empty());

            NotFoundException ex = assertThrows(NotFoundException.class, () -> userService.getUserById("non-existent"));
            assertEquals("User not found", ex.getMessage());
            verifyNoInteractions(usageRepository);
        }

        @Test
        @DisplayName("getCurrentUser delegates to getUserById")
        void shouldGetCurrentUser() {
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findLast12MonthsByUserId(any())).thenReturn(Collections.emptyList());

            assertEquals("test-user-id", userService.getCurrentUser("test-user-id").getId());
        }

        @Test
        @DisplayName("getCurrentUser throws NotFound when the JWT user has no profile")
        void shouldThrowWhenCurrentUserMissing() {
            when(userRepository.findById("ghost")).thenReturn(Optional.empty());

            assertThrows(NotFoundException.class, () -> userService.getCurrentUser("ghost"));
        }
    }

    @Nested
    @DisplayName("List Users Tests")
    class ListUsersTests {

        private final Pageable page1 = PageRequest.of(0, 20);

        @Test
        @DisplayName("No filter -> findAllOrderByCreatedAtDesc, pagination populated")
        void shouldListAllWithoutFilter() {
            when(userRepository.findAllOrderByCreatedAtDesc(page1))
                    .thenReturn(new PageImpl<>(List.of(testUser), page1, 41));

            ApiResponse<List<UserResponse>> result = userService.listUsers(1, 20, new UserFilterRequest());

            assertTrue(result.isSuccess());
            assertEquals(1, result.getData().size());
            assertEquals(1, result.getPagination().getPage());
            assertEquals(20, result.getPagination().getLimit());
            assertEquals(41, result.getPagination().getTotal());
            assertEquals(3, result.getPagination().getTotalPages());
        }

        @Test
        @DisplayName("Null filter object is treated as no filter")
        void shouldTreatNullFilterAsNoFilter() {
            when(userRepository.findAllOrderByCreatedAtDesc(page1)).thenReturn(new PageImpl<>(List.of(), page1, 0));

            ApiResponse<List<UserResponse>> result = userService.listUsers(1, 20, null);

            assertTrue(result.getData().isEmpty());
            assertEquals(0, result.getPagination().getTotalPages());
        }

        @Test
        @DisplayName("Status filter only")
        void shouldFilterByStatus() {
            UserFilterRequest filter = new UserFilterRequest();
            filter.setStatus(UserStatus.ACTIVE);
            when(userRepository.findByStatusOrderByCreatedAtDesc(UserStatus.ACTIVE, page1))
                    .thenReturn(new PageImpl<>(List.of(testUser), page1, 1));

            assertEquals(1, userService.listUsers(1, 20, filter).getData().size());
        }

        @Test
        @DisplayName("Verified filter only")
        void shouldFilterByVerified() {
            UserFilterRequest filter = new UserFilterRequest();
            filter.setVerified(false);
            when(userRepository.findByIsVerifiedOrderByCreatedAtDesc(false, page1))
                    .thenReturn(new PageImpl<>(List.of(testUser), page1, 1));

            assertEquals(1, userService.listUsers(1, 20, filter).getData().size());
        }

        @Test
        @DisplayName("Status + verified filter")
        void shouldFilterByStatusAndVerified() {
            UserFilterRequest filter = new UserFilterRequest();
            filter.setStatus(UserStatus.DELETED);
            filter.setVerified(true);
            when(userRepository.findByStatusAndIsVerifiedOrderByCreatedAtDesc(UserStatus.DELETED, true, page1))
                    .thenReturn(new PageImpl<>(List.of(), page1, 0));

            assertTrue(userService.listUsers(1, 20, filter).getData().isEmpty());
        }

        @Test
        @DisplayName("Page is 1-based: page=3 maps to PageRequest(2, limit)")
        void shouldConvertOneBasedPage() {
            Pageable page3 = PageRequest.of(2, 5);
            when(userRepository.findAllOrderByCreatedAtDesc(page3)).thenReturn(new PageImpl<>(List.of(), page3, 12));

            ApiResponse<List<UserResponse>> result = userService.listUsers(3, 5, null);

            assertEquals(3, result.getPagination().getPage());
            assertEquals(3, result.getPagination().getTotalPages());
        }

        @Test
        @DisplayName("page=0 is rejected with IllegalArgumentException (-> 400)")
        void shouldRejectPageZero() {
            assertThrows(IllegalArgumentException.class, () -> userService.listUsers(0, 20, null));
        }
    }

    @Nested
    @DisplayName("Update User Tests")
    class UpdateUserTests {

        @BeforeEach
        void stubFind() {
            lenient().when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            lenient().when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        }

        @Test
        @DisplayName("Should update user name successfully and publish USER_NAME_UPDATED")
        void shouldUpdateUserNameSuccessfully() {
            UpdateUserRequest request = new UpdateUserRequest();
            request.setName("Updated Name");

            UserResponse result = userService.updateUser("test-user-id", request);

            assertEquals("Updated Name", result.getName());
            verify(eventPublisher).publishUserNameUpdated(
                    "test-user-id", "Updated Name", testUser.getUpdatedAt().toEpochMilli());
        }

        @Test
        @DisplayName("Should not publish an event when the name is unchanged")
        void shouldNotPublishWhenNameUnchanged() {
            UpdateUserRequest request = new UpdateUserRequest();
            request.setName("Test User");

            userService.updateUser("test-user-id", request);

            verifyNoInteractions(eventPublisher);
        }

        @Test
        @DisplayName("Empty request changes nothing but still saves and returns the user")
        void shouldHandleEmptyRequest() {
            UserResponse result = userService.updateUser("test-user-id", new UpdateUserRequest());

            assertEquals("Test User", result.getName());
            assertEquals("test@example.com", result.getEmail());
            assertEquals(UserStatus.ACTIVE, result.getStatus());
            verify(userRepository).save(testUser);
            verify(userRepository, never()).existsByEmailIgnoreCaseAndIdNot(any(), any());
            verifyNoInteractions(eventPublisher);
        }

        @Test
        @DisplayName("Should update user email successfully")
        void shouldUpdateUserEmailSuccessfully() {
            UpdateUserRequest request = new UpdateUserRequest();
            request.setEmail("updated@example.com");
            when(userRepository.existsByEmailIgnoreCaseAndIdNot("updated@example.com", "test-user-id")).thenReturn(false);

            UserResponse result = userService.updateUser("test-user-id", request);

            assertEquals("updated@example.com", result.getEmail());
            verifyNoInteractions(eventPublisher);
        }

        @Test
        @DisplayName("Should skip the uniqueness check when the email is unchanged")
        void shouldSkipEmailCheckWhenUnchanged() {
            UpdateUserRequest request = new UpdateUserRequest();
            request.setEmail("test@example.com");

            userService.updateUser("test-user-id", request);

            verify(userRepository, never()).existsByEmailIgnoreCaseAndIdNot(any(), any());
        }

        @Test
        @DisplayName("Changing only the casing of one's own email skips the check and saves")
        void shouldAllowCaseChangeOfOwnEmail() {
            UpdateUserRequest request = new UpdateUserRequest();
            request.setEmail("Test@Example.COM");

            UserResponse result = userService.updateUser("test-user-id", request);

            assertEquals("Test@Example.COM", result.getEmail());
            verify(userRepository, never()).existsByEmailIgnoreCaseAndIdNot(any(), any());
        }

        @Test
        @DisplayName("Should throw exception when updating to existing email")
        void shouldThrowExceptionWhenUpdatingToExistingEmail() {
            UpdateUserRequest request = new UpdateUserRequest();
            request.setEmail("existing@example.com");
            when(userRepository.existsByEmailIgnoreCaseAndIdNot("existing@example.com", "test-user-id")).thenReturn(true);

            ConflictException ex = assertThrows(ConflictException.class,
                    () -> userService.updateUser("test-user-id", request));
            assertEquals("Email already in use", ex.getMessage());
            verify(userRepository, never()).save(any());
            verifyNoInteractions(eventPublisher);
        }

        @Test
        @DisplayName("An email bound to another user is rejected regardless of casing")
        void shouldRejectExistingEmailCaseInsensitively() {
            UpdateUserRequest request = new UpdateUserRequest();
            request.setEmail("EXISTING@Example.com");
            when(userRepository.existsByEmailIgnoreCaseAndIdNot("EXISTING@Example.com", "test-user-id")).thenReturn(true);

            assertThrows(ConflictException.class, () -> userService.updateUser("test-user-id", request));
            verify(userRepository, never()).save(any());
        }

        @Test
        @DisplayName("Should update name and email together (status is no longer client-settable)")
        void shouldUpdateAllFields() {
            UpdateUserRequest request = new UpdateUserRequest();
            request.setName("N");
            request.setEmail("n@example.com");
            when(userRepository.existsByEmailIgnoreCaseAndIdNot("n@example.com", "test-user-id")).thenReturn(false);

            UserResponse result = userService.updateUser("test-user-id", request);

            assertEquals("N", result.getName());
            assertEquals("n@example.com", result.getEmail());
            assertEquals(UserStatus.ACTIVE, result.getStatus());
            verify(eventPublisher).publishUserNameUpdated(eq("test-user-id"), eq("N"), anyLong());
        }

        @Test
        @DisplayName("Should throw NotFound for unknown user")
        void shouldThrowWhenUserMissing() {
            when(userRepository.findById("missing")).thenReturn(Optional.empty());

            assertThrows(NotFoundException.class, () -> userService.updateUser("missing", new UpdateUserRequest()));
            verifyNoInteractions(eventPublisher);
        }

        @Test
        @DisplayName("Event publisher failure propagates (rolls back the update)")
        void shouldPropagatePublisherFailure() {
            UpdateUserRequest request = new UpdateUserRequest();
            request.setName("Other");
            doThrow(new RuntimeException("outbox down"))
                    .when(eventPublisher).publishUserNameUpdated(anyString(), anyString(), anyLong());

            assertThrows(RuntimeException.class, () -> userService.updateUser("test-user-id", request));
        }
    }

    @Nested
    @DisplayName("Delete User Tests")
    class DeleteUserTests {

        @Test
        @DisplayName("Should soft delete user successfully")
        void shouldSoftDeleteUserSuccessfully() {
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UserResponse result = userService.deleteUser("test-user-id");

            assertEquals(UserStatus.DELETED, result.getStatus());
            verify(userRepository, never()).delete(any());
        }

        @Test
        @DisplayName("Should throw exception when deleting non-existent user")
        void shouldThrowExceptionWhenDeletingNonExistentUser() {
            when(userRepository.findById("non-existent")).thenReturn(Optional.empty());

            assertThrows(NotFoundException.class, () -> userService.deleteUser("non-existent"));
        }
    }

    @Nested
    @DisplayName("Finder Tests")
    class FinderTests {

        @Test
        @DisplayName("findByPhone returns user or null")
        void findByPhone() {
            when(userRepository.findByPhone("+1234567890")).thenReturn(Optional.of(testUser));
            when(userRepository.findByPhone("+0")).thenReturn(Optional.empty());

            assertSame(testUser, userService.findByPhone("+1234567890"));
            assertNull(userService.findByPhone("+0"));
        }

        @Test
        @DisplayName("findByAuthUserId returns user or null")
        void findByAuthUserId() {
            when(userRepository.findByAuthUserId("a")).thenReturn(Optional.of(testUser));
            when(userRepository.findByAuthUserId("b")).thenReturn(Optional.empty());

            assertSame(testUser, userService.findByAuthUserId("a"));
            assertNull(userService.findByAuthUserId("b"));
        }

        @Test
        @DisplayName("findById returns user or null")
        void findById() {
            when(userRepository.findById("a")).thenReturn(Optional.of(testUser));
            when(userRepository.findById("b")).thenReturn(Optional.empty());

            assertSame(testUser, userService.findById("a"));
            assertNull(userService.findById("b"));
        }

        @Test
        @DisplayName("findByEmail returns user or null")
        void findByEmail() {
            when(userRepository.findByEmail("a@b.c")).thenReturn(Optional.of(testUser));
            when(userRepository.findByEmail("x@y.z")).thenReturn(Optional.empty());

            assertSame(testUser, userService.findByEmail("a@b.c"));
            assertNull(userService.findByEmail("x@y.z"));
        }

        @Test
        @SuppressWarnings("removal")
        @DisplayName("createUnverifiedUser is no longer supported")
        void createUnverifiedUserUnsupported() {
            assertThrows(UnsupportedOperationException.class,
                    () -> userService.createUnverifiedUser("n", "+91"));
            verifyNoInteractions(userRepository);
        }
    }

    @Nested
    @DisplayName("Update Subscription Tests")
    class UpdateSubscriptionTests {

        @Test
        @DisplayName("Should set plan and monthly limit")
        void shouldUpdateSubscription() {
            when(userRepository.findByAuthUserId("test-user-id")).thenReturn(Optional.of(testUser));

            userService.updateSubscription("test-user-id", "PRO", 500);

            assertEquals("PRO", testUser.getSubscriptionPlanId());
            assertEquals(500, testUser.getDefaultMonthlyTaskLimit());
            verify(userRepository).save(testUser);
        }

        @Test
        @DisplayName("Should clear plan when planId is null (cancellation)")
        void shouldClearPlan() {
            testUser.setSubscriptionPlanId("PRO");
            when(userRepository.findByAuthUserId("test-user-id")).thenReturn(Optional.of(testUser));

            userService.updateSubscription("test-user-id", null, 50);

            assertNull(testUser.getSubscriptionPlanId());
            assertEquals(50, testUser.getDefaultMonthlyTaskLimit());
        }

        @Test
        @DisplayName("Should throw NotFound with authUserId in message")
        void shouldThrowWhenAuthUserMissing() {
            when(userRepository.findByAuthUserId("ghost")).thenReturn(Optional.empty());

            NotFoundException ex = assertThrows(NotFoundException.class,
                    () -> userService.updateSubscription("ghost", "PRO", 10));
            assertEquals("User not found with authUserId: ghost", ex.getMessage());
            verify(userRepository, never()).save(any());
        }
    }
}
