package com.myapp.identityservice.dto.request;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

public class BatchResolveRequest {

    @NotEmpty(message = "User IDs list is required")
    @Size(max = 100, message = "At most 100 user IDs can be resolved per request")
    private List<String> userIds;

    public List<String> getUserIds() { return userIds; }
    public void setUserIds(List<String> userIds) { this.userIds = userIds; }
}
