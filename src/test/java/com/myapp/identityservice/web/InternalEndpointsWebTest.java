package com.myapp.identityservice.web;

import com.myapp.identityservice.controller.InternalController;
import com.myapp.identityservice.controller.InternalUserController;
import com.myapp.identityservice.controller.OutboxAdminController;
import com.myapp.identityservice.domain.OutboundEvent;
import com.myapp.identityservice.domain.OutboundEvent.EventStatus;
import com.myapp.identityservice.domain.User;
import com.myapp.identityservice.dto.request.CreateUserRequest;
import com.myapp.identityservice.dto.request.OnboardUserRequest;
import com.myapp.identityservice.dto.response.OnboardUserResponse;
import com.myapp.identityservice.dto.response.UserResponse;
import com.myapp.identityservice.exception.BadRequestException;
import com.myapp.identityservice.exception.ConflictException;
import com.myapp.identityservice.repository.OutboundEventRepository;
import com.myapp.identityservice.repository.UserRepository;
import com.myapp.identityservice.service.InvitationService;
import com.myapp.identityservice.service.UserService;
import com.myapp.identityservice.support.TestJwt;
import com.myapp.identityservice.support.WebMvcSecurityTestConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Optional;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Service-to-service endpoints under /internal/** (X-API-Key auth).
 */
@WebMvcTest(controllers = {InternalController.class, InternalUserController.class, OutboxAdminController.class})
@Import(WebMvcSecurityTestConfig.class)
@ActiveProfiles("test")
class InternalEndpointsWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private InvitationService invitationService;
    @MockBean
    private UserService userService;
    @MockBean
    private UserRepository userRepository;
    @MockBean
    private OutboundEventRepository outboundEventRepository;

    private static MockHttpServletRequestBuilder withKey(MockHttpServletRequestBuilder b) {
        return b.header("X-API-Key", TestJwt.INTERNAL_API_KEY);
    }

    private static User user(String id, String name, boolean verified) {
        User u = new User();
        u.setId(id);
        u.setName(name);
        u.setVerified(verified);
        return u;
    }

    @Nested
    @DisplayName("API key authentication")
    class AuthTests {

        @Test
        @DisplayName("Missing key -> 401 'No API key provided'")
        void missingKey() throws Exception {
            mockMvc.perform(post("/internal/invitations/expire-overdue"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error", is("No API key provided")));
            verifyNoInteractions(invitationService);
        }

        @Test
        @DisplayName("Wrong key, or the subscription (webhook) key -> 401 'Invalid API key'")
        void wrongKey() throws Exception {
            for (String key : List.of("nope", TestJwt.SUBSCRIPTION_API_KEY)) {
                mockMvc.perform(post("/internal/invitations/expire-overdue").header("X-API-Key", key))
                        .andExpect(status().isUnauthorized())
                        .andExpect(jsonPath("$.error", is("Invalid API key")));
            }
        }

        @Test
        @DisplayName("A user JWT (even admin) does not grant access to /internal/**")
        void jwtNotAccepted() throws Exception {
            mockMvc.perform(get("/internal/admin/outbox/stats").header("Authorization", TestJwt.admin("a")))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error", is("No API key provided")));
        }
    }

    @Nested
    @DisplayName("POST /internal/users (deprecated create)")
    class CreateUserTests {

        @Test
        @DisplayName("201 with message and body")
        void create() throws Exception {
            UserResponse created = new UserResponse();
            created.setId("u1");
            when(userService.createUser(any())).thenReturn(created);

            mockMvc.perform(withKey(post("/internal/users")).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"authUserId\":\"u1\",\"name\":\"Jane\",\"phone\":\"+919876543210\"}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.message", is("User created successfully")))
                    .andExpect(jsonPath("$.data.id", is("u1")));

            ArgumentCaptor<CreateUserRequest> r = ArgumentCaptor.forClass(CreateUserRequest.class);
            verify(userService).createUser(r.capture());
            assertEquals("u1", r.getValue().getEffectiveId());
        }

        @Test
        @DisplayName("Validation: missing name, bad email, bad phone, limit < -1 -> 400")
        void validation() throws Exception {
            mockMvc.perform(withKey(post("/internal/users")).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"id\":\"u1\",\"email\":\"x\",\"phone\":\"+0\",\"defaultMonthlyTaskLimit\":-5}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", containsString("\"field\":\"name\"")))
                    .andExpect(jsonPath("$.error", containsString("\"field\":\"email\"")))
                    .andExpect(jsonPath("$.error", containsString("\"field\":\"phone\"")))
                    .andExpect(jsonPath("$.error", containsString("\"field\":\"defaultMonthlyTaskLimit\"")));
            verifyNoInteractions(userService);
        }

        @Test
        @DisplayName("Service errors map to 400 (no id) and 409 (duplicate)")
        void serviceErrors() throws Exception {
            when(userService.createUser(any()))
                    .thenThrow(new BadRequestException("Either id or authUserId must be provided"))
                    .thenThrow(ConflictException.phoneExists());

            mockMvc.perform(withKey(post("/internal/users")).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"J\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", is("Either id or authUserId must be provided")));
            mockMvc.perform(withKey(post("/internal/users")).contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"u\",\"name\":\"J\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error", is("User with this phone already exists")));
        }
    }

    @Nested
    @DisplayName("POST /internal/users/onboard")
    class OnboardTests {

        private OnboardUserResponse response(boolean created) {
            UserResponse u = new UserResponse();
            u.setId("u1");
            OnboardUserResponse r = new OnboardUserResponse(u, created);
            r.addResolvedInvitation(OnboardUserResponse.ResolvedInvitation.success("i1", "g1", "Trip", "inviter"));
            return r;
        }

        @Test
        @DisplayName("New user -> 201 'User created and invitations resolved'")
        void created() throws Exception {
            when(invitationService.onboardUser(any())).thenReturn(response(true));

            mockMvc.perform(withKey(post("/internal/users/onboard")).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"authUserId\":\"u1\",\"name\":\"Jane\",\"phone\":\"+91 98765 43210\"}"))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.message", is("User created and invitations resolved")))
                    .andExpect(jsonPath("$.data.userCreated", is(true)))
                    .andExpect(jsonPath("$.data.invitationsResolved", is(1)))
                    .andExpect(jsonPath("$.data.resolvedInvitations[0].groupName", is("Trip")))
                    .andExpect(jsonPath("$.data.resolvedInvitations[0].membershipCreated", is(true)))
                    .andExpect(jsonPath("$.data.resolvedInvitations[0].error").doesNotExist());

            ArgumentCaptor<OnboardUserRequest> r = ArgumentCaptor.forClass(OnboardUserRequest.class);
            verify(invitationService).onboardUser(r.capture());
            assertEquals("+91 98765 43210", r.getValue().getPhone(), "normalisation happens in the service");
        }

        @Test
        @DisplayName("Existing user -> 200 'User already exists, invitations resolved'")
        void existing() throws Exception {
            when(invitationService.onboardUser(any())).thenReturn(response(false));

            mockMvc.perform(withKey(post("/internal/users/onboard")).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"authUserId\":\"u1\",\"name\":\"Jane\",\"email\":\"j@x.com\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message", is("User already exists, invitations resolved")))
                    .andExpect(jsonPath("$.data.userCreated", is(false)));
        }

        @Test
        @DisplayName("Validation: blank authUserId/name, bad email -> 400")
        void validation() throws Exception {
            mockMvc.perform(withKey(post("/internal/users/onboard")).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"authUserId\":\" \",\"name\":\"\",\"email\":\"bad\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", containsString("authUserId")))
                    .andExpect(jsonPath("$.error", containsString("\"field\":\"name\"")))
                    .andExpect(jsonPath("$.error", containsString("\"field\":\"email\"")));
            verifyNoInteractions(invitationService);
        }

        @Test
        @DisplayName("Phone/email owned by another verified user -> 409")
        void conflict() throws Exception {
            when(invitationService.onboardUser(any())).thenThrow(ConflictException.emailExists());

            mockMvc.perform(withKey(post("/internal/users/onboard")).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"authUserId\":\"u2\",\"name\":\"J\",\"email\":\"dup@x.com\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error", is("User with this email already exists")));
        }
    }

    @Nested
    @DisplayName("POST /internal/invitations/expire-overdue")
    class ExpireTests {

        @Test
        @DisplayName("Returns the expired count in data and message")
        void expire() throws Exception {
            when(invitationService.expireOverdueInvitations()).thenReturn(3, 0);

            mockMvc.perform(withKey(post("/internal/invitations/expire-overdue")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data", is(3)))
                    .andExpect(jsonPath("$.message", is("3 invitations expired")));
            mockMvc.perform(withKey(post("/internal/invitations/expire-overdue")))
                    .andExpect(jsonPath("$.message", is("0 invitations expired")));
        }
    }

    @Nested
    @DisplayName("POST /internal/users/batch-resolve")
    class BatchResolveTests {

        @Test
        @DisplayName("Returns canonical name + verification, never a viewer alias; unknown ids omitted")
        void resolve() throws Exception {
            when(userRepository.findByIdIn(List.of("u1", "u2", "ghost")))
                    .thenReturn(List.of(user("u1", "Jane", true), user("u2", null, false)));

            mockMvc.perform(withKey(post("/internal/users/batch-resolve")).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"userIds\":[\"u1\",\"u2\",\"ghost\"]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.users.u1.canonicalName", is("Jane")))
                    .andExpect(jsonPath("$.data.users.u1.verified", is(true)))
                    .andExpect(jsonPath("$.data.users.u1.viewerAlias", nullValue()))
                    .andExpect(jsonPath("$.data.users.u2.canonicalName", nullValue()))
                    .andExpect(jsonPath("$.data.users.u2.verified", is(false)))
                    .andExpect(jsonPath("$.data.users.ghost").doesNotExist());
        }

        @Test
        @DisplayName("Empty / missing userIds -> 400")
        void validation() throws Exception {
            for (String body : List.of("{\"userIds\":[]}", "{}")) {
                mockMvc.perform(withKey(post("/internal/users/batch-resolve")).contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error", containsString("User IDs list is required")));
            }
            verifyNoInteractions(userRepository);
        }

        @Test
        @DisplayName("The internal endpoint is NOT capped at 100 ids (backend reconciliation jobs)")
        void notCapped() throws Exception {
            when(userRepository.findByIdIn(anyList())).thenReturn(List.of());

            String ids = java.util.stream.IntStream.range(0, 150)
                    .mapToObj(i -> "\"u" + i + "\"")
                    .collect(java.util.stream.Collectors.joining(","));

            mockMvc.perform(withKey(post("/internal/users/batch-resolve")).contentType(MediaType.APPLICATION_JSON)
                            .content("{\"userIds\":[" + ids + "]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success", is(true)));
        }
    }

    @Nested
    @DisplayName("GET /internal/users/lookup")
    class LookupTests {

        @Test
        @DisplayName("Neither phone nor email -> 400 MISSING_IDENTIFIER")
        void missingIdentifier() throws Exception {
            mockMvc.perform(withKey(get("/internal/users/lookup")))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", is("MISSING_IDENTIFIER")))
                    .andExpect(jsonPath("$.message", is("Either phone or email is required")));
        }

        @Test
        @DisplayName("Exact E.164 phone match -> userId, name, verified")
        void exactPhone() throws Exception {
            when(userRepository.findByPhone("+919876543210")).thenReturn(Optional.of(user("u1", "Jane", true)));

            mockMvc.perform(withKey(get("/internal/users/lookup")).param("phone", "+919876543210"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.userId", is("u1")))
                    .andExpect(jsonPath("$.data.name", is("Jane")))
                    .andExpect(jsonPath("$.data.verified", is(true)));
        }

        @ParameterizedTest(name = "phone=''{0}''")
        @ValueSource(strings = {"919876543210", "+91 98765 43210", "+91-98765-43210", "(91) 98765.43210", " 919876543210"})
        @DisplayName("Phone variants (no +, spaces, dashes, URL-decoded '+' as space) normalise to +919876543210")
        void phoneVariants(String phone) throws Exception {
            when(userRepository.findByPhone("+919876543210")).thenReturn(Optional.of(user("u1", "Jane", true)));

            mockMvc.perform(withKey(get("/internal/users/lookup")).param("phone", phone))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.userId", is("u1")));
        }

        @Test
        @DisplayName("10-digit local number falls back to +91")
        void indianFallback() throws Exception {
            when(userRepository.findByPhone("+9876543210")).thenReturn(Optional.empty());
            when(userRepository.findByPhone("+919876543210")).thenReturn(Optional.of(user("u1", "Jane", false)));

            mockMvc.perform(withKey(get("/internal/users/lookup")).param("phone", "98765 43210"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.userId", is("u1")))
                    .andExpect(jsonPath("$.data.verified", is(false)));
        }

        @Test
        @DisplayName("Non-10-digit numbers do not get the +91 retry")
        void noFallbackForOtherLengths() throws Exception {
            mockMvc.perform(withKey(get("/internal/users/lookup")).param("phone", "+15551234567"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error", is("USER_NOT_FOUND")))
                    .andExpect(jsonPath("$.message", is("No user found with the provided phone")));
            verify(userRepository, times(1)).findByPhone(anyString());
        }

        @Test
        @DisplayName("Phone miss falls back to email when both are given (email lower-cased)")
        void phoneMissFallsBackToEmail() throws Exception {
            when(userRepository.findByEmail("jane@example.com")).thenReturn(Optional.of(user("u1", "Jane", true)));

            mockMvc.perform(withKey(get("/internal/users/lookup")).param("phone", "+15551234567").param("email", "Jane@Example.COM"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.userId", is("u1")));
        }

        @Test
        @DisplayName("Phone hit wins over email; email is not queried")
        void phoneWins() throws Exception {
            when(userRepository.findByPhone("+919876543210")).thenReturn(Optional.of(user("u1", "Jane", true)));

            mockMvc.perform(withKey(get("/internal/users/lookup")).param("phone", "+919876543210").param("email", "other@x.com"))
                    .andExpect(jsonPath("$.data.userId", is("u1")));
            verify(userRepository, never()).findByEmail(any());
        }

        @Test
        @DisplayName("Email-only lookup: hit -> 200, miss -> 404 with email message")
        void emailOnly() throws Exception {
            when(userRepository.findByEmail("a@b.com")).thenReturn(Optional.of(user("u1", "A", true)));

            mockMvc.perform(withKey(get("/internal/users/lookup")).param("email", "A@B.com"))
                    .andExpect(status().isOk());
            mockMvc.perform(withKey(get("/internal/users/lookup")).param("email", "none@b.com"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message", is("No user found with the provided email")));
        }

        @Test
        @DisplayName("Both phone and email miss -> 404 with the email message")
        void bothMiss() throws Exception {
            mockMvc.perform(withKey(get("/internal/users/lookup")).param("phone", "+15551234567").param("email", "x@y.z"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.message", is("No user found with the provided email")));
        }

        @Test
        @DisplayName("Blank phone is looked up as '+' and reported as not found (no 400)")
        void blankPhone() throws Exception {
            mockMvc.perform(withKey(get("/internal/users/lookup")).param("phone", ""))
                    .andExpect(status().isNotFound());
            verify(userRepository).findByPhone("+");
        }
    }

    @Nested
    @DisplayName("GET /internal/users/{id} (called by wow-service)")
    class GetByIdTests {

        @Test
        @DisplayName("Endpoint does not exist in identity-service: unknown route -> 404")
        void notExposed() throws Exception {
            mockMvc.perform(withKey(get("/internal/users/u1")))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.success", is(false)));
            verifyNoInteractions(userRepository, userService);
        }
    }

    @Nested
    @DisplayName("Outbox admin")
    class OutboxAdminTests {

        @Test
        @DisplayName("GET failed lists PERMANENTLY_FAILED events with count message")
        void failed() throws Exception {
            OutboundEvent e = new OutboundEvent();
            e.setId("e1");
            e.setEventId("INV_ACC:i");
            e.setEventType("INVITATION_ACCEPTED");
            e.setStatus(EventStatus.PERMANENTLY_FAILED);
            when(outboundEventRepository.findByStatus(EventStatus.PERMANENTLY_FAILED)).thenReturn(List.of(e));

            mockMvc.perform(withKey(get("/internal/admin/outbox/failed")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message", is("Found 1 permanently failed events")))
                    .andExpect(jsonPath("$.data[0].eventId", is("INV_ACC:i")))
                    .andExpect(jsonPath("$.data[0].status", is("PERMANENTLY_FAILED")));
        }

        @Test
        @DisplayName("GET stats counts every status")
        void stats() throws Exception {
            when(outboundEventRepository.countByStatus(EventStatus.PENDING)).thenReturn(1L);
            when(outboundEventRepository.countByStatus(EventStatus.FAILED)).thenReturn(2L);
            when(outboundEventRepository.countByStatus(EventStatus.DELIVERED)).thenReturn(3L);
            when(outboundEventRepository.countByStatus(EventStatus.PERMANENTLY_FAILED)).thenReturn(4L);

            mockMvc.perform(withKey(get("/internal/admin/outbox/stats")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message", is("Outbox statistics")))
                    .andExpect(jsonPath("$.data.pending", is(1)))
                    .andExpect(jsonPath("$.data.failed", is(2)))
                    .andExpect(jsonPath("$.data.delivered", is(3)))
                    .andExpect(jsonPath("$.data.permanentlyFailed", is(4)));
        }

        @Test
        @DisplayName("POST retry resets a failed event to PENDING and saves it")
        void retry() throws Exception {
            OutboundEvent e = new OutboundEvent();
            e.setId("e1");
            e.setEventId("INV_ACC:i");
            e.setMaxRetries(1);
            e.markFailed("boom");
            when(outboundEventRepository.findById("e1")).thenReturn(Optional.of(e));

            mockMvc.perform(withKey(post("/internal/admin/outbox/e1/retry")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data", is("OK")))
                    .andExpect(jsonPath("$.message", is("Event INV_ACC:i reset for redelivery")));

            assertEquals(EventStatus.PENDING, e.getStatus());
            assertEquals(0, e.getRetryCount());
            assertNull(e.getLastError());
            verify(outboundEventRepository).save(e);
        }

        @Test
        @DisplayName("POST retry for an unknown event -> 404")
        void retryUnknown() throws Exception {
            mockMvc.perform(withKey(post("/internal/admin/outbox/missing/retry")))
                    .andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("POST retry for an unknown event saves nothing (currently 500, see BUG above)")
        void retryUnknownSavesNothing() throws Exception {
            mockMvc.perform(withKey(post("/internal/admin/outbox/missing/retry")))
                    .andExpect(status().isNotFound());
            verify(outboundEventRepository, never()).save(any());
        }
    }
}
