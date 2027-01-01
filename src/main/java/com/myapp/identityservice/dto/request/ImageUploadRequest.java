package com.myapp.identityservice.dto.request;

import jakarta.validation.constraints.NotBlank;

import java.time.Instant;

/** Inline image upload: base64 payload plus its content type. */
public class ImageUploadRequest {

    @NotBlank(message = "imageBase64 is required")
    private String imageBase64;

    @NotBlank(message = "contentType is required")
    private String contentType;

    /**
     * When the user actually picked the photo (offline-queued uploads sync later).
     * Optional; used for last-writer-wins. Server clamps future values to now.
     */
    private Instant clientActionAt;

    public String getImageBase64() { return imageBase64; }
    public void setImageBase64(String imageBase64) { this.imageBase64 = imageBase64; }

    public String getContentType() { return contentType; }
    public void setContentType(String contentType) { this.contentType = contentType; }

    public Instant getClientActionAt() { return clientActionAt; }
    public void setClientActionAt(Instant clientActionAt) { this.clientActionAt = clientActionAt; }
}
