package com.myapp.identityservice.dto.response;

import com.fasterxml.jackson.annotation.JsonProperty;

public class ResolveOrCreateUserResponse {

    private String userId;
    private boolean isVerified;
    private boolean isNew;

    public ResolveOrCreateUserResponse() {}

    public ResolveOrCreateUserResponse(String userId, boolean isVerified, boolean isNew) {
        this.userId = userId;
        this.isVerified = isVerified;
        this.isNew = isNew;
    }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    @JsonProperty("isVerified")
    public boolean isVerified() { return isVerified; }
    public void setVerified(boolean verified) { isVerified = verified; }

    @JsonProperty("isNew")
    public boolean isNew() { return isNew; }
    public void setNew(boolean isNew) { this.isNew = isNew; }
}
