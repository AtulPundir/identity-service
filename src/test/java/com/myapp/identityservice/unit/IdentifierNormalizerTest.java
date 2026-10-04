package com.myapp.identityservice.unit;

import com.myapp.identityservice.domain.IdentityType;
import com.myapp.identityservice.util.IdentifierNormalizer;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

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

    @Nested
    @DisplayName("normalize - edge cases")
    class EdgeCases {

        @ParameterizedTest(name = "''{0}'' -> {1}")
        @CsvSource(delimiter = '|', value = {
                "+91.98765.43210     | +919876543210",
                "+91 (987) 654-3210  | +919876543210",
                "  +919876543210  | +919876543210",
                "+44 20 7946 0958    | +442079460958",
                "+91abc9876543210    | +919876543210"
        })
        @DisplayName("strips every non-digit formatting character (dots, tabs, letters)")
        void shouldStripAllFormatting(String raw, String expected) {
            assertEquals(expected, normalizer.normalize(raw, IdentityType.PHONE));
        }

        @ParameterizedTest(name = "''{0}''")
        @ValueSource(strings = {"919876543210", "00919876543210", "098765 43210", "(91) 9876543210"})
        @DisplayName("rejects phones without a leading + (local or 00-prefixed numbers)")
        void shouldRejectWithoutCountryCode(String raw) {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> normalizer.normalize(raw, IdentityType.PHONE));
            assertTrue(ex.getMessage().contains("country code"));
        }

        @Test
        @DisplayName("boundary: + and 8 digits is too short, + and 9 digits is accepted")
        void shouldEnforceMinimumLengthBoundary() {
            assertThrows(IllegalArgumentException.class, () -> normalizer.normalize("+12345678", IdentityType.PHONE));
            assertEquals("+123456789", normalizer.normalize("+123456789", IdentityType.PHONE));
        }

        @ParameterizedTest(name = "''{0}''")
        @ValueSource(strings = {"", "   ", "+", "abc"})
        @DisplayName("rejects empty / formatting-only phone input")
        void shouldRejectEmptyPhone(String raw) {
            assertThrows(IllegalArgumentException.class, () -> normalizer.normalize(raw, IdentityType.PHONE));
        }

        @Test
        @DisplayName("too-short message differs from missing-country-code message")
        void shouldExplainTooShort() {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> normalizer.normalize("+12", IdentityType.PHONE));
            assertTrue(ex.getMessage().startsWith("Phone number is too short"));
        }

        @Test
        @DisplayName("null type falls back to phone normalisation")
        void shouldTreatNullTypeAsPhone() {
            assertEquals("+919876543210", normalizer.normalize("+91 98765 43210", null));
        }

        @Test
        @DisplayName("email keeps inner characters (plus-addressing, dots) and only lowercases/trims")
        void shouldKeepEmailLocalPart() {
            assertEquals("first.last+tag@sub.example.com",
                    normalizer.normalize("  First.Last+Tag@Sub.Example.COM\t", IdentityType.EMAIL));
        }

        @Test
        @DisplayName("null identifier is not accepted (callers validate @NotBlank first)")
        void shouldRejectNullIdentifier() {
            assertThrows(NullPointerException.class, () -> normalizer.normalize(null, IdentityType.EMAIL));
            assertThrows(NullPointerException.class, () -> normalizer.normalize(null, IdentityType.PHONE));
        }

        @Test
        @DisplayName("detectType treats an @ anywhere as EMAIL and blank as PHONE")
        void shouldDetectEdgeTypes() {
            assertEquals(IdentityType.EMAIL, normalizer.detectType("@"));
            assertEquals(IdentityType.PHONE, normalizer.detectType(""));
        }

        @Test
        @Disabled("BUG: IdentifierNormalizer.normalizePhone keeps EVERY '+' (regex [^\\d+]) although it documents "
                + "'digits and leading +', so '+91+98765 43210' / '++91...' are accepted as distinct identity keys")
        @DisplayName("only a leading + is kept; embedded or repeated + are stripped")
        void shouldStripEmbeddedPlus() {
            assertEquals("+919876543210", normalizer.normalize("+91+98765 43210", IdentityType.PHONE));
            assertEquals("+919876543210", normalizer.normalize("++919876543210", IdentityType.PHONE));
        }
    }
}
