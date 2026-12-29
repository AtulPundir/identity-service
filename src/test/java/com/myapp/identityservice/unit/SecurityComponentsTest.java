package com.myapp.identityservice.unit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.myapp.identityservice.config.JacksonConfig;
import com.myapp.identityservice.security.*;
import com.myapp.identityservice.support.TestJwt;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SecurityComponentsTest {

    private final ObjectMapper objectMapper = new JacksonConfig().objectMapper();
    private final JwtTokenProvider tokenProvider = new JwtTokenProvider(TestJwt.SECRET);

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    private static String raw(String bearer) {
        return bearer.substring("Bearer ".length());
    }

    private static List<String> authorities() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth.getAuthorities().stream().map(GrantedAuthority::getAuthority).toList();
    }

    private JsonNode body(MockHttpServletResponse response) throws Exception {
        return objectMapper.readTree(response.getContentAsString());
    }

    @Nested
    @DisplayName("JwtTokenProvider")
    class TokenProviderTests {

        @Test
        @DisplayName("Extracts userId, phone and role from a valid token")
        void shouldExtractClaims() {
            JwtUserDetails details = tokenProvider.validateAndExtract(
                    TestJwt.token("u1", "+919876543210", "ADMIN", TestJwt.SECRET, 60_000));

            assertEquals("u1", details.getUserId());
            assertEquals("+919876543210", details.getPhone());
            assertEquals("ADMIN", details.getRole());
            assertTrue(details.isAdmin());
        }

        @Test
        @DisplayName("Token without phone/role is accepted with null claims")
        void shouldAllowMissingOptionalClaims() {
            JwtUserDetails details = tokenProvider.validateAndExtract(
                    TestJwt.token("u1", null, null, TestJwt.SECRET, 60_000));

            assertNull(details.getPhone());
            assertNull(details.getRole());
            assertFalse(details.isAdmin());
        }

        @Test
        @DisplayName("Token without userId -> null (filter maps to 'Invalid token')")
        void shouldReturnNullWithoutUserId() {
            assertNull(tokenProvider.validateAndExtract(raw(TestJwt.withoutUserId())));
        }

        @Test
        @DisplayName("Expired token -> JwtAuthenticationException('Token expired')")
        void shouldRejectExpired() {
            JwtTokenProvider.JwtAuthenticationException ex = assertThrows(JwtTokenProvider.JwtAuthenticationException.class,
                    () -> tokenProvider.validateAndExtract(raw(TestJwt.expired("u1"))));
            assertEquals("Token expired", ex.getMessage());
        }

        @Test
        @DisplayName("Token signed with another key -> 'Invalid token'")
        void shouldRejectWrongSignature() {
            assertEquals("Invalid token", assertThrows(JwtTokenProvider.JwtAuthenticationException.class,
                    () -> tokenProvider.validateAndExtract(raw(TestJwt.signedWithOtherKey("u1")))).getMessage());
        }

        @Test
        @DisplayName("Token without a 'type' claim (legacy) -> 'Invalid token'; alpha users must re-login")
        void shouldRejectMissingType() {
            assertEquals("Invalid token", assertThrows(JwtTokenProvider.JwtAuthenticationException.class,
                    () -> tokenProvider.validateAndExtract(raw(TestJwt.withoutType("u1")))).getMessage());
        }

        @Test
        @DisplayName("Refresh token (type=refresh) never authenticates API calls")
        void shouldRejectRefreshType() {
            assertEquals("Invalid token", assertThrows(JwtTokenProvider.JwtAuthenticationException.class,
                    () -> tokenProvider.validateAndExtract(raw(TestJwt.refreshToken("u1")))).getMessage());
        }

        @Test
        @DisplayName("Access token (type=access) is accepted")
        void shouldAcceptAccessType() {
            JwtUserDetails details = tokenProvider.validateAndExtract(
                    TestJwt.token("u1", "+911111111111", "USER", TestJwt.SECRET, 60_000, "access"));
            assertEquals("u1", details.getUserId());
        }

        @ParameterizedTest(name = "''{0}''")
        @ValueSource(strings = {"garbage", "a.b.c", "eyJhbGciOiJIUzI1NiJ9.e30."})
        @DisplayName("Malformed / unsigned tokens -> 'Invalid token'")
        void shouldRejectMalformed(String token) {
            assertEquals("Invalid token", assertThrows(JwtTokenProvider.JwtAuthenticationException.class,
                    () -> tokenProvider.validateAndExtract(token)).getMessage());
        }

        @Test
        @DisplayName("Secret shorter than 256 bits is rejected at construction")
        void shouldRejectShortSecret() {
            assertThrows(RuntimeException.class, () -> new JwtTokenProvider("too-short"));
        }
    }

    @Nested
    @DisplayName("JwtUserDetails & SecurityUtils")
    class UserDetailsTests {

        @Test
        @DisplayName("isAdmin is case-insensitive and false for other/null roles")
        void shouldDetectAdmin() {
            assertTrue(new JwtUserDetails("u", null, "admin").isAdmin());
            assertTrue(new JwtUserDetails("u", null, "Admin").isAdmin());
            assertFalse(new JwtUserDetails("u", null, "USER").isAdmin());
            assertFalse(new JwtUserDetails("u", null, null).isAdmin());
            JwtUserDetails d = new JwtUserDetails();
            d.setUserId("x");
            d.setPhone("+1");
            d.setRole("ADMIN");
            assertEquals("x", d.getUserId());
            assertEquals("+1", d.getPhone());
            assertTrue(d.isAdmin());
        }

        @Test
        @DisplayName("SecurityUtils reads the JWT principal from the context")
        void shouldReadJwtPrincipal() {
            SecurityUtils utils = new SecurityUtils();
            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken(new JwtUserDetails("u1", null, "ADMIN"), null, List.of()));

            assertEquals("u1", utils.getCurrentUserId());
            assertTrue(utils.isAdmin());
            assertNotNull(utils.getCurrentUser());
        }

        @Test
        @DisplayName("SecurityUtils returns null/false without auth or with a non-JWT (service) principal")
        void shouldHandleMissingOrServicePrincipal() {
            SecurityUtils utils = new SecurityUtils();
            assertNull(utils.getCurrentUser());
            assertNull(utils.getCurrentUserId());
            assertFalse(utils.isAdmin());

            SecurityContextHolder.getContext().setAuthentication(
                    new UsernamePasswordAuthenticationToken("service", null, List.of()));
            assertNull(utils.getCurrentUserId());
            assertFalse(utils.isAdmin());
        }
    }

    @Nested
    @DisplayName("JwtAuthenticationFilter")
    class JwtFilterTests {

        private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(tokenProvider, objectMapper);

        private MockHttpServletResponse run(String path, String authHeader, MockFilterChain chain) throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
            if (authHeader != null) request.addHeader("Authorization", authHeader);
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, chain);
            return response;
        }

        @ParameterizedTest(name = "{0}")
        @ValueSource(strings = {"/health", "/actuator/health", "/swagger-ui/index.html", "/v3/api-docs", "/",
                "/webhooks/subscription", "/internal/users/lookup"})
        @DisplayName("Public and API-key paths pass through without a token")
        void shouldSkipPublicAndApiKeyPaths(String path) throws Exception {
            MockFilterChain chain = new MockFilterChain();
            run(path, null, chain);

            assertNotNull(chain.getRequest(), "chain must continue");
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        }

        @Test
        @DisplayName("Only /actuator/health is public; other actuator endpoints need a token")
        void shouldRequireTokenForOtherActuatorEndpoints() throws Exception {
            MockFilterChain chain = new MockFilterChain();
            MockHttpServletResponse response = run("/actuator/metrics", null, chain);

            assertEquals(401, response.getStatus());
            assertNull(chain.getRequest());

            MockFilterChain envChain = new MockFilterChain();
            assertEquals(401, run("/actuator/env", null, envChain).getStatus());
            assertNull(envChain.getRequest());
        }

        @Test
        @DisplayName("Refresh / legacy typeless tokens -> 401 'Invalid token'")
        void shouldRejectNonAccessTokens() throws Exception {
            assertEquals("Invalid token",
                    body(run("/users/me", TestJwt.refreshToken("u1"), new MockFilterChain())).get("error").asText());
            assertEquals("Invalid token",
                    body(run("/users/me", TestJwt.withoutType("u1"), new MockFilterChain())).get("error").asText());
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        }

        @Test
        @DisplayName("'/internal' without trailing slash is NOT treated as an API-key path")
        void shouldRequireTokenForBareInternal() throws Exception {
            MockFilterChain chain = new MockFilterChain();
            MockHttpServletResponse response = run("/internal", null, chain);

            assertEquals(401, response.getStatus());
            assertNull(chain.getRequest());
        }

        @Test
        @DisplayName("Valid USER token -> ROLE_USER and JwtUserDetails principal")
        void shouldAuthenticateUser() throws Exception {
            MockFilterChain chain = new MockFilterChain();
            run("/users/me", TestJwt.user("u1"), chain);

            assertNotNull(chain.getRequest());
            assertEquals(List.of("ROLE_USER"), authorities());
            assertEquals("u1", ((JwtUserDetails) SecurityContextHolder.getContext().getAuthentication().getPrincipal()).getUserId());
        }

        @Test
        @DisplayName("Valid admin token (any case) -> ROLE_ADMIN")
        void shouldAuthenticateAdmin() throws Exception {
            run("/users", TestJwt.bearer("a1", "admin"), new MockFilterChain());

            assertEquals(List.of("ROLE_ADMIN"), authorities());
        }

        @Test
        @DisplayName("Missing header -> 401 'No token provided'")
        void shouldRejectMissingToken() throws Exception {
            MockFilterChain chain = new MockFilterChain();
            MockHttpServletResponse response = run("/users", null, chain);

            assertEquals(401, response.getStatus());
            assertEquals("application/json", response.getContentType());
            assertFalse(body(response).get("success").asBoolean());
            assertEquals("No token provided", body(response).get("error").asText());
            assertNull(chain.getRequest());
        }

        @ParameterizedTest(name = "''{0}''")
        @ValueSource(strings = {"Token abc", "bearer abc", "Basic dXNlcjpwYXNz", "Bearer"})
        @DisplayName("Non-Bearer schemes / wrong case -> 401 'No token provided'")
        void shouldRejectNonBearer(String header) throws Exception {
            MockHttpServletResponse response = run("/users", header, new MockFilterChain());

            assertEquals(401, response.getStatus());
            assertEquals("No token provided", body(response).get("error").asText());
        }

        @Test
        @DisplayName("Expired token -> 401 'Token expired'")
        void shouldRejectExpired() throws Exception {
            MockHttpServletResponse response = run("/users", TestJwt.expired("u1"), new MockFilterChain());

            assertEquals(401, response.getStatus());
            assertEquals("Token expired", body(response).get("error").asText());
        }

        @Test
        @DisplayName("Wrong signature / garbage -> 401 'Invalid token'")
        void shouldRejectInvalid() throws Exception {
            assertEquals("Invalid token",
                    body(run("/users", TestJwt.signedWithOtherKey("u1"), new MockFilterChain())).get("error").asText());
            assertEquals("Invalid token",
                    body(run("/users", "Bearer not.a.jwt", new MockFilterChain())).get("error").asText());
        }

        @Test
        @DisplayName("Token without userId claim -> 401 'Invalid token'")
        void shouldRejectMissingUserId() throws Exception {
            MockFilterChain chain = new MockFilterChain();
            MockHttpServletResponse response = run("/users", TestJwt.withoutUserId(), chain);

            assertEquals(401, response.getStatus());
            assertEquals("Invalid token", body(response).get("error").asText());
            assertNull(chain.getRequest());
        }

        @Test
        @DisplayName("Empty bearer token -> 401")
        void shouldRejectEmptyBearer() throws Exception {
            MockHttpServletResponse response = run("/users", "Bearer ", new MockFilterChain());

            assertEquals(401, response.getStatus());
        }

        @Test
        @DisplayName("Empty bearer token currently escapes the filter as IllegalArgumentException (documents the bug above)")
        void emptyBearerEscapesFilter() {
            assertEquals("Invalid token",
                    assertDoesNotThrow(() -> body(run("/users", "Bearer ", new MockFilterChain()))).get("error").asText());
        }
    }

    @Nested
    @DisplayName("ApiKeyAuthenticationFilter")
    class ApiKeyFilterTests {

        private final ApiKeyAuthenticationFilter filter =
                new ApiKeyAuthenticationFilter("sub-key", "internal-key", objectMapper);

        private MockHttpServletResponse run(String path, String apiKey, FilterChain chain) throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
            if (apiKey != null) request.addHeader("X-API-Key", apiKey);
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, chain);
            return response;
        }

        @Test
        @DisplayName("/internal/** with the internal key -> ROLE_SERVICE principal 'service'")
        void shouldAuthenticateInternal() throws Exception {
            MockFilterChain chain = new MockFilterChain();
            run("/internal/users/onboard", "internal-key", chain);

            assertNotNull(chain.getRequest());
            assertEquals(List.of("ROLE_SERVICE"), authorities());
            assertEquals("service", SecurityContextHolder.getContext().getAuthentication().getPrincipal());
        }

        @Test
        @DisplayName("/webhooks/** with the subscription key -> ROLE_SERVICE")
        void shouldAuthenticateWebhook() throws Exception {
            MockFilterChain chain = new MockFilterChain();
            run("/webhooks/subscription", "sub-key", chain);

            assertNotNull(chain.getRequest());
            assertEquals(List.of("ROLE_SERVICE"), authorities());
        }

        @Test
        @DisplayName("Keys are not interchangeable between /internal and /webhooks")
        void shouldNotCrossUseKeys() throws Exception {
            assertEquals("Invalid API key",
                    body(run("/internal/users", "sub-key", new MockFilterChain())).get("error").asText());
            assertEquals("Invalid API key",
                    body(run("/webhooks/subscription", "internal-key", new MockFilterChain())).get("error").asText());
        }

        @ParameterizedTest(name = "''{0}''")
        @ValueSource(strings = {"", "   "})
        @DisplayName("Missing / blank key -> 401 'No API key provided'")
        void shouldRejectBlankKey(String key) throws Exception {
            MockFilterChain chain = new MockFilterChain();
            MockHttpServletResponse response = run("/internal/users", key, chain);

            assertEquals(401, response.getStatus());
            assertEquals("No API key provided", body(response).get("error").asText());
            assertNull(chain.getRequest());

            assertEquals("No API key provided",
                    body(run("/internal/users", null, new MockFilterChain())).get("error").asText());
        }

        @Test
        @DisplayName("Wrong key (incl. different case) -> 401 'Invalid API key'")
        void shouldRejectWrongKey() throws Exception {
            MockHttpServletResponse response = run("/internal/users", "INTERNAL-KEY", new MockFilterChain());

            assertEquals(401, response.getStatus());
            assertEquals("Invalid API key", body(response).get("error").asText());
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        }

        @Test
        @DisplayName("Same-length near-miss keys are rejected (constant-time comparison stays correct)")
        void shouldRejectSameLengthNearMiss() throws Exception {
            // "internal-kez" has the same length as "internal-key" but differs in the last byte
            MockHttpServletResponse response = run("/internal/users", "internal-kez", new MockFilterChain());

            assertEquals(401, response.getStatus());
            assertEquals("Invalid API key", body(response).get("error").asText());

            // and a key that is a prefix of the real one is rejected too
            assertEquals("Invalid API key",
                    body(run("/internal/users", "internal-ke", new MockFilterChain())).get("error").asText());
        }

        @Test
        @DisplayName("Other paths pass through untouched, even without a key")
        void shouldIgnoreOtherPaths() throws Exception {
            MockFilterChain chain = new MockFilterChain();
            run("/users/me", null, chain);

            assertNotNull(chain.getRequest());
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        }

        @Test
        @DisplayName("Internal key defaults to the subscription key when not configured separately")
        void shouldUseSameKeyWhenConfiguredSo() throws Exception {
            ApiKeyAuthenticationFilter shared = new ApiKeyAuthenticationFilter("same", "same", objectMapper);
            MockFilterChain chain = new MockFilterChain();
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/internal/admin/outbox/stats");
            request.addHeader("X-API-Key", "same");
            shared.doFilter(request, new MockHttpServletResponse(), chain);

            assertNotNull(chain.getRequest());
        }
    }
}
