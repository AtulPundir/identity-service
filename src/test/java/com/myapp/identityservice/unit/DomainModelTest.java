package com.myapp.identityservice.unit;

import com.myapp.identityservice.domain.*;
import com.myapp.identityservice.domain.ContextInvitation.ContextInvitationStatus;
import com.myapp.identityservice.domain.ContextInvitation.ContextType;
import com.myapp.identityservice.domain.OutboundEvent.EventStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class DomainModelTest {

    @Nested
    @DisplayName("User")
    class UserTests {

        @ParameterizedTest(name = "''{0}'' -> {1}")
        @CsvSource(delimiter = '|', value = {
                "+919876543210     | +919876543210",
                "919876543210      | +919876543210",
                "+91 98765-43210   | +919876543210",
                "(+91) 98765 43210 | +919876543210"
        })
        @DisplayName("setPhone normalises to + prefixed digits")
        void shouldNormalisePhone(String raw, String expected) {
            User u = new User();
            u.setPhone(raw);
            assertEquals(expected, u.getPhone());
        }

        @Test
        @DisplayName("setPhone stores null for null/blank")
        void shouldStoreNullForBlank() {
            User u = new User();
            u.setPhone(null);
            assertNull(u.getPhone());
            u.setPhone("   ");
            assertNull(u.getPhone());
        }

        @Test
        @DisplayName("Defaults: ACTIVE, unverified, limit 50; lifecycle callbacks set timestamps")
        void shouldHaveDefaultsAndTimestamps() {
            User u = new User();
            assertEquals(UserStatus.ACTIVE, u.getStatus());
            assertFalse(u.isVerified());
            assertEquals(50, u.getDefaultMonthlyTaskLimit());
            assertTrue(u.getMonthlyUsage().isEmpty());
            assertTrue(u.getGroupMemberships().isEmpty());

            ReflectionTestUtils.invokeMethod(u, "onCreate");
            assertNotNull(u.getCreatedAt());
            assertEquals(u.getCreatedAt(), u.getUpdatedAt());
            Instant created = u.getCreatedAt();
            u.setUpdatedAt(Instant.EPOCH);
            ReflectionTestUtils.invokeMethod(u, "onUpdate");
            assertTrue(u.getUpdatedAt().isAfter(Instant.EPOCH));
            assertEquals(created, u.getCreatedAt());
        }
    }

    @Nested
    @DisplayName("Invitation (group)")
    class InvitationTests {

        @Test
        @DisplayName("onCreate defaults expiry to 30 days and keeps an explicit expiry")
        void shouldDefaultExpiry() {
            Invitation i = new Invitation();
            ReflectionTestUtils.invokeMethod(i, "onCreate");
            long days = Duration.between(i.getCreatedAt(), i.getExpiresAt()).toDays();
            assertEquals(30, days);

            Invitation explicit = new Invitation();
            Instant exp = Instant.now().plusSeconds(10);
            explicit.setExpiresAt(exp);
            ReflectionTestUtils.invokeMethod(explicit, "onCreate");
            assertEquals(exp, explicit.getExpiresAt());
        }

        @Test
        @DisplayName("canBeResolved only when PENDING and not expired")
        void shouldResolveOnlyPendingUnexpired() {
            Invitation i = new Invitation();
            i.setExpiresAt(Instant.now().plusSeconds(60));
            assertTrue(i.canBeResolved());
            i.setExpiresAt(Instant.now().minusSeconds(1));
            assertTrue(i.isExpired());
            assertFalse(i.canBeResolved());
            i.setExpiresAt(Instant.now().plusSeconds(60));
            i.setStatus(InvitationStatus.ACCEPTED);
            assertFalse(i.canBeResolved());
        }

        @Test
        @DisplayName("accept / expire set status, resolvedUserId and resolvedAt")
        void shouldTransition() {
            Invitation i = new Invitation();
            i.accept("u1");
            assertEquals(InvitationStatus.ACCEPTED, i.getStatus());
            assertEquals("u1", i.getResolvedUserId());
            assertNotNull(i.getResolvedAt());

            Invitation j = new Invitation();
            j.expire();
            assertEquals(InvitationStatus.EXPIRED, j.getStatus());
            assertNotNull(j.getResolvedAt());
            assertNull(j.getResolvedUserId());
        }
    }

    @Nested
    @DisplayName("ContextInvitation")
    class ContextInvitationTests {

        @ParameterizedTest(name = "{0}")
        @EnumSource(ContextInvitationStatus.class)
        @DisplayName("canBeResolved only for PENDING / PENDING_USER_ACTION")
        void shouldResolveOnlyOpenStatuses(ContextInvitationStatus status) {
            ContextInvitation ci = new ContextInvitation();
            ci.setStatus(status);
            ci.setExpiresAt(Instant.now().plusSeconds(60));
            boolean open = status == ContextInvitationStatus.PENDING || status == ContextInvitationStatus.PENDING_USER_ACTION;
            assertEquals(open, ci.canBeResolved());
        }

        @Test
        @DisplayName("Expired or null expiry handling")
        void shouldHandleExpiry() {
            ContextInvitation ci = new ContextInvitation();
            assertFalse(ci.isExpired(), "null expiry is never expired");
            assertTrue(ci.canBeResolved());
            ci.setExpiresAt(Instant.now().minusSeconds(1));
            assertTrue(ci.isExpired());
            assertFalse(ci.canBeResolved());
        }

        @Test
        @DisplayName("State transitions; markPendingUserAction does not resolve")
        void shouldTransition() {
            ContextInvitation ci = new ContextInvitation();
            assertEquals("MEMBER", ci.getContextRole());
            ci.markPendingUserAction();
            assertEquals(ContextInvitationStatus.PENDING_USER_ACTION, ci.getStatus());
            assertNull(ci.getResolvedAt());
            ci.accept();
            assertEquals(ContextInvitationStatus.ACCEPTED, ci.getStatus());
            assertNotNull(ci.getResolvedAt());
            ci.reject();
            assertEquals(ContextInvitationStatus.REJECTED, ci.getStatus());
            ci.cancel();
            assertEquals(ContextInvitationStatus.CANCELLED, ci.getStatus());
            ci.expire();
            assertEquals(ContextInvitationStatus.EXPIRED, ci.getStatus());
        }

        @Test
        @DisplayName("AcceptancePolicy: TRIP/COLLABORATION auto-accept, EXPENSE_GROUP/AGREEMENT need confirmation")
        void shouldMapAcceptancePolicy() {
            assertEquals(AcceptancePolicy.AUTO_ACCEPT, AcceptancePolicy.forContextType(ContextType.TRIP));
            assertEquals(AcceptancePolicy.AUTO_ACCEPT, AcceptancePolicy.forContextType(ContextType.COLLABORATION));
            assertEquals(AcceptancePolicy.REQUIRE_USER_CONFIRMATION, AcceptancePolicy.forContextType(ContextType.EXPENSE_GROUP));
            assertEquals(AcceptancePolicy.REQUIRE_USER_CONFIRMATION, AcceptancePolicy.forContextType(ContextType.AGREEMENT));
        }
    }

    @Nested
    @DisplayName("OutboundEvent")
    class OutboundEventTests {

        @Test
        @DisplayName("markFailed applies exponential backoff 60s,120s,240s,480s then PERMANENTLY_FAILED at 5")
        void shouldBackoffThenFailPermanently() {
            OutboundEvent e = new OutboundEvent();
            long[] expected = {60, 120, 240, 480};
            for (int i = 0; i < 4; i++) {
                Instant before = Instant.now();
                e.markFailed("err" + i);
                assertEquals(EventStatus.FAILED, e.getStatus());
                assertEquals(i + 1, e.getRetryCount());
                assertEquals("err" + i, e.getLastError());
                long delay = Duration.between(before, e.getNextRetryAt()).getSeconds();
                assertTrue(delay >= expected[i] - 1 && delay <= expected[i], "retry " + i + " delay " + delay);
            }
            e.markFailed("final");
            assertEquals(EventStatus.PERMANENTLY_FAILED, e.getStatus());
            assertEquals(5, e.getRetryCount());
        }

        @Test
        @DisplayName("Backoff is capped at one hour")
        void shouldCapBackoff() {
            OutboundEvent e = new OutboundEvent();
            e.setMaxRetries(20);
            for (int i = 0; i < 10; i++) e.markFailed("x");
            long delay = Duration.between(Instant.now(), e.getNextRetryAt()).getSeconds();
            assertTrue(delay <= 3600 && delay >= 3598, "delay " + delay);
        }

        @Test
        @DisplayName("resetForRetry clears error/counter; markDelivered sets DELIVERED; onCreate defaults nextRetryAt")
        void shouldResetAndDeliver() {
            OutboundEvent e = new OutboundEvent();
            ReflectionTestUtils.invokeMethod(e, "onCreate");
            assertNotNull(e.getNextRetryAt());
            assertEquals(e.getCreatedAt(), e.getUpdatedAt());
            e.setMaxRetries(1);
            e.markFailed("boom");
            assertEquals(EventStatus.PERMANENTLY_FAILED, e.getStatus());
            e.resetForRetry();
            assertEquals(EventStatus.PENDING, e.getStatus());
            assertEquals(0, e.getRetryCount());
            assertNull(e.getLastError());
            e.markDelivered();
            assertEquals(EventStatus.DELIVERED, e.getStatus());
        }
    }

    @Nested
    @DisplayName("UserMonthlyUsage")
    class UsageTests {

        @ParameterizedTest(name = "limit={0}, utilised={1} -> remaining {2}, unlimited {3}")
        @CsvSource({"100,40,60,false", "100,100,0,false", "100,150,0,false", "-1,999,-1,true", "0,0,0,false"})
        @DisplayName("getRemaining / isUnlimited")
        void shouldComputeRemaining(int limit, int utilised, int remaining, boolean unlimited) {
            UserMonthlyUsage u = new UserMonthlyUsage();
            u.setMonthlyLimit(limit);
            u.setUtilised(utilised);
            assertEquals(remaining, u.getRemaining());
            assertEquals(unlimited, u.isUnlimited());
        }
    }

    @Nested
    @DisplayName("UserGroup / ContactAlias lifecycle")
    class LifecycleTests {

        @Test
        @DisplayName("onCreate/onUpdate timestamps and defaults")
        void shouldSetTimestamps() {
            UserGroup g = new UserGroup();
            assertTrue(g.isActive());
            assertTrue(g.getChildGroups().isEmpty());
            ReflectionTestUtils.invokeMethod(g, "onCreate");
            assertNotNull(g.getCreatedAt());

            ContactAlias a = new ContactAlias();
            ReflectionTestUtils.invokeMethod(a, "onCreate");
            assertNotNull(a.getCreatedAt());
            assertEquals(a.getCreatedAt(), a.getUpdatedAt());

            UserGroupMembership m = new UserGroupMembership();
            ReflectionTestUtils.invokeMethod(m, "onCreate");
            assertNotNull(m.getCreatedAt());
        }
    }
}
