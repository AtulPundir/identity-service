package com.myapp.identityservice.support;

import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * Builds JWTs signed with the secret configured in application-test.yml.
 */
public final class TestJwt {

    public static final String SECRET = "test-jwt-secret-key-must-be-at-least-32-characters-long";
    public static final String OTHER_SECRET = "another-secret-key-that-is-at-least-32-characters-long!";
    public static final String INTERNAL_API_KEY = "test-internal-api-key";
    public static final String SUBSCRIPTION_API_KEY = "test-api-key";

    private TestJwt() {
    }

    public static String token(String userId, String role) {
        return token(userId, "+911111111111", role, SECRET, 3_600_000L);
    }

    public static String bearer(String userId, String role) {
        return "Bearer " + token(userId, role);
    }

    public static String user(String userId) {
        return bearer(userId, "USER");
    }

    public static String admin(String userId) {
        return bearer(userId, "ADMIN");
    }

    public static String expired(String userId) {
        return "Bearer " + token(userId, "+911111111111", "USER", SECRET, -60_000L);
    }

    public static String signedWithOtherKey(String userId) {
        return "Bearer " + token(userId, "+911111111111", "USER", OTHER_SECRET, 3_600_000L);
    }

    public static String withoutUserId() {
        SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
        return "Bearer " + Jwts.builder()
                .claim("phone", "+911111111111")
                .claim("role", "USER")
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + 3_600_000L))
                .signWith(key)
                .compact();
    }

    public static String token(String userId, String phone, String role, String secret, long ttlMillis) {
        SecretKey key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        long now = System.currentTimeMillis();
        JwtBuilder builder = Jwts.builder()
                .issuedAt(new Date(now - 120_000L))
                .expiration(new Date(now + ttlMillis))
                .signWith(key);
        if (userId != null) builder.claim("userId", userId);
        if (phone != null) builder.claim("phone", phone);
        if (role != null) builder.claim("role", role);
        return builder.compact();
    }
}
