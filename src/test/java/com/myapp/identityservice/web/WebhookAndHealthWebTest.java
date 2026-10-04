package com.myapp.identityservice.web;

import com.myapp.identityservice.controller.HealthController;
import com.myapp.identityservice.controller.WebhookController;
import com.myapp.identityservice.domain.User;
import com.myapp.identityservice.exception.NotFoundException;
import com.myapp.identityservice.service.UsageService;
import com.myapp.identityservice.service.UserService;
import com.myapp.identityservice.support.TestJwt;
import com.myapp.identityservice.support.WebMvcSecurityTestConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;

import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = {WebhookController.class, HealthController.class})
@Import(WebMvcSecurityTestConfig.class)
@ActiveProfiles("test")
class WebhookAndHealthWebTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private UserService userService;
    @MockBean
    private UsageService usageService;
    @MockBean
    private DataSource dataSource;
    @MockBean
    private StringRedisTemplate redisTemplate;

    private static MockHttpServletRequestBuilder webhook(String body) {
        return post("/webhooks/subscription").header("X-API-Key", TestJwt.SUBSCRIPTION_API_KEY)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static User user(String id) {
        User u = new User();
        u.setId(id);
        return u;
    }

    @Test
    @DisplayName("Webhook requires the subscription API key (internal key and JWT rejected)")
    void webhookAuth() throws Exception {
        String body = "{\"eventType\":\"SUBSCRIPTION_CANCELLED\",\"authUserId\":\"a\"}";
        mockMvc.perform(post("/webhooks/subscription").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error", is("No API key provided")));
        mockMvc.perform(post("/webhooks/subscription").header("X-API-Key", TestJwt.INTERNAL_API_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error", is("Invalid API key")));
        mockMvc.perform(post("/webhooks/subscription").header("Authorization", TestJwt.admin("a"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(userService, usageService);
    }

    @Test
    @DisplayName("SUBSCRIPTION_ACTIVATED updates plan, user limit and current month limit")
    void activated() throws Exception {
        when(userService.findByAuthUserId("auth-1")).thenReturn(user("u1"));

        mockMvc.perform(webhook("{\"eventType\":\"SUBSCRIPTION_ACTIVATED\",\"authUserId\":\"auth-1\",\"planId\":\"PRO\",\"monthlyLimit\":500}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.message", is("Subscription activated successfully")))
                .andExpect(jsonPath("$.userId", is("u1")))
                .andExpect(jsonPath("$.planId", is("PRO")))
                .andExpect(jsonPath("$.monthlyLimit", is(500)));

        verify(userService).updateSubscription("auth-1", "PRO", 500);
        verify(usageService).updateMonthlyLimit("u1", 500);
    }

    @Test
    @DisplayName("SUBSCRIPTION_UPDATED to unlimited (-1)")
    void updatedUnlimited() throws Exception {
        when(userService.findByAuthUserId("auth-1")).thenReturn(user("u1"));

        mockMvc.perform(webhook("{\"eventType\":\"SUBSCRIPTION_UPDATED\",\"authUserId\":\"auth-1\",\"planId\":\"MAX\",\"monthlyLimit\":-1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message", is("Subscription updated successfully")))
                .andExpect(jsonPath("$.monthlyLimit", is(-1)));
        verify(usageService).updateMonthlyLimit("u1", -1);
    }

    @Test
    @DisplayName("Activation/update without planId or monthlyLimit -> 400")
    void missingPlanData() throws Exception {
        mockMvc.perform(webhook("{\"eventType\":\"SUBSCRIPTION_ACTIVATED\",\"authUserId\":\"a\",\"monthlyLimit\":5}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("planId and monthlyLimit are required for subscription activation/update")));
        mockMvc.perform(webhook("{\"eventType\":\"SUBSCRIPTION_UPDATED\",\"authUserId\":\"a\",\"planId\":\"P\"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(userService, usageService);
    }

    @Test
    @DisplayName("SUBSCRIPTION_CANCELLED reverts to the FREE tier (50)")
    void cancelled() throws Exception {
        when(userService.findByAuthUserId("auth-1")).thenReturn(user("u1"));

        mockMvc.perform(webhook("{\"eventType\":\"SUBSCRIPTION_CANCELLED\",\"authUserId\":\"auth-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message", is("Subscription cancelled successfully")))
                .andExpect(jsonPath("$.planId", is("FREE")))
                .andExpect(jsonPath("$.monthlyLimit", is(50)));
        verify(userService).updateSubscription("auth-1", null, 50);
        verify(usageService).updateMonthlyLimit("u1", 50);
    }

    @Test
    @DisplayName("Unknown auth user -> 404 from updateSubscription")
    void unknownUser() throws Exception {
        doThrow(NotFoundException.userWithAuthId("ghost")).when(userService).updateSubscription(eq("ghost"), any(), anyInt());

        mockMvc.perform(webhook("{\"eventType\":\"SUBSCRIPTION_CANCELLED\",\"authUserId\":\"ghost\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("User not found with authUserId: ghost")));
        verifyNoInteractions(usageService);
    }

    @Test
    @DisplayName("If the user cannot be re-read, the response echoes authUserId and the usage limit is untouched")
    void userNotReloaded() throws Exception {
        when(userService.findByAuthUserId("auth-1")).thenReturn(null);

        mockMvc.perform(webhook("{\"eventType\":\"SUBSCRIPTION_ACTIVATED\",\"authUserId\":\"auth-1\",\"planId\":\"PRO\",\"monthlyLimit\":5}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId", is("auth-1")));
        verifyNoInteractions(usageService);
    }

    @Test
    @DisplayName("Validation: missing eventType/authUserId -> 400")
    void validation() throws Exception {
        mockMvc.perform(webhook("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("eventType")))
                .andExpect(jsonPath("$.error", containsString("authUserId")));
    }

    @Test
    @DisplayName("GET /health is public (no token, no key) and reports dependency status")
    void healthIsPublic() throws Exception {
        Connection conn = mock(Connection.class);
        when(dataSource.getConnection()).thenReturn(conn);
        when(conn.createStatement()).thenReturn(mock(Statement.class));
        RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
        when(redisTemplate.getConnectionFactory()).thenReturn(factory);
        when(factory.getConnection()).thenReturn(mock(RedisConnection.class));

        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.services.database", is("connected")))
                .andExpect(jsonPath("$.services.redis", is("connected")));
    }

    @Test
    @DisplayName("GET /health returns 503 when a dependency is down")
    void healthUnhealthy() throws Exception {
        when(dataSource.getConnection()).thenThrow(new java.sql.SQLException("down"));
        when(redisTemplate.getConnectionFactory()).thenReturn(null);

        mockMvc.perform(get("/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.success", is(false)))
                .andExpect(jsonPath("$.services.database", is("disconnected")))
                .andExpect(jsonPath("$.services.redis", is("disconnected")));
    }
}
