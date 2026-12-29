package com.myapp.identityservice.web;

import com.myapp.identityservice.controller.ContactAliasController;
import com.myapp.identityservice.controller.ContextInvitationController;
import com.myapp.identityservice.controller.PlaceholderUserController;
import com.myapp.identityservice.domain.IdentityType;
import com.myapp.identityservice.dto.request.CreateContextInvitationRequest;
import com.myapp.identityservice.dto.request.ResolveOrCreateUserRequest;
import com.myapp.identityservice.dto.request.SetContactAliasRequest;
import com.myapp.identityservice.dto.response.*;
import com.myapp.identityservice.exception.BadRequestException;
import com.myapp.identityservice.exception.ConflictException;
import com.myapp.identityservice.exception.NotFoundException;
import com.myapp.identityservice.service.BatchResolveService;
import com.myapp.identityservice.service.ContactAliasService;
import com.myapp.identityservice.service.ContextInvitationService;
import com.myapp.identityservice.service.PlaceholderUserService;
import com.myapp.identityservice.support.TestJwt;
import com.myapp.identityservice.support.WebMvcSecurityTestConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {PlaceholderUserController.class, ContactAliasController.class, ContextInvitationController.class})
@Import(WebMvcSecurityTestConfig.class)
@ActiveProfiles("test")
class ApiV1ControllersWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private PlaceholderUserService placeholderUserService;
    @MockBean
    private BatchResolveService batchResolveService;
    @MockBean
    private ContactAliasService contactAliasService;
    @MockBean
    private ContextInvitationService contextInvitationService;

    private static final String VIEWER = "viewer-1";

    @Test
    @DisplayName("All /api/v1 endpoints require a JWT; an API key is not enough")
    void requiresJwt() throws Exception {
        mockMvc.perform(get("/api/v1/contacts/aliases")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/invitations/my").header("X-API-Key", TestJwt.INTERNAL_API_KEY))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/v1/users/batch-resolve").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userIds\":[\"u\"]}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(placeholderUserService, batchResolveService, contactAliasService, contextInvitationService);
    }

    @Nested
    @DisplayName("PlaceholderUserController")
    class PlaceholderTests {

        @Test
        @DisplayName("resolve-or-create passes the request and the caller's userId; returns only userId")
        void resolveOrCreate() throws Exception {
            when(placeholderUserService.resolveOrCreate(any(), eq(VIEWER)))
                    .thenReturn(new ResolveOrCreateUserResponse("u9", false, true));

            mockMvc.perform(post("/api/v1/users/resolve-or-create").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"identityKey\":\"+91 98765 43210\",\"identityType\":\"PHONE\",\"aliasName\":\"Mom\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success", is(true)))
                    .andExpect(jsonPath("$.data.userId", is("u9")));

            ArgumentCaptor<ResolveOrCreateUserRequest> r = ArgumentCaptor.forClass(ResolveOrCreateUserRequest.class);
            verify(placeholderUserService).resolveOrCreate(r.capture(), eq(VIEWER));
            assertEquals(IdentityType.PHONE, r.getValue().getIdentityType());
            assertEquals("Mom", r.getValue().getAliasName());
        }

        @Test
        @DisplayName("resolve-or-create never leaks isVerified/isNew to the client (registration-status enumeration)")
        void resolveOrCreateExposesOnlyUserId() throws Exception {
            when(placeholderUserService.resolveOrCreate(any(), eq(VIEWER)))
                    .thenReturn(new ResolveOrCreateUserResponse("u9", true, true));

            mockMvc.perform(post("/api/v1/users/resolve-or-create").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"identityKey\":\"+919876543210\",\"identityType\":\"PHONE\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.userId", is("u9")))
                    .andExpect(jsonPath("$.data.isVerified").doesNotExist())
                    .andExpect(jsonPath("$.data.isNew").doesNotExist())
                    .andExpect(jsonPath("$.data.verified").doesNotExist())
                    .andExpect(jsonPath("$.data.new").doesNotExist())
                    .andExpect(jsonPath("$.data.length()", is(1)));
        }

        @Test
        @DisplayName("resolve-or-create over the daily quota -> generic 429 without limit details")
        void resolveOrCreateQuotaExceeded() throws Exception {
            when(placeholderUserService.resolveOrCreate(any(), eq(VIEWER)))
                    .thenThrow(new com.myapp.identityservice.exception.TooManyRequestsException());

            mockMvc.perform(post("/api/v1/users/resolve-or-create").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"identityKey\":\"+919876543210\",\"identityType\":\"PHONE\"}"))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.success", is(false)))
                    .andExpect(jsonPath("$.error", is("Too many requests")))
                    .andExpect(jsonPath("$.details").doesNotExist());
        }

        @Test
        @DisplayName("resolve-or-create validation: blank key / missing type -> 400")
        void resolveValidation() throws Exception {
            mockMvc.perform(post("/api/v1/users/resolve-or-create").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"identityKey\":\" \"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", containsString("identityKey")))
                    .andExpect(jsonPath("$.error", containsString("identityType")));
            verifyNoInteractions(placeholderUserService);
        }

        @Test
        @DisplayName("Invalid phone (IllegalArgumentException from normaliser) -> 400 with explanation")
        void resolveInvalidPhone() throws Exception {
            when(placeholderUserService.resolveOrCreate(any(), any()))
                    .thenThrow(new IllegalArgumentException("Phone number must include country code in E.164 format (e.g., +919876543210)"));

            mockMvc.perform(post("/api/v1/users/resolve-or-create").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"identityKey\":\"98765\",\"identityType\":\"PHONE\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", containsString("country code")));
        }

        @Test
        @DisplayName("Auth-service outage -> 500 with a generic message (details hidden outside development)")
        void resolveAuthDown() throws Exception {
            when(placeholderUserService.resolveOrCreate(any(), any()))
                    .thenThrow(new RuntimeException("Failed to resolve/create user in auth-service: connection refused"));

            mockMvc.perform(post("/api/v1/users/resolve-or-create").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"identityKey\":\"+919876543210\",\"identityType\":\"PHONE\"}"))
                    .andExpect(status().isInternalServerError())
                    .andExpect(jsonPath("$.error", is("Internal server error")));
        }

        @Test
        @DisplayName("batch-resolve uses the caller as viewer and returns viewer aliases next to canonical names")
        void batchResolve() throws Exception {
            when(batchResolveService.batchResolve(List.of("u1", "u2"), VIEWER)).thenReturn(new BatchResolveResponse(Map.of(
                    "u1", new UserDisplayInfo("Jane", true, "Mom"),
                    "u2", new UserDisplayInfo("Bob", false, null))));

            mockMvc.perform(post("/api/v1/users/batch-resolve").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"userIds\":[\"u1\",\"u2\"]}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.users.u1.canonicalName", is("Jane")))
                    .andExpect(jsonPath("$.data.users.u1.viewerAlias", is("Mom")))
                    .andExpect(jsonPath("$.data.users.u2.viewerAlias", nullValue()))
                    .andExpect(jsonPath("$.data.users.u2.verified", is(false)));
        }

        @Test
        @DisplayName("batch-resolve with an empty list -> 400")
        void batchResolveEmpty() throws Exception {
            mockMvc.perform(post("/api/v1/users/batch-resolve").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"userIds\":[]}"))
                    .andExpect(status().isBadRequest());
            verifyNoInteractions(batchResolveService);
        }

        @Test
        @DisplayName("batch-resolve with more than 100 ids -> 400 (user enumeration cap)")
        void batchResolveCapped() throws Exception {
            String ids = java.util.stream.IntStream.range(0, 101)
                    .mapToObj(i -> "\"u" + i + "\"")
                    .collect(java.util.stream.Collectors.joining(","));

            mockMvc.perform(post("/api/v1/users/batch-resolve").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"userIds\":[" + ids + "]}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", containsString("At most 100 user IDs")));
            verifyNoInteractions(batchResolveService);
        }
    }

    @Nested
    @DisplayName("ContactAliasController")
    class AliasTests {

        @Test
        @DisplayName("POST alias saves for the caller")
        void setAlias() throws Exception {
            ContactAliasResponse r = new ContactAliasResponse();
            r.setId("a1");
            r.setTargetUserId("t");
            r.setAliasName("Mom");
            when(contactAliasService.setAlias(eq(VIEWER), any())).thenReturn(r);

            mockMvc.perform(post("/api/v1/contacts/alias").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"targetUserId\":\"t\",\"aliasName\":\"Mom\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.aliasName", is("Mom")));

            ArgumentCaptor<SetContactAliasRequest> c = ArgumentCaptor.forClass(SetContactAliasRequest.class);
            verify(contactAliasService).setAlias(eq(VIEWER), c.capture());
            assertEquals("t", c.getValue().getTargetUserId());
        }

        @Test
        @DisplayName("POST alias validation and unknown target -> 400 / 404")
        void setAliasErrors() throws Exception {
            mockMvc.perform(post("/api/v1/contacts/alias").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"targetUserId\":\"\",\"aliasName\":\"  \"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", containsString("Target user ID is required")))
                    .andExpect(jsonPath("$.error", containsString("Alias name is required")));

            when(contactAliasService.setAlias(eq(VIEWER), any())).thenThrow(new NotFoundException("Target user not found: t"));
            mockMvc.perform(post("/api/v1/contacts/alias").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"targetUserId\":\"t\",\"aliasName\":\"Mom\"}"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error", is("Target user not found: t")));
        }

        @Test
        @DisplayName("GET aliases returns only the caller's aliases")
        void getAliases() throws Exception {
            when(contactAliasService.getAliases(VIEWER)).thenReturn(List.of(new ContactAliasResponse()));

            mockMvc.perform(get("/api/v1/contacts/aliases").header("Authorization", TestJwt.user(VIEWER)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data", hasSize(1)));
            verify(contactAliasService).getAliases(VIEWER);
        }
    }

    @Nested
    @DisplayName("ContextInvitationController")
    class ContextInvitationTests {

        private ContextInvitationResponse response(String status) {
            ContextInvitationResponse r = new ContextInvitationResponse();
            r.setId("inv-1");
            r.setStatus(status);
            return r;
        }

        @Test
        @DisplayName("POST creates an invitation from the caller (200)")
        void create() throws Exception {
            when(contextInvitationService.createInvitation(eq(VIEWER), any())).thenReturn(response("PENDING"));

            mockMvc.perform(post("/api/v1/invitations").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"targetUserId\":\"t\",\"contextType\":\"TRIP\",\"contextId\":\"c\",\"channel\":\"SMS\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status", is("PENDING")));

            ArgumentCaptor<CreateContextInvitationRequest> c = ArgumentCaptor.forClass(CreateContextInvitationRequest.class);
            verify(contextInvitationService).createInvitation(eq(VIEWER), c.capture());
            assertEquals("c", c.getValue().getContextId());
        }

        @Test
        @DisplayName("POST validation (missing fields) -> 400; duplicate -> 409; unknown target -> 404")
        void createErrors() throws Exception {
            mockMvc.perform(post("/api/v1/invitations").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", containsString("targetUserId")))
                    .andExpect(jsonPath("$.error", containsString("contextType")))
                    .andExpect(jsonPath("$.error", containsString("contextId")))
                    .andExpect(jsonPath("$.error", containsString("channel")));

            String body = "{\"targetUserId\":\"t\",\"contextType\":\"AGREEMENT\",\"contextId\":\"c\",\"channel\":\"IN_APP\"}";
            when(contextInvitationService.createInvitation(eq(VIEWER), any()))
                    .thenThrow(ConflictException.invitationAlreadyPending())
                    .thenThrow(new NotFoundException("Target user not found: t"));
            mockMvc.perform(post("/api/v1/invitations").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isConflict());
            mockMvc.perform(post("/api/v1/invitations").header("Authorization", TestJwt.user(VIEWER))
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("GET /my returns the caller's actionable invitations")
        void my() throws Exception {
            when(contextInvitationService.getMyPendingInvitations(VIEWER))
                    .thenReturn(List.of(response("PENDING"), response("PENDING_USER_ACTION")));

            mockMvc.perform(get("/api/v1/invitations/my").header("Authorization", TestJwt.user(VIEWER)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data", hasSize(2)));
        }

        @Test
        @DisplayName("POST accept / reject act as the caller")
        void acceptReject() throws Exception {
            when(contextInvitationService.acceptInvitation("inv-1", VIEWER)).thenReturn(response("ACCEPTED"));
            when(contextInvitationService.rejectInvitation("inv-1", VIEWER)).thenReturn(response("REJECTED"));

            mockMvc.perform(post("/api/v1/invitations/inv-1/accept").header("Authorization", TestJwt.user(VIEWER)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status", is("ACCEPTED")));
            mockMvc.perform(post("/api/v1/invitations/inv-1/reject").header("Authorization", TestJwt.user(VIEWER)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status", is("REJECTED")));
        }

        @Test
        @DisplayName("Accept by a non-target / expired / unknown invitation -> 400 / 400 / 404")
        void acceptErrors() throws Exception {
            when(contextInvitationService.acceptInvitation("inv-1", VIEWER))
                    .thenThrow(new BadRequestException("You are not the target of this invitation"))
                    .thenThrow(new BadRequestException("This invitation has expired"));
            when(contextInvitationService.rejectInvitation("missing", VIEWER))
                    .thenThrow(new NotFoundException("Invitation not found: missing"));

            mockMvc.perform(post("/api/v1/invitations/inv-1/accept").header("Authorization", TestJwt.user(VIEWER)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", is("You are not the target of this invitation")));
            mockMvc.perform(post("/api/v1/invitations/inv-1/accept").header("Authorization", TestJwt.user(VIEWER)))
                    .andExpect(jsonPath("$.error", is("This invitation has expired")));
            mockMvc.perform(post("/api/v1/invitations/missing/reject").header("Authorization", TestJwt.user(VIEWER)))
                    .andExpect(status().isNotFound());
        }
    }
}
