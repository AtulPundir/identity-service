package com.myapp.identityservice.unit;

import com.myapp.identityservice.domain.IdentityType;
import com.myapp.identityservice.util.IdentifierNormalizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IdentifierNormalizerTest {

    private final IdentifierNormalizer normalizer = new IdentifierNormalizer();

    @Nested
    @DisplayName("normalize - PHONE type")
    class NormalizePhone {

        @Test
        @DisplayName("should accept E.164 phone with + prefix")
        void shouldAcceptE164Phone() {
            String result = normalizer.normalize("+919876543210", IdentityType.PHONE);
            assertEquals("+919876543210", result);
        }

        @Test
        @DisplayName("should strip spaces, dashes, parens and keep + prefix")
        void shouldStripFormattingAndKeepPlus() {
            String result = normalizer.normalize("+91 98765 43210", IdentityType.PHONE);
            assertEquals("+919876543210", result);
        }

        @Test
        @DisplayName("should strip dashes and parens from US format")
        void shouldStripUSFormatting() {
            String result = normalizer.normalize("+1-(555)-123-4567", IdentityType.PHONE);
            assertEquals("+15551234567", result);
        }

        @Test
        @DisplayName("should reject phone without + prefix")
        void shouldRejectPhoneWithoutPlus() {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> normalizer.normalize("9876543210", IdentityType.PHONE));
            assertTrue(ex.getMessage().contains("E.164 format"));
        }

        @Test
        @DisplayName("should reject phone that is too short")
        void shouldRejectShortPhone() {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> normalizer.normalize("+1234", IdentityType.PHONE));
            assertTrue(ex.getMessage().contains("too short"));
        }

        @Test
        @DisplayName("should accept minimum valid length phone")
        void shouldAcceptMinimumLengthPhone() {
            // + plus 9 digits = 10 chars
            String result = normalizer.normalize("+123456789", IdentityType.PHONE);
            assertEquals("+123456789", result);
        }

        @Test
        @DisplayName("should handle UAE number with 3-digit country code")
        void shouldHandleUAENumber() {
            String result = normalizer.normalize("+971501234567", IdentityType.PHONE);
            assertEquals("+971501234567", result);
        }
    }

    @Nested
    @DisplayName("normalize - EMAIL type")
    class NormalizeEmail {

        @Test
        @DisplayName("should lowercase email")
        void shouldLowercaseEmail() {
            String result = normalizer.normalize("User@Example.COM", IdentityType.EMAIL);
            assertEquals("user@example.com", result);
        }

        @Test
        @DisplayName("should trim whitespace from email")
        void shouldTrimEmail() {
            String result = normalizer.normalize("  user@example.com  ", IdentityType.EMAIL);
            assertEquals("user@example.com", result);
        }

        @Test
        @DisplayName("should lowercase and trim email")
        void shouldLowercaseAndTrimEmail() {
            String result = normalizer.normalize("  USER@Example.Com  ", IdentityType.EMAIL);
            assertEquals("user@example.com", result);
        }
    }

    @Nested
    @DisplayName("detectType")
    class DetectType {

        @Test
        @DisplayName("should detect EMAIL when identifier contains @")
        void shouldDetectEmail() {
            assertEquals(IdentityType.EMAIL, normalizer.detectType("user@example.com"));
        }

        @Test
        @DisplayName("should detect PHONE when identifier has no @")
        void shouldDetectPhone() {
            assertEquals(IdentityType.PHONE, normalizer.detectType("+919876543210"));
        }

        @Test
        @DisplayName("should detect PHONE for plain digits")
        void shouldDetectPhoneForDigits() {
            assertEquals(IdentityType.PHONE, normalizer.detectType("9876543210"));
        }

        @Test
        @DisplayName("should detect PHONE for null")
        void shouldDetectPhoneForNull() {
            assertEquals(IdentityType.PHONE, normalizer.detectType(null));
        }
    }
}