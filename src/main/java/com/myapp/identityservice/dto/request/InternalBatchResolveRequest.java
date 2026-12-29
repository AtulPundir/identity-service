package com.myapp.identityservice.dto.request;

import jakarta.validation.constraints.NotEmpty;
import java.util.List;

/**
 * Request body for the service-to-service {@code POST /internal/users/batch-resolve}.
 *
 * <p>Same JSON shape as {@link BatchResolveRequest}, but without the 100-id cap:
 * backend reconciliation jobs in trusted services may resolve larger batches,
 * while the user-facing endpoint stays capped.</p>
 */
public class InternalBatchResolveRequest {

    @NotEmpty(message = "User IDs list is required")
    private List<String> userIds;

    public List<String> getUserIds() { return userIds; }
    public void setUserIds(List<String> userIds) { this.userIds = userIds; }
}
