package com.myapp.identityservice.unit;

import com.myapp.identityservice.dto.response.ApiResponse;
import com.myapp.identityservice.exception.*;
import com.myapp.identityservice.util.CuidGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.web.bind.MethodArgumentNotValidException;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ExceptionHandlingTest {

    @Nested
    @DisplayName("Exception factories")
    class FactoryTests {

        @Test
        @DisplayName("ConflictException factories -> 409 with stable messages")
        void conflictFactories() {
            assertEquals("User with this ID already exists", ConflictException.userIdExists().getMessage());
            assertEquals("User with this email already exists", ConflictException.emailExists().getMessage());
            assertEquals("User with this phone already exists", ConflictException.phoneExists().getMessage());
            assertEquals("Email already in use", ConflictException.emailInUse().getMessage());
            assertEquals("Group with this name already exists at this level", ConflictException.groupNameExists().getMessage());
            assertEquals("You have already created a group with this name", ConflictException.groupNameExistsForUser().getMessage());
            assertEquals("User is already in this group", ConflictException.userAlreadyInGroup().getMessage());
            assertEquals("A group with the same name 'Trip' and identical members already exists (groupId: g1)",
                    ConflictException.duplicateGroup("g1", "Trip").getMessage());
            assertEquals("An invitation for this identifier already exists for this group",
                    ConflictException.invitationAlreadyExists().getMessage());
            assertEquals("An invitation for this user in this context is already awaiting user action",
                    ConflictException.invitationAlreadyAwaitingUserAction().getMessage());
            assertEquals("A pending invitation already exists for this user in this context",
                    ConflictException.invitationAlreadyPending().getMessage());
            ConflictException c = new ConflictException("x");
            assertEquals(HttpStatus.CONFLICT, c.getStatus());
            assertEquals("Conflict", c.getErrorCode());
        }

        @Test
        @DisplayName("NotFoundException factories -> 404 (ids are not leaked in user/group messages)")
        void notFoundFactories() {
            assertEquals("User not found", NotFoundException.user("secret-id").getMessage());
            assertEquals("User not found with authUserId: a1", NotFoundException.userWithAuthId("a1").getMessage());
            assertEquals("Group not found", NotFoundException.group("g").getMessage());
            assertEquals("Parent group not found", NotFoundException.parentGroup().getMessage());
            assertEquals("Usage record not found", NotFoundException.usage().getMessage());
            assertEquals(HttpStatus.NOT_FOUND, NotFoundException.usage().getStatus());
        }

        @Test
        @DisplayName("BadRequest/Unauthorized/UsageLimitExceeded carry their status and codes")
        void otherExceptions() {
            assertEquals(HttpStatus.BAD_REQUEST, new BadRequestException("b").getStatus());
            assertEquals("Bad Request", new BadRequestException("b").getErrorCode());
            assertEquals(HttpStatus.UNAUTHORIZED, new UnauthorizedException("u").getStatus());

            UsageLimitExceededException e = new UsageLimitExceededException(10, 8, 5);
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, e.getStatus());
            assertEquals("USAGE_LIMIT_EXCEEDED", e.getErrorCode());
            assertEquals("Monthly usage limit exceeded", e.getMessage());
            assertEquals(2, e.getRemaining());
            assertEquals(0, new UsageLimitExceededException(10, 15, 1).getRemaining(), "remaining is clamped at 0");
        }
    }

    @Nested
    @DisplayName("GlobalExceptionHandler")
    class HandlerTests {

        private GlobalExceptionHandler handler;

        @BeforeEach
        void setUp() {
            handler = new GlobalExceptionHandler();
            ReflectionTestUtils.setField(handler, "activeProfile", "production");
        }

        @Test
        @DisplayName("AppException -> its status and {success:false, error:message}")
        void appException() {
            ResponseEntity<ApiResponse<Object>> r = handler.handleAppException(new ConflictException("dup"));

            assertEquals(HttpStatus.CONFLICT, r.getStatusCode());
            assertFalse(r.getBody().isSuccess());
            assertEquals("dup", r.getBody().getError());
        }

        @Test
        @DisplayName("UsageLimitExceeded -> 429 with details map")
        void usageLimit() {
            ResponseEntity<Map<String, Object>> r = handler.handleUsageLimitExceeded(new UsageLimitExceededException(10, 8, 5));

            assertEquals(HttpStatus.TOO_MANY_REQUESTS, r.getStatusCode());
            assertEquals(false, r.getBody().get("success"));
            assertEquals("Monthly usage limit exceeded", r.getBody().get("message"));
            assertEquals(Map.of("monthlyLimit", 10, "utilised", 8, "requested", 5, "remaining", 2),
                    r.getBody().get("details"));
        }

        @Test
        @DisplayName("IllegalArgumentException -> 400 with the message")
        void illegalArgument() {
            ResponseEntity<ApiResponse<Object>> r = handler.handleIllegalArgumentException(new IllegalArgumentException("bad phone"));

            assertEquals(HttpStatus.BAD_REQUEST, r.getStatusCode());
            assertEquals("bad phone", r.getBody().getError());
        }

        @Test
        @DisplayName("Validation errors -> 400 'Validation failed: [{field,message},...]'")
        void validation() throws Exception {
            BeanPropertyBindingResult binding = new BeanPropertyBindingResult(new Object(), "req");
            binding.rejectValue(null, "x"); // global error is ignored
            binding = new BeanPropertyBindingResult(new Target(), "req");
            binding.rejectValue("name", "NotBlank", "Name is required");
            binding.rejectValue("email", "Email", "Invalid email format");
            MethodParameter param = new MethodParameter(Target.class.getDeclaredMethod("setName", String.class), 0);

            ResponseEntity<ApiResponse<Object>> r = handler.handleValidationException(
                    new MethodArgumentNotValidException(param, binding));

            assertEquals(HttpStatus.BAD_REQUEST, r.getStatusCode());
            assertEquals("Validation failed: [{\"field\":\"name\",\"message\":\"Name is required\"},"
                    + "{\"field\":\"email\",\"message\":\"Invalid email format\"}]", r.getBody().getError());
        }

        @Test
        @DisplayName("Unexpected exception -> 500 with a generic message outside development")
        void genericProduction() {
            ResponseEntity<ApiResponse<Object>> r = handler.handleGenericException(new RuntimeException("secret detail"));

            assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, r.getStatusCode());
            assertEquals("Internal server error", r.getBody().getError());
        }

        @Test
        @DisplayName("Unexpected exception -> 500 exposing the message in the development profile")
        void genericDevelopment() {
            ReflectionTestUtils.setField(handler, "activeProfile", "development");

            assertEquals("secret detail",
                    handler.handleGenericException(new RuntimeException("secret detail")).getBody().getError());
        }
    }

    @Nested
    @DisplayName("CuidGenerator")
    class CuidTests {

        @Test
        @DisplayName("Generates 25-char lowercase hex ids that fit the VARCHAR(30) id columns")
        void shouldGenerateShape() {
            String id = new CuidGenerator().generate();

            assertEquals(25, id.length());
            assertTrue(id.matches("[0-9a-f]{25}"), id);
        }

        @Test
        @DisplayName("Ids are unique across many calls")
        void shouldBeUnique() {
            CuidGenerator gen = new CuidGenerator();
            Set<String> ids = new HashSet<>();
            for (int i = 0; i < 5000; i++) ids.add(gen.generate());

            assertEquals(5000, ids.size());
        }

        @Test
        @DisplayName("Ids generated later sort after earlier ones (time-ordered UUIDv7 prefix)")
        void shouldBeTimeOrdered() throws Exception {
            CuidGenerator gen = new CuidGenerator();
            String first = gen.generate();
            Thread.sleep(5);
            String second = gen.generate();

            assertTrue(second.compareTo(first) > 0);
        }
    }

    static class Target {
        private String name;
        private String email;

        public String getName() { return name; }
        public void setName(String name) { this.name = name; }
        public String getEmail() { return email; }
        public void setEmail(String email) { this.email = email; }
    }
}
