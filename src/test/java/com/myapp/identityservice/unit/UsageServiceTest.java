package com.myapp.identityservice.unit;

import com.myapp.identityservice.domain.User;
import com.myapp.identityservice.domain.UserMonthlyUsage;
import com.myapp.identityservice.domain.UserStatus;
import com.myapp.identityservice.dto.response.UsageCheckResponse;
import com.myapp.identityservice.dto.response.UsageConsumeResponse;
import com.myapp.identityservice.dto.response.UsageResponse;
import com.myapp.identityservice.exception.BadRequestException;
import com.myapp.identityservice.exception.NotFoundException;
import com.myapp.identityservice.exception.UsageLimitExceededException;
import com.myapp.identityservice.repository.UserMonthlyUsageRepository;
import com.myapp.identityservice.repository.UserRepository;
import com.myapp.identityservice.service.UsageService;
import com.myapp.identityservice.util.CuidGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UsageServiceTest {

    @Mock
    private UserRepository userRepository;

    @Mock
    private UserMonthlyUsageRepository usageRepository;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    @Mock
    private CuidGenerator cuidGenerator;

    private UsageService usageService;

    private User testUser;
    private UserMonthlyUsage testUsage;

    @BeforeEach
    void setUp() {
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        usageService = new UsageService(userRepository, usageRepository, redisTemplate, cuidGenerator);

        testUser = new User();
        testUser.setId("test-user-id");
        testUser.setAuthUserId("test-user-id");
        testUser.setName("Test User");
        testUser.setEmail("test@example.com");
        testUser.setPhone("+1234567890");
        testUser.setStatus(UserStatus.ACTIVE);
        testUser.setDefaultMonthlyTaskLimit(100);
        testUser.setCreatedAt(Instant.now());
        testUser.setUpdatedAt(Instant.now());

        LocalDate now = LocalDate.now();
        testUsage = new UserMonthlyUsage();
        testUsage.setId("test-usage-id");
        testUsage.setUser(testUser);
        testUsage.setYear(now.getYear());
        testUsage.setMonth(now.getMonthValue());
        testUsage.setMonthlyLimit(100);
        testUsage.setUtilised(50);
        testUsage.setCreatedAt(Instant.now());
        testUsage.setUpdatedAt(Instant.now());
    }

    @Nested
    @DisplayName("Check Usage Tests")
    class CheckUsageTests {

        @Test
        @DisplayName("Should return allowed when within limit")
        void shouldReturnAllowedWhenWithinLimit() {
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonth(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));

            UsageCheckResponse result = usageService.checkUsage("test-user-id", 25);

            assertTrue(result.isAllowed());
            assertEquals(100, result.getMonthlyLimit());
            assertEquals(50, result.getUtilised());
            assertEquals(50, result.getRemaining());
            assertFalse(result.isUnlimited());
        }

        @Test
        @DisplayName("Should return not allowed when exceeds limit")
        void shouldReturnNotAllowedWhenExceedsLimit() {
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonth(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));

            UsageCheckResponse result = usageService.checkUsage("test-user-id", 60);

            assertFalse(result.isAllowed());
            assertEquals(50, result.getRemaining());
        }

        @Test
        @DisplayName("Should return allowed for unlimited plan")
        void shouldReturnAllowedForUnlimitedPlan() {
            testUsage.setMonthlyLimit(-1);

            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonth(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));

            UsageCheckResponse result = usageService.checkUsage("test-user-id", 1000);

            assertTrue(result.isAllowed());
            assertTrue(result.isUnlimited());
            assertEquals(-1, result.getRemaining());
        }

        @Test
        @DisplayName("Should throw exception for invalid amount")
        void shouldThrowExceptionForInvalidAmount() {
            assertThrows(BadRequestException.class, () -> usageService.checkUsage("test-user-id", 0));
            assertThrows(BadRequestException.class, () -> usageService.checkUsage("test-user-id", -1));
        }

        @Test
        @DisplayName("Should throw exception when user not found")
        void shouldThrowExceptionWhenUserNotFound() {
            when(userRepository.findById("non-existent")).thenReturn(Optional.empty());

            assertThrows(NotFoundException.class, () -> usageService.checkUsage("non-existent", 10));
        }
    }

    @Nested
    @DisplayName("Consume Usage Tests")
    class ConsumeUsageTests {

        @Test
        @DisplayName("Should consume usage successfully")
        void shouldConsumeUsageSuccessfully() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
            when(valueOperations.get(anyString())).thenReturn(null);
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonthWithLock(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));
            when(usageRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UsageConsumeResponse result = usageService.consumeUsage("test-user-id", 10, null);

            assertTrue(result.isSuccess());
            assertEquals(100, result.getMonthlyLimit());
            assertEquals(60, result.getUtilised());
            assertEquals(40, result.getRemaining());
        }

        @Test
        @DisplayName("Should throw exception when limit exceeded")
        void shouldThrowExceptionWhenLimitExceeded() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
            when(valueOperations.get(anyString())).thenReturn(null);
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonthWithLock(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));

            assertThrows(UsageLimitExceededException.class,
                    () -> usageService.consumeUsage("test-user-id", 60, null));
        }

        @Test
        @DisplayName("Should throw exception when lock not acquired")
        void shouldThrowExceptionWhenLockNotAcquired() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(false);

            assertThrows(BadRequestException.class,
                    () -> usageService.consumeUsage("test-user-id", 10, null));
        }

        @Test
        @DisplayName("Should allow unlimited usage")
        void shouldAllowUnlimitedUsage() {
            testUsage.setMonthlyLimit(-1);

            when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
            when(valueOperations.get(anyString())).thenReturn(null);
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonthWithLock(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));
            when(usageRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UsageConsumeResponse result = usageService.consumeUsage("test-user-id", 1000, null);

            assertTrue(result.isSuccess());
            assertTrue(result.isUnlimited());
            assertEquals(-1, result.getRemaining());
        }
    }

    @Nested
    @DisplayName("Get Monthly Usage Tests")
    class GetMonthlyUsageTests {

        @Test
        @DisplayName("Should get current month usage")
        void shouldGetCurrentMonthUsage() {
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonth(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));

            UsageResponse result = usageService.getCurrentMonthUsage("test-user-id");

            assertNotNull(result);
            assertEquals(100, result.getMonthlyLimit());
            assertEquals(50, result.getUtilised());
        }

        @Test
        @DisplayName("Should return default usage when no record exists")
        void shouldReturnDefaultUsageWhenNoRecordExists() {
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonth(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.empty());

            UsageResponse result = usageService.getCurrentMonthUsage("test-user-id");

            assertNotNull(result);
            assertEquals(100, result.getMonthlyLimit());
            assertEquals(0, result.getUtilised());
        }

        @Test
        @DisplayName("Should throw exception for invalid month")
        void shouldThrowExceptionForInvalidMonth() {
            assertThrows(BadRequestException.class,
                    () -> usageService.getMonthlyUsage("test-user-id", 2024, 0));
            assertThrows(BadRequestException.class,
                    () -> usageService.getMonthlyUsage("test-user-id", 2024, 13));
        }
    }

    @Nested
    @DisplayName("Check Usage - extra branches")
    class CheckUsageExtraTests {

        @Test
        @DisplayName("Creates a usage record from the user's default limit when none exists for the month")
        void shouldCreateUsageRecordWhenMissing() {
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonth(anyString(), anyInt(), anyInt())).thenReturn(Optional.empty());
            when(cuidGenerator.generate()).thenReturn("new-usage");
            when(usageRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UsageCheckResponse result = usageService.checkUsage("test-user-id", 100);

            assertTrue(result.isAllowed());
            assertEquals(100, result.getRemaining());
            ArgumentCaptor<UserMonthlyUsage> captor = ArgumentCaptor.forClass(UserMonthlyUsage.class);
            verify(usageRepository).save(captor.capture());
            UserMonthlyUsage created = captor.getValue();
            assertEquals("new-usage", created.getId());
            assertSame(testUser, created.getUser());
            assertEquals(LocalDate.now().getYear(), created.getYear());
            assertEquals(LocalDate.now().getMonthValue(), created.getMonth());
            assertEquals(100, created.getMonthlyLimit());
            assertEquals(0, created.getUtilised());
        }

        @Test
        @DisplayName("Exactly the remaining amount is allowed; one more is not")
        void shouldHandleBoundary() {
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonth(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));

            assertTrue(usageService.checkUsage("test-user-id", 50).isAllowed());
            assertFalse(usageService.checkUsage("test-user-id", 51).isAllowed());
        }

        @Test
        @DisplayName("Over-utilised month reports remaining 0 and not allowed")
        void shouldClampRemainingAtZero() {
            testUsage.setUtilised(150);
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonth(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));

            UsageCheckResponse result = usageService.checkUsage("test-user-id", 1);

            assertFalse(result.isAllowed());
            assertEquals(0, result.getRemaining());
        }

        @Test
        @DisplayName("Zero limit (unverified placeholder) never allows usage")
        void shouldRejectWithZeroLimit() {
            testUsage.setMonthlyLimit(0);
            testUsage.setUtilised(0);
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonth(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));

            assertFalse(usageService.checkUsage("test-user-id", 1).isAllowed());
        }
    }

    @Nested
    @DisplayName("Consume Usage - extra branches")
    class ConsumeUsageExtraTests {

        private ArgumentCaptor<String> lockValue;

        private void acquireLock() {
            lockValue = ArgumentCaptor.forClass(String.class);
            when(valueOperations.setIfAbsent(anyString(), lockValue.capture(), any(Duration.class))).thenReturn(true);
        }

        @Test
        @DisplayName("Rejects non-positive amounts before touching Redis")
        void shouldRejectNonPositiveAmount() {
            assertThrows(BadRequestException.class, () -> usageService.consumeUsage("u", 0, "k"));
            assertThrows(BadRequestException.class, () -> usageService.consumeUsage("u", -5, null));
            verifyNoInteractions(valueOperations);
        }

        @Test
        @DisplayName("Returns the cached response for a repeated idempotency key without consuming again")
        void shouldReturnCachedResult() {
            when(valueOperations.get("idempotency:key-1")).thenReturn("100|60|40|false");

            UsageConsumeResponse result = usageService.consumeUsage("test-user-id", 10, "key-1");

            assertTrue(result.isSuccess());
            assertEquals(100, result.getMonthlyLimit());
            assertEquals(60, result.getUtilised());
            assertEquals(40, result.getRemaining());
            assertFalse(result.isUnlimited());
            verify(valueOperations, never()).setIfAbsent(anyString(), anyString(), any(Duration.class));
            verifyNoInteractions(userRepository, usageRepository);
        }

        @Test
        @DisplayName("Caches the result for 24h under the idempotency key on first consumption")
        void shouldCacheResultForIdempotencyKey() {
            acquireLock();
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonthWithLock(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));
            when(usageRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            usageService.consumeUsage("test-user-id", 10, "key-1");

            verify(valueOperations).set("idempotency:key-1", "100|60|40|false", 86400L, TimeUnit.SECONDS);
        }

        @Test
        @DisplayName("Uses a per-user, per-month lock key and releases the lock it owns")
        void shouldReleaseOwnedLock() {
            acquireLock();
            LocalDate now = LocalDate.now();
            String lockKey = "usage_lock:test-user-id:" + now.getYear() + ":" + now.getMonthValue();
            when(valueOperations.get(lockKey)).thenAnswer(inv -> lockValue.getValue());
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonthWithLock(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));
            when(usageRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            usageService.consumeUsage("test-user-id", 10, null);

            verify(valueOperations).setIfAbsent(eq(lockKey), anyString(), eq(Duration.ofMillis(5000)));
            verify(redisTemplate).delete(lockKey);
        }

        @Test
        @DisplayName("Does not delete a lock that has been taken over by someone else")
        void shouldNotReleaseForeignLock() {
            acquireLock();
            when(valueOperations.get(startsWith("usage_lock:"))).thenReturn("someone-else");
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonthWithLock(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));
            when(usageRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            usageService.consumeUsage("test-user-id", 10, null);

            verify(redisTemplate, never()).delete(anyString());
        }

        @Test
        @DisplayName("Releases the lock even when the user does not exist")
        void shouldReleaseLockOnNotFound() {
            acquireLock();
            when(valueOperations.get(startsWith("usage_lock:"))).thenAnswer(inv -> lockValue.getValue());
            when(userRepository.findById("ghost")).thenReturn(Optional.empty());

            assertThrows(NotFoundException.class, () -> usageService.consumeUsage("ghost", 1, null));
            verify(redisTemplate).delete(startsWith("usage_lock:ghost:"));
        }

        @Test
        @DisplayName("Releases the lock and does not save/cache when the limit is exceeded")
        void shouldReleaseLockOnLimitExceeded() {
            acquireLock();
            lenient().when(valueOperations.get(startsWith("usage_lock:"))).thenAnswer(inv -> lockValue.getValue());
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonthWithLock(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));

            UsageLimitExceededException ex = assertThrows(UsageLimitExceededException.class,
                    () -> usageService.consumeUsage("test-user-id", 51, "key-x"));

            assertEquals(100, ex.getMonthlyLimit());
            assertEquals(50, ex.getUtilised());
            assertEquals(51, ex.getRequested());
            assertEquals(50, ex.getRemaining());
            verify(usageRepository, never()).save(any());
            verify(valueOperations, never()).set(anyString(), anyString(), anyLong(), any(TimeUnit.class));
            verify(redisTemplate).delete(startsWith("usage_lock:"));
        }

        @Test
        @DisplayName("Consuming exactly the remaining amount succeeds with remaining 0")
        void shouldConsumeExactRemaining() {
            acquireLock();
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonthWithLock(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));
            when(usageRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UsageConsumeResponse result = usageService.consumeUsage("test-user-id", 50, null);

            assertEquals(100, result.getUtilised());
            assertEquals(0, result.getRemaining());
        }

        @Test
        @DisplayName("Creates the month's usage record if missing before consuming")
        void shouldCreateRecordWhenMissing() {
            acquireLock();
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonthWithLock(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.empty());
            when(cuidGenerator.generate()).thenReturn("new-usage");
            when(usageRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            UsageConsumeResponse result = usageService.consumeUsage("test-user-id", 5, null);

            assertEquals(5, result.getUtilised());
            assertEquals(95, result.getRemaining());
            verify(usageRepository, times(2)).save(any());
        }

        @Test
        @DisplayName("Null result from setIfAbsent is treated as lock not acquired")
        void shouldTreatNullLockAsNotAcquired() {
            when(valueOperations.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(null);

            BadRequestException ex = assertThrows(BadRequestException.class,
                    () -> usageService.consumeUsage("test-user-id", 1, null));
            assertEquals("Another operation in progress, please retry", ex.getMessage());
            verifyNoInteractions(userRepository);
        }

        @Test
        @DisplayName("Unlimited cached response round-trips through the cache format")
        void shouldParseUnlimitedCachedResponse() {
            when(valueOperations.get("idempotency:k")).thenReturn("-1|1000|-1|true");

            UsageConsumeResponse result = usageService.consumeUsage("test-user-id", 1, "k");

            assertTrue(result.isUnlimited());
            assertEquals(-1, result.getRemaining());
            assertEquals(1000, result.getUtilised());
        }

        @Test
        @Disabled("BUG: UsageService idempotency cache key is 'idempotency:{key}' without the userId, so a key "
                + "reused by another user returns the first user's numbers and silently skips consumption")
        @DisplayName("Idempotency keys should be scoped per user")
        void idempotencyKeyShouldBeScopedPerUser() {
            lenient().when(valueOperations.get("idempotency:shared-key")).thenReturn("100|60|40|false");
            acquireLock();
            lenient().when(userRepository.findById("other-user")).thenReturn(Optional.of(testUser));
            lenient().when(usageRepository.findByUserIdAndYearAndMonthWithLock(anyString(), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));
            lenient().when(usageRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

            usageService.consumeUsage("other-user", 10, "shared-key");

            verify(usageRepository).save(any());
        }
    }

    @Nested
    @DisplayName("Usage Queries - extra branches")
    class UsageQueryTests {

        @Test
        @DisplayName("getCurrentMonthUsage throws NotFound for unknown user")
        void currentMonthUnknownUser() {
            when(userRepository.findById("ghost")).thenReturn(Optional.empty());

            assertThrows(NotFoundException.class, () -> usageService.getCurrentMonthUsage("ghost"));
        }

        @Test
        @DisplayName("Default usage for an unlimited user reports remaining -1")
        void defaultUsageUnlimited() {
            testUser.setDefaultMonthlyTaskLimit(-1);
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonth(anyString(), anyInt(), anyInt())).thenReturn(Optional.empty());

            UsageResponse result = usageService.getCurrentMonthUsage("test-user-id");

            assertTrue(result.isUnlimited());
            assertEquals(-1, result.getRemaining());
            assertNull(result.getId());
            assertEquals("test-user-id", result.getUserId());
        }

        @Test
        @DisplayName("getMonthlyUsage returns the stored record for valid month boundaries 1 and 12")
        void monthlyUsageBoundaries() {
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonth("test-user-id", 2025, 1)).thenReturn(Optional.of(testUsage));
            when(usageRepository.findByUserIdAndYearAndMonth("test-user-id", 2025, 12)).thenReturn(Optional.of(testUsage));

            assertEquals("test-usage-id", usageService.getMonthlyUsage("test-user-id", 2025, 1).getId());
            assertEquals("test-usage-id", usageService.getMonthlyUsage("test-user-id", 2025, 12).getId());
        }

        @Test
        @DisplayName("getMonthlyUsage throws NotFound for unknown user and for a month without a record")
        void monthlyUsageNotFound() {
            when(userRepository.findById("ghost")).thenReturn(Optional.empty());
            when(userRepository.findById("test-user-id")).thenReturn(Optional.of(testUser));
            when(usageRepository.findByUserIdAndYearAndMonth("test-user-id", 2020, 5)).thenReturn(Optional.empty());

            assertEquals("User not found",
                    assertThrows(NotFoundException.class, () -> usageService.getMonthlyUsage("ghost", 2020, 5)).getMessage());
            assertEquals("Usage record not found",
                    assertThrows(NotFoundException.class, () -> usageService.getMonthlyUsage("test-user-id", 2020, 5)).getMessage());
        }

        @Test
        @DisplayName("getMonthlyUsage validates the month before looking up the user")
        void monthlyUsageValidatesFirst() {
            assertEquals("Month must be between 1 and 12",
                    assertThrows(BadRequestException.class, () -> usageService.getMonthlyUsage("x", 2024, 13)).getMessage());
            verifyNoInteractions(userRepository);
        }

        @Test
        @DisplayName("getYearlyUsage returns the year's records / throws for unknown user")
        void yearlyUsage() {
            when(userRepository.existsById("test-user-id")).thenReturn(true);
            when(userRepository.existsById("ghost")).thenReturn(false);
            when(usageRepository.findByUserIdAndYear("test-user-id", 2026)).thenReturn(List.of(testUsage));

            List<UsageResponse> result = usageService.getYearlyUsage("test-user-id", 2026);

            assertEquals(1, result.size());
            assertEquals(50, result.get(0).getRemaining());
            assertThrows(NotFoundException.class, () -> usageService.getYearlyUsage("ghost", 2026));
        }

        @Test
        @DisplayName("updateMonthlyLimit updates the current record when present")
        void updateMonthlyLimitPresent() {
            when(usageRepository.findByUserIdAndYearAndMonth(eq("test-user-id"), anyInt(), anyInt()))
                    .thenReturn(Optional.of(testUsage));

            usageService.updateMonthlyLimit("test-user-id", 500);

            assertEquals(500, testUsage.getMonthlyLimit());
            verify(usageRepository).save(testUsage);
        }

        @Test
        @DisplayName("updateMonthlyLimit is a no-op when there is no record for the current month")
        void updateMonthlyLimitAbsent() {
            when(usageRepository.findByUserIdAndYearAndMonth(eq("test-user-id"), anyInt(), anyInt()))
                    .thenReturn(Optional.empty());

            usageService.updateMonthlyLimit("test-user-id", 500);

            verify(usageRepository, never()).save(any());
        }
    }
}
