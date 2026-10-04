package com.myapp.identityservice.unit;

import com.myapp.identityservice.repository.UserRepository;
import com.myapp.identityservice.service.IdentityInvariantChecker;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class IdentityInvariantCheckerTest {

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private IdentityInvariantChecker checker;

    @Test
    @DisplayName("Runs all three invariant queries when no violations exist")
    void shouldRunAllChecks() {
        checker.checkInvariants();

        verify(userRepository).countVerifiedWithoutAuthUserId();
        verify(userRepository).countVerifiedWithoutIdentityKey();
        verify(userRepository).countDuplicateAuthUserIds();
        verifyNoMoreInteractions(userRepository);
    }

    @ParameterizedTest(name = "noAuth={0}, noKey={1}, dupes={2}")
    @CsvSource({"3,0,0", "0,2,0", "0,0,1", "1,1,1"})
    @DisplayName("Detects violations without throwing or repairing data")
    void shouldOnlyDetect(long noAuth, long noKey, long dupes) {
        when(userRepository.countVerifiedWithoutAuthUserId()).thenReturn(noAuth);
        when(userRepository.countVerifiedWithoutIdentityKey()).thenReturn(noKey);
        when(userRepository.countDuplicateAuthUserIds()).thenReturn(dupes);

        assertDoesNotThrow(() -> checker.checkInvariants());
        verify(userRepository, never()).save(any());
    }
}
