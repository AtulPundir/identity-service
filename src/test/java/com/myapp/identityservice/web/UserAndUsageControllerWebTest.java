package com.myapp.identityservice.web;

import com.myapp.identityservice.controller.UsageController;
import com.myapp.identityservice.controller.UserController;
import com.myapp.identityservice.domain.UserStatus;
import com.myapp.identityservice.dto.request.UpdateUserRequest;
import com.myapp.identityservice.dto.request.UserFilterRequest;
import com.myapp.identityservice.dto.response.*;
import com.myapp.identityservice.exception.BadRequestException;
import com.myapp.identityservice.exception.ConflictException;
import com.myapp.identityservice.exception.NotFoundException;
import com.myapp.identityservice.exception.UsageLimitExceededException;
import com.myapp.identityservice.service.GroupService;
import com.myapp.identityservice.service.UsageService;
import com.myapp.identityservice.service.UserService;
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

import java.time.LocalDate;
import java.util.List;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {UserController.class, UsageController.class})
@Import(WebMvcSecurityTestConfig.class)
@ActiveProfiles("test")
class UserAndUsageControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private UserService userService;
    @MockBean
    private GroupService groupService;
    @MockBean
    private UsageService usageService;

    private static UserResponse user(String id) {
        UserResponse r = new UserResponse();
        r.setId(id);
        r.setName("Jane");
        r.setStatus(UserStatus.ACTIVE);
        return r;
    }

    @Nested
    @DisplayName("Authentication")
    class AuthTests {

        @Test
        @DisplayName("No token -> 401 JSON error, controller not called")
        void noToken() throws Exception {
            mockMvc.perform(get("/users/me"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.success", is(false)))
                    .andExpect(jsonPath("$.error", is("No token provided")));
            verifyNoInteractions(userService);
        }

        @Test
        @DisplayName("An internal API key is not a substitute for a JWT on user endpoints")
        void apiKeyNotAccepted() throws Exception {
            mockMvc.perform(get("/users/me").header("X-API-Key", TestJwt.INTERNAL_API_KEY))
                    .andExpect(status().isUnauthorized());
        }

        @Test
        @DisplayName("Expired / forged / claimless tokens -> 401")
        void badTokens() throws Exception {
            mockMvc.perform(get("/users/me").header("Authorization", TestJwt.expired("u1")))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error", is("Token expired")));
            mockMvc.perform(get("/users/me").header("Authorization", TestJwt.signedWithOtherKey("u1")))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error", is("Invalid token")));
            mockMvc.perform(get("/users/me").header("Authorization", TestJwt.withoutUserId()))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error", is("Invalid token")));
        }
    }

    @Nested
    @DisplayName("UserController")
    class UserTests {

        @Test
        @DisplayName("GET /users/me resolves the user from the JWT")
        void me() throws Exception {
            when(userService.getCurrentUser("u1")).thenReturn(user("u1"));

            mockMvc.perform(get("/users/me").header("Authorization", TestJwt.user("u1")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success", is(true)))
                    .andExpect(jsonPath("$.data.id", is("u1")))
                    .andExpect(jsonPath("$.message").doesNotExist());
        }

        @Test
        @DisplayName("GET /users/me for a JWT user without a profile -> 404")
        void meNotFound() throws Exception {
            when(userService.getCurrentUser("ghost")).thenThrow(NotFoundException.user("ghost"));

            mockMvc.perform(get("/users/me").header("Authorization", TestJwt.user("ghost")))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error", is("User not found")));
        }

        @Test
        @DisplayName("GET /users (admin) uses defaults page=1, limit=20 and no filters")
        void listDefaults() throws Exception {
            when(userService.listUsers(eq(1), eq(20), any()))
                    .thenReturn(ApiResponse.success(List.of(user("u1")), new PaginationInfo(1, 20, 1)));

            mockMvc.perform(get("/users").header("Authorization", TestJwt.admin("a")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data", hasSize(1)))
                    .andExpect(jsonPath("$.pagination.totalPages", is(1)));

            ArgumentCaptor<UserFilterRequest> f = ArgumentCaptor.forClass(UserFilterRequest.class);
            verify(userService).listUsers(eq(1), eq(20), f.capture());
            assertNull(f.getValue().getStatus());
            assertNull(f.getValue().getVerified());
        }

        @Test
        @DisplayName("GET /users passes page, limit, status and verified filters")
        void listWithFilters() throws Exception {
            when(userService.listUsers(eq(2), eq(5), any())).thenReturn(ApiResponse.success(List.of(), new PaginationInfo(2, 5, 0)));

            mockMvc.perform(get("/users").header("Authorization", TestJwt.bearer("a", "admin"))
                            .param("page", "2").param("limit", "5").param("status", "INACTIVE").param("verified", "true"))
                    .andExpect(status().isOk());

            ArgumentCaptor<UserFilterRequest> f = ArgumentCaptor.forClass(UserFilterRequest.class);
            verify(userService).listUsers(eq(2), eq(5), f.capture());
            assertEquals(UserStatus.INACTIVE, f.getValue().getStatus());
            assertTrue(f.getValue().getVerified());
        }

        @Test
        @DisplayName("GET /users as a regular user -> 403")
        void listForbiddenForUsers() throws Exception {
            mockMvc.perform(get("/users").header("Authorization", TestJwt.user("u1")))
                    .andExpect(status().isForbidden());
            verifyNoInteractions(userService);
        }

        @Test
        @DisplayName("GET /users as a regular user never reaches the service (currently answered with 500, see BUG above)")
        void listNotExecutedForUsers() throws Exception {
            mockMvc.perform(get("/users").header("Authorization", TestJwt.user("u1")))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error", is("Access denied")));
            verifyNoInteractions(userService);
        }

        @Test
        @DisplayName("GET /users?status=BOGUS -> 400")
        void listInvalidStatus() throws Exception {
            mockMvc.perform(get("/users").header("Authorization", TestJwt.admin("a")).param("status", "BOGUS"))
                    .andExpect(status().isBadRequest());
        }

        @Test
        @DisplayName("GET /users/{id}: self -> 200, another user's id -> 403, admin + missing -> 404")
        void getById() throws Exception {
            when(userService.getUserById("u1")).thenReturn(user("u1"));
            when(userService.getUserById("x")).thenThrow(NotFoundException.user("x"));

            mockMvc.perform(get("/users/u1").header("Authorization", TestJwt.user("u1")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.name", is("Jane")));
            mockMvc.perform(get("/users/victim").header("Authorization", TestJwt.user("u1")))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error", is("Access denied")));
            verify(userService, never()).getUserById("victim");
            mockMvc.perform(get("/users/x").header("Authorization", TestJwt.admin("a")))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.success", is(false)));
        }

        @Test
        @DisplayName("An admin may read any user's profile")
        void adminReadsAnyProfile() throws Exception {
            when(userService.getUserById("u1")).thenReturn(user("u1"));

            mockMvc.perform(get("/users/u1").header("Authorization", TestJwt.admin("a")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.id", is("u1")));
        }

        @Test
        @DisplayName("PATCH /users/{id} -> 200 with message")
        void patchUser() throws Exception {
            when(userService.updateUser(eq("u1"), any(UpdateUserRequest.class))).thenReturn(user("u1"));

            mockMvc.perform(patch("/users/u1").header("Authorization", TestJwt.user("u1"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Jane\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message", is("User updated successfully")));

            ArgumentCaptor<UpdateUserRequest> r = ArgumentCaptor.forClass(UpdateUserRequest.class);
            verify(userService).updateUser(eq("u1"), r.capture());
            assertEquals("Jane", r.getValue().getName());
        }

        @Test
        @DisplayName("PATCH /users/{id} can no longer set status (mass assignment removed) -> 400")
        void patchCannotSetStatus() throws Exception {
            mockMvc.perform(patch("/users/u1").header("Authorization", TestJwt.user("u1"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\"}"))
                    .andExpect(status().isBadRequest());
            verifyNoInteractions(userService);
        }

        @Test
        @DisplayName("PATCH /users/{id} validation: empty name and bad email -> 400 listing both fields")
        void patchValidation() throws Exception {
            mockMvc.perform(patch("/users/u1").header("Authorization", TestJwt.user("u1"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\",\"email\":\"nope\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", org.hamcrest.Matchers.startsWith("Validation failed: [")))
                    .andExpect(jsonPath("$.error", containsString("\"field\":\"name\"")))
                    .andExpect(jsonPath("$.error", containsString("\"field\":\"email\"")));
            verifyNoInteractions(userService);
        }

        @Test
        @DisplayName("PATCH /users/{id} email conflict -> 409")
        void patchConflict() throws Exception {
            when(userService.updateUser(eq("u1"), any())).thenThrow(ConflictException.emailInUse());

            mockMvc.perform(patch("/users/u1").header("Authorization", TestJwt.user("u1"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"taken@x.com\"}"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error", is("Email already in use")));
        }

        @Test
        @DisplayName("PATCH /users/{id} with malformed JSON -> 400")
        void patchMalformed() throws Exception {
            mockMvc.perform(patch("/users/u1").header("Authorization", TestJwt.user("u1"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", is("Malformed request body")));
        }

        @Test
        @DisplayName("A regular user cannot modify, read the groups of, or delete another user")
        void cannotModifyOthers() throws Exception {
            mockMvc.perform(patch("/users/victim").header("Authorization", TestJwt.user("attacker"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Pwned\"}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(delete("/users/victim").header("Authorization", TestJwt.user("attacker")))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/users/victim/groups").header("Authorization", TestJwt.user("attacker")))
                    .andExpect(status().isForbidden());
            verifyNoInteractions(userService, groupService);
        }

        @Test
        @DisplayName("DELETE /users/{id} -> 200 soft delete / 404")
        void deleteUser() throws Exception {
            UserResponse deleted = user("u1");
            deleted.setStatus(UserStatus.DELETED);
            when(userService.deleteUser("u1")).thenReturn(deleted);
            when(userService.deleteUser("x")).thenThrow(NotFoundException.user("x"));

            mockMvc.perform(delete("/users/u1").header("Authorization", TestJwt.admin("a")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message", is("User deleted successfully")))
                    .andExpect(jsonPath("$.data.status", is("DELETED")));
            mockMvc.perform(delete("/users/x").header("Authorization", TestJwt.admin("a")))
                    .andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("GET /users/{id}/groups: self -> 200, another user -> 403, admin + missing -> 404")
        void userGroups() throws Exception {
            GroupResponse g = new GroupResponse();
            g.setId("g1");
            when(groupService.getUserGroups("u1")).thenReturn(List.of(g));
            when(groupService.getUserGroups("x")).thenThrow(NotFoundException.user("x"));

            mockMvc.perform(get("/users/u1/groups").header("Authorization", TestJwt.user("u1")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].id", is("g1")));
            mockMvc.perform(get("/users/x/groups").header("Authorization", TestJwt.user("u1")))
                    .andExpect(status().isForbidden());
            verify(groupService, never()).getUserGroups("x");
            mockMvc.perform(get("/users/x/groups").header("Authorization", TestJwt.admin("a")))
                    .andExpect(status().isNotFound());
        }

        @Test
        @DisplayName("POST /users (removed endpoint) -> 405")
        void postUsersNotAllowed() throws Exception {
            mockMvc.perform(post("/users").header("Authorization", TestJwt.admin("a"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                    .andExpect(status().isMethodNotAllowed());
        }

        @Test
        @DisplayName("POST /users no longer creates users (endpoint moved to POST /internal/users)")
        void postUsersDoesNotCreate() throws Exception {
            mockMvc.perform(post("/users").header("Authorization", TestJwt.admin("a"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                    .andExpect(status().isMethodNotAllowed());
            verifyNoInteractions(userService);
        }
    }

    @Nested
    @DisplayName("UsageController")
    class UsageTests {

        @Test
        @DisplayName("Another user's usage -> 403 on every usage endpoint; the service is never called")
        void otherUsersUsageForbidden() throws Exception {
            String other = TestJwt.user("u2");
            mockMvc.perform(post("/users/u1/usage/check").header("Authorization", other)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":5}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post("/users/u1/usage/consume").header("Authorization", other)
                            .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":3}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/users/u1/usage/current").header("Authorization", other))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/users/u1/usage/2026/10").header("Authorization", other))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get("/users/u1/usage").header("Authorization", other))
                    .andExpect(status().isForbidden());
            verifyNoInteractions(usageService);
        }

        @Test
        @DisplayName("An admin may read another user's usage")
        void adminReadsAnyUsage() throws Exception {
            when(usageService.getCurrentMonthUsage("u1")).thenReturn(null);
            mockMvc.perform(get("/users/u1/usage/current").header("Authorization", TestJwt.admin("a")))
                    .andExpect(status().isOk());
            verify(usageService).getCurrentMonthUsage("u1");
        }

        @Test
        @DisplayName("Wrong content type -> 415, not 500")
        void unsupportedMediaType() throws Exception {
            mockMvc.perform(post("/users/u1/usage/check").header("Authorization", TestJwt.user("u1"))
                            .contentType(MediaType.TEXT_PLAIN).content("amount=5"))
                    .andExpect(status().isUnsupportedMediaType())
                    .andExpect(jsonPath("$.success", is(false)));
            verifyNoInteractions(usageService);
        }

        @Test
        @DisplayName("POST check -> 200 with allowance")
        void check() throws Exception {
            when(usageService.checkUsage("u1", 5)).thenReturn(UsageCheckResponse.from(10, 2, 5));

            mockMvc.perform(post("/users/u1/usage/check").header("Authorization", TestJwt.user("u1"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":5}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.allowed", is(true)))
                    .andExpect(jsonPath("$.data.remaining", is(8)))
                    .andExpect(jsonPath("$.data.unlimited", is(false)));
        }

        @Test
        @DisplayName("POST check/consume validation: missing and non-positive amounts -> 400")
        void checkValidation() throws Exception {
            for (String body : List.of("{}", "{\"amount\":0}", "{\"amount\":-1}")) {
                mockMvc.perform(post("/users/u1/usage/check").header("Authorization", TestJwt.user("u1"))
                                .contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().isBadRequest())
                        .andExpect(jsonPath("$.error", containsString("\"field\":\"amount\"")));
                mockMvc.perform(post("/users/u1/usage/consume").header("Authorization", TestJwt.user("u1"))
                                .contentType(MediaType.APPLICATION_JSON).content(body))
                        .andExpect(status().isBadRequest());
            }
            verifyNoInteractions(usageService);
        }

        @Test
        @DisplayName("POST consume forwards the idempotency key -> 200 with message")
        void consume() throws Exception {
            when(usageService.consumeUsage("u1", 3, "idem-1")).thenReturn(UsageConsumeResponse.from(10, 3));

            mockMvc.perform(post("/users/u1/usage/consume").header("Authorization", TestJwt.user("u1"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":3,\"idempotencyKey\":\"idem-1\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.message", is("Usage consumed successfully")))
                    .andExpect(jsonPath("$.data.utilised", is(3)))
                    .andExpect(jsonPath("$.data.remaining", is(7)));
        }

        @Test
        @DisplayName("POST consume over the limit -> 429 with details")
        void consumeOverLimit() throws Exception {
            when(usageService.consumeUsage("u1", 9, null)).thenThrow(new UsageLimitExceededException(10, 5, 9));

            mockMvc.perform(post("/users/u1/usage/consume").header("Authorization", TestJwt.user("u1"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":9}"))
                    .andExpect(status().isTooManyRequests())
                    .andExpect(jsonPath("$.success", is(false)))
                    .andExpect(jsonPath("$.message", is("Monthly usage limit exceeded")))
                    .andExpect(jsonPath("$.details.monthlyLimit", is(10)))
                    .andExpect(jsonPath("$.details.utilised", is(5)))
                    .andExpect(jsonPath("$.details.requested", is(9)))
                    .andExpect(jsonPath("$.details.remaining", is(5)));
        }

        @Test
        @DisplayName("POST consume while another operation holds the lock -> 400")
        void consumeLocked() throws Exception {
            when(usageService.consumeUsage("u1", 1, null))
                    .thenThrow(new BadRequestException("Another operation in progress, please retry"));

            mockMvc.perform(post("/users/u1/usage/consume").header("Authorization", TestJwt.user("u1"))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":1}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", is("Another operation in progress, please retry")));
        }

        @Test
        @DisplayName("GET current / specific month / yearly (default year = current year)")
        void queries() throws Exception {
            when(usageService.getCurrentMonthUsage("u1")).thenReturn(UsageResponse.defaultUsage("u1", 2026, 10, 50));
            when(usageService.getMonthlyUsage("u1", 2026, 3)).thenReturn(UsageResponse.defaultUsage("u1", 2026, 3, 50));
            when(usageService.getYearlyUsage("u1", 2025)).thenReturn(List.of());
            when(usageService.getYearlyUsage("u1", LocalDate.now().getYear())).thenReturn(List.of(new UsageResponse()));

            mockMvc.perform(get("/users/u1/usage/current").header("Authorization", TestJwt.user("u1")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.remaining", is(50)));
            mockMvc.perform(get("/users/u1/usage/2026/3").header("Authorization", TestJwt.user("u1")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.month", is(3)));
            mockMvc.perform(get("/users/u1/usage").param("year", "2025").header("Authorization", TestJwt.user("u1")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data", hasSize(0)));
            mockMvc.perform(get("/users/u1/usage").header("Authorization", TestJwt.user("u1")))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data", hasSize(1)));
        }

        @Test
        @DisplayName("GET month 13 -> 400; unknown usage record -> 404")
        void queryErrors() throws Exception {
            when(usageService.getMonthlyUsage("u1", 2026, 13)).thenThrow(new BadRequestException("Month must be between 1 and 12"));
            when(usageService.getMonthlyUsage("u1", 2020, 1)).thenThrow(NotFoundException.usage());

            mockMvc.perform(get("/users/u1/usage/2026/13").header("Authorization", TestJwt.user("u1")))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error", is("Month must be between 1 and 12")));
            mockMvc.perform(get("/users/u1/usage/2020/1").header("Authorization", TestJwt.user("u1")))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error", is("Usage record not found")));
        }
    }
}
