package com.myapp.identityservice.unit;

import com.myapp.identityservice.client.AuthServiceClient;
import com.myapp.identityservice.client.AuthServiceClient.ResolveOrCreateResponse;
import com.myapp.identityservice.domain.IdentityType;
import com.myapp.identityservice.domain.User;
import com.myapp.identityservice.domain.UserStatus;
import com.myapp.identityservice.dto.request.ResolveOrCreateUserRequest;
import com.myapp.identityservice.dto.response.ResolveOrCreateUserResponse;
import com.myapp.identityservice.exception.TooManyRequestsException;
import com.myapp.identityservice.repository.UserRepository;
import com.myapp.identityservice.service.ContactAliasService;
import com.myapp.identityservice.service.PlaceholderUserService;
import com.myapp.identityservice.service.ResolveUsageService;
import com.myapp.identityservice.util.IdentifierNormalizer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PlaceholderUserServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private ContactAliasService contactAliasService;

    @Mock
    private AuthServiceClient authServiceClient;

    @Mock
    private ResolveUsageService resolveUsageService;

    private PlaceholderUserService service;

    @BeforeEach
    void setUp() {
        // real normalizer: phone/email normalisation is part of the behaviour under test
        service = new PlaceholderUserService(userRepository, new IdentifierNormalizer(),
                contactAliasService, authServiceClient, resolveUsageService);
    }

    private static ResolveOrCreateUserRequest request(String key, IdentityType type, String alias) {
        ResolveOrCreateUserRequest r = new ResolveOrCreateUserRequest();
        r.setIdentityKey(key);
        r.setIdentityType(type);
        r.setAliasName(alias);
        return r;
    }

    private static ResolveOrCreateResponse auth(String userId, boolean verified, boolean isNew, String name) {
        return new ResolveOrCreateResponse(userId, verified, isNew, null, null, name);
    }

    private void stubSaveAndFlush() {
        lenient().when(userRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
    }

    @Nested
    @DisplayName("New user in identity DB")
    class NewUserTests {

        @Test
        @DisplayName("Creates an unverified phone placeholder with the auth-service id, limit 0")
        void shouldCreateUnverifiedPhonePlaceholder() {
            when(authServiceClient.resolveOrCreateUser("+919876543210", "PHONE", null))
                    .thenReturn(auth("auth-id", false, true, null));
            when(userRepository.findById("auth-id")).thenReturn(Optional.empty());
            stubSaveAndFlush();

            ResolveOrCreateUserResponse result = service.resolveOrCreate(
                    request("+91 98765-43210", IdentityType.PHONE, null), "viewer");

            assertEquals("auth-id", result.getUserId());
            assertFalse(result.isVerified());
            assertTrue(result.isNew());
            ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
            verify(userRepository).saveAndFlush(captor.capture());
            User u = captor.getValue();
            assertEquals("auth-id", u.getId());
            assertEquals("auth-id", u.getAuthUserId());
            assertEquals("+919876543210", u.getIdentityKey());
            assertEquals(IdentityType.PHONE, u.getIdentityType());
            assertEquals("+919876543210", u.getPhone());
            assertNull(u.getEmail());
            assertEquals(UserStatus.ACTIVE, u.getStatus());
            assertEquals(0, u.getDefaultMonthlyTaskLimit());
            verifyNoInteractions(contactAliasService);
        }

        @Test
        @DisplayName("Creates a verified email user (lower-cased) with limit 50 and auth-service name")
        void shouldCreateVerifiedEmailUser() {
            when(authServiceClient.resolveOrCreateUser("bob@example.com", "EMAIL", null))
                    .thenReturn(auth("auth-id", true, false, "Bob"));
            when(userRepository.findById("auth-id")).thenReturn(Optional.empty());
            stubSaveAndFlush();

            ResolveOrCreateUserResponse result = service.resolveOrCreate(
                    request("  Bob@Example.COM ", IdentityType.EMAIL, null), null);

            assertTrue(result.isVerified());
            assertFalse(result.isNew());
            ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
            verify(userRepository).saveAndFlush(captor.capture());
            assertEquals("bob@example.com", captor.getValue().getEmail());
            assertNull(captor.getValue().getPhone());
            assertEquals(IdentityType.EMAIL, captor.getValue().getIdentityType());
            assertEquals(50, captor.getValue().getDefaultMonthlyTaskLimit());
            assertEquals("Bob", captor.getValue().getName());
        }

        @Test
        @DisplayName("Concurrent creation: falls back to the row inserted by the other request")
        void shouldRecoverFromRace() {
            User winner = new User();
            winner.setId("auth-id");
            winner.setVerified(true);
            when(authServiceClient.resolveOrCreateUser(anyString(), anyString(), any()))
                    .thenReturn(auth("auth-id", false, true, null));
            when(userRepository.findById("auth-id")).thenReturn(Optional.empty(), Optional.of(winner));
            when(userRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup"));

            ResolveOrCreateUserResponse result = service.resolveOrCreate(
                    request("+919876543210", IdentityType.PHONE, null), null);

            assertEquals("auth-id", result.getUserId());
            assertTrue(result.isVerified());
        }

        @Test
        @DisplayName("Concurrent creation where the row still cannot be found -> IllegalStateException")
        void shouldFailWhenRaceRowMissing() {
            when(authServiceClient.resolveOrCreateUser(anyString(), anyString(), any()))
                    .thenReturn(auth("auth-id", false, true, null));
            when(userRepository.findById("auth-id")).thenReturn(Optional.empty());
            when(userRepository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("dup"));

            IllegalStateException ex = assertThrows(IllegalStateException.class, () -> service.resolveOrCreate(
                    request("+919876543210", IdentityType.PHONE, null), null));
            assertTrue(ex.getMessage().contains("auth-id"));
        }
    }

    @Nested
    @DisplayName("Existing user in identity DB")
    class ExistingUserTests {

        private User existing;

        @BeforeEach
        void setUp() {
            existing = new User();
            existing.setId("auth-id");
            existing.setAuthUserId("auth-id");
            existing.setIdentityKey("+919876543210");
            existing.setIdentityType(IdentityType.PHONE);
            existing.setVerified(false);
            lenient().when(authServiceClient.resolveOrCreateUser(anyString(), anyString(), any()))
                    .thenReturn(auth("auth-id", false, false, null));
            lenient().when(userRepository.findById("auth-id")).thenReturn(Optional.of(existing));
            lenient().when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        }

        @Test
        @DisplayName("Nothing to sync -> no save, returns existing user state")
        void shouldNotSaveWhenInSync() {
            ResolveOrCreateUserResponse result = service.resolveOrCreate(
                    request("+919876543210", IdentityType.PHONE, null), "viewer");

            assertFalse(result.isVerified());
            verify(userRepository, never()).save(any());
            verify(userRepository, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("Backfills identity key/type when missing")
        void shouldBackfillIdentityKey() {
            existing.setIdentityKey(null);
            existing.setIdentityType(null);

            service.resolveOrCreate(request("+919876543210", IdentityType.PHONE, null), null);

            assertEquals("+919876543210", existing.getIdentityKey());
            assertEquals(IdentityType.PHONE, existing.getIdentityType());
            verify(userRepository).save(existing);
        }

        @Test
        @DisplayName("Syncs verified=true from auth-service (source of truth)")
        void shouldSyncVerified() {
            when(authServiceClient.resolveOrCreateUser(anyString(), anyString(), any()))
                    .thenReturn(auth("auth-id", true, false, null));

            ResolveOrCreateUserResponse result = service.resolveOrCreate(
                    request("+919876543210", IdentityType.PHONE, null), null);

            assertTrue(result.isVerified());
            verify(userRepository).save(existing);
        }

        @Test
        @DisplayName("Never downgrades a verified user when auth-service says unverified")
        void shouldNotUnverify() {
            existing.setVerified(true);

            ResolveOrCreateUserResponse result = service.resolveOrCreate(
                    request("+919876543210", IdentityType.PHONE, null), null);

            assertTrue(result.isVerified());
            verify(userRepository, never()).save(any());
        }

        @Test
        @DisplayName("Backfills authUserId when missing")
        void shouldBackfillAuthUserId() {
            existing.setAuthUserId(null);

            service.resolveOrCreate(request("+919876543210", IdentityType.PHONE, null), null);

            assertEquals("auth-id", existing.getAuthUserId());
            verify(userRepository).save(existing);
        }
    }

    @Nested
    @DisplayName("Aliases and failures")
    class AliasAndFailureTests {

        @BeforeEach
        void setUp() {
            User existing = new User();
            existing.setId("auth-id");
            existing.setAuthUserId("auth-id");
            existing.setIdentityKey("+919876543210");
            lenient().when(userRepository.findById("auth-id")).thenReturn(Optional.of(existing));
        }

        @Test
        @DisplayName("Saves the viewer's alias and forwards it to auth-service as the name")
        void shouldSaveAlias() {
            when(authServiceClient.resolveOrCreateUser("+919876543210", "PHONE", "Mom"))
                    .thenReturn(auth("auth-id", false, false, null));

            service.resolveOrCreate(request("+919876543210", IdentityType.PHONE, "Mom"), "viewer");

            verify(contactAliasService).setAliasInternal("viewer", "auth-id", "Mom");
        }

        @Test
        @DisplayName("No alias is saved without a requesting user")
        void shouldNotSaveAliasWithoutRequester() {
            when(authServiceClient.resolveOrCreateUser(anyString(), anyString(), eq("Mom")))
                    .thenReturn(auth("auth-id", false, false, null));

            service.resolveOrCreate(request("+919876543210", IdentityType.PHONE, "Mom"), null);

            verifyNoInteractions(contactAliasService);
        }

        @Test
        @DisplayName("Invalid phone (no country code) is rejected before calling auth-service")
        void shouldRejectInvalidPhone() {
            assertThrows(IllegalArgumentException.class, () -> service.resolveOrCreate(
                    request("9876543210", IdentityType.PHONE, null), "viewer"));
            verifyNoInteractions(authServiceClient, userRepository);
        }

        @Test
        @DisplayName("Auth-service failure propagates and nothing is written")
        void shouldPropagateAuthFailure() {
            when(authServiceClient.resolveOrCreateUser(anyString(), anyString(), isNull()))
                    .thenThrow(new RuntimeException("Failed to resolve/create user in auth-service: down"));

            assertThrows(RuntimeException.class, () -> service.resolveOrCreate(
                    request("+919876543210", IdentityType.PHONE, null), "viewer"));
            verify(userRepository, never()).save(any());
            verify(userRepository, never()).saveAndFlush(any());
        }

        @Test
        @DisplayName("Blank alias should not be stored")
        void shouldIgnoreBlankAlias() {
            lenient().when(authServiceClient.resolveOrCreateUser(anyString(), anyString(), any()))
                    .thenReturn(auth("auth-id", false, false, null));

            service.resolveOrCreate(request("+919876543210", IdentityType.PHONE, "   "), "viewer");

            verifyNoInteractions(contactAliasService);
        }
    }

    @Nested
    @DisplayName("Daily quota")
    class QuotaTests {

        @Test
        @DisplayName("Every call is counted against the requesting user before anything else happens")
        void shouldCountEveryCall() {
            User existing = new User();
            existing.setId("auth-id");
            existing.setAuthUserId("auth-id");
            existing.setIdentityKey("+919876543210");
            when(authServiceClient.resolveOrCreateUser(anyString(), anyString(), any()))
                    .thenReturn(auth("auth-id", false, false, null));
            when(userRepository.findById("auth-id")).thenReturn(Optional.of(existing));

            service.resolveOrCreate(request("+919876543210", IdentityType.PHONE, null), "viewer");

            verify(resolveUsageService).recordAndEnforce("viewer");
        }

        @Test
        @DisplayName("Over the quota -> 429 and NO auth-service call, lookup or write")
        void shouldRejectOverQuotaBeforeAnyWork() {
            doThrow(new TooManyRequestsException()).when(resolveUsageService).recordAndEnforce("abuser");

            assertThrows(TooManyRequestsException.class, () -> service.resolveOrCreate(
                    request("+919876543210", IdentityType.PHONE, "Mom"), "abuser"));

            verifyNoInteractions(authServiceClient, userRepository, contactAliasService);
        }
    }
}
