package com.myapp.identityservice.util;

import com.myapp.identityservice.exception.BadRequestException;

import java.util.Base64;
import java.util.Set;

/** Validation for inline (base64) image uploads: profile pictures and team images. */
public final class ImageUploads {

    public static final Set<String> ALLOWED_TYPES = Set.of("image/jpeg", "image/png", "image/webp");

    /** Decoded size cap. Clients resize to <=512px before upload; 1 MB is generous. */
    public static final int MAX_BYTES = 1_000_000;

    private ImageUploads() {}

    /** A stored image: raw bytes plus the content type they are served with. */
    public record StoredImage(byte[] bytes, String contentType) {}

    /** Outcome of a last-writer-wins image update: applied, or kept a newer photo. */
    public record UpdateOutcome(boolean applied, String updatedBy, java.time.Instant updatedAt) {}

    /**
     * The effective action time for last-writer-wins: the client's claim, clamped so a
     * skewed clock can never post-date the server (null means "now").
     */
    public static java.time.Instant effectiveActionTime(java.time.Instant clientActionAt) {
        java.time.Instant now = java.time.Instant.now();
        if (clientActionAt == null || clientActionAt.isAfter(now)) {
            return now;
        }
        return clientActionAt;
    }

    public static byte[] decodeAndValidate(String base64, String contentType) {
        if (contentType == null || !ALLOWED_TYPES.contains(contentType.toLowerCase())) {
            throw new BadRequestException("Image must be JPEG, PNG or WebP");
        }
        String payload = base64 == null ? "" : base64;
        // Tolerate data-URI prefixes from clients ("data:image/jpeg;base64,...")
        int comma = payload.indexOf(',');
        if (payload.startsWith("data:") && comma > 0) {
            payload = payload.substring(comma + 1);
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(payload);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Image is not valid base64");
        }
        if (bytes.length == 0) {
            throw new BadRequestException("Image is empty");
        }
        if (bytes.length > MAX_BYTES) {
            throw new BadRequestException("Image is too large (max 1 MB after resizing)");
        }
        return bytes;
    }
}
