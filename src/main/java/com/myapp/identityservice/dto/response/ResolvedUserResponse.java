package com.myapp.identityservice.dto.response;

/**
 * Client-facing response for {@code POST /api/v1/users/resolve-or-create}.
 *
 * <p>Deliberately minimal: the mobile app only consumes {@code userId}. Signals like
 * {@code isVerified}/{@code isNew} would let callers enumerate which phone numbers and
 * emails are registered, so they are only exposed on the internal service-to-service
 * endpoints (see {@link ResolveOrCreateUserResponse}).</p>
 */
public class ResolvedUserResponse {

    private String userId;

    public ResolvedUserResponse() {
    }

    public ResolvedUserResponse(String userId) {
        this.userId = userId;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }
}
