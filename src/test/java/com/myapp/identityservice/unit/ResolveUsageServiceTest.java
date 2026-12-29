package com.myapp.identityservice.unit;

import com.myapp.identityservice.exception.TooManyRequestsException;
import com.myapp.identityservice.repository.ResolveUsageRepository;
import com.myapp.identityservice.service.ResolveUsageService;
import com.myapp.identityservice.util.CuidGenerator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ResolveUsageServiceTest {

    @Mock
    private ResolveUsageRepository repository;

    @Mock
    private CuidGenerator cuidGenerator;

    private ResolveUsageService service(int limit) {
        return new ResolveUsageService(repository, cuidGenerator, limit);
    }

    @Test
    @DisplayName("Under the limit: increments today's counter and passes")
    void shouldPassUnderLimit() {
        when(cuidGenerator.generate()).thenReturn("id-1");
        when(repository.findCount(eq("u1"), any(LocalDate.class))).thenReturn(5);

        assertDoesNotThrow(() -> service(300).recordAndEnforce("u1"));

        verify(repository).upsertIncrement(eq("id-1"), eq("u1"), eq(LocalDate.now()));
    }

    @Test
    @DisplayName("Exactly at the limit still passes; one past it -> generic 429")
    void shouldRejectOverLimit() {
        when(cuidGenerator.generate()).thenReturn("id-1");
        when(repository.findCount(eq("u1"), any(LocalDate.class))).thenReturn(300, 301);

        assertDoesNotThrow(() -> service(300).recordAndEnforce("u1"));

        TooManyRequestsException ex = assertThrows(TooManyRequestsException.class,
                () -> service(300).recordAndEnforce("u1"));
        assertEquals("Too many requests", ex.getMessage());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.getStatus());
    }

    @Test
    @DisplayName("Null userId (no JWT principal) and disabled limit skip the counter entirely")
    void shouldSkipWhenDisabledOrAnonymous() {
        assertDoesNotThrow(() -> service(300).recordAndEnforce(null));
        assertDoesNotThrow(() -> service(0).recordAndEnforce("u1"));
        assertDoesNotThrow(() -> service(-1).recordAndEnforce("u1"));

        verifyNoInteractions(repository);
    }

    @Test
    @DisplayName("A missing counter row after the upsert is treated as not exceeded")
    void shouldTolerateMissingCount() {
        when(cuidGenerator.generate()).thenReturn("id-1");
        when(repository.findCount(anyString(), any(LocalDate.class))).thenReturn(null);

        assertDoesNotThrow(() -> service(300).recordAndEnforce("u1"));
    }
}
