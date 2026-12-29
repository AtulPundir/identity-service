package com.myapp.identityservice.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;

/**
 * User-facing PATCH body. Deliberately excludes {@code status}: account state is
 * managed by the platform (soft delete via DELETE /users/{id}, webhooks, internal
 * flows), never set directly by clients.
 */
public class UpdateUserRequest {

    @Size(min = 1, message = "Name must not be empty")
    private String name;

    @Email(message = "Invalid email format")
    private String email;

    public UpdateUserRequest() {
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }
}
