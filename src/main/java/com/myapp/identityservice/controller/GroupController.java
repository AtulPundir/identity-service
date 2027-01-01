package com.myapp.identityservice.controller;

import com.myapp.identityservice.dto.request.*;
import com.myapp.identityservice.util.ImageUploads;
import com.myapp.identityservice.dto.response.*;
import com.myapp.identityservice.exception.NotFoundException;
import com.myapp.identityservice.security.SecurityUtils;
import com.myapp.identityservice.service.GroupAuthorizationService;
import com.myapp.identityservice.service.GroupService;
import com.myapp.identityservice.service.InvitationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/groups")
@Tag(name = "Groups", description = "Group management endpoints")
public class GroupController {

    private final GroupService groupService;
    private final InvitationService invitationService;
    private final SecurityUtils securityUtils;
    private final GroupAuthorizationService groupAuthorization;

    public GroupController(GroupService groupService, InvitationService invitationService,
                           SecurityUtils securityUtils, GroupAuthorizationService groupAuthorization) {
        this.groupService = groupService;
        this.invitationService = invitationService;
        this.securityUtils = securityUtils;
        this.groupAuthorization = groupAuthorization;
    }

    @PostMapping
    @Operation(summary = "Create a new group, optionally with initial users")
    public ResponseEntity<ApiResponse<CreateGroupWithUsersResponse>> createGroup(
            @Valid @RequestBody CreateGroupWithUsersRequest request) {
        String performedBy = securityUtils.getCurrentUserId();
        CreateGroupWithUsersResponse result = groupService.createGroupWithUsers(request, performedBy);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(result, "Group created successfully"));
    }

    @GetMapping
    @Operation(summary = "List the caller's groups with pagination (platform admins see all groups)")
    public ResponseEntity<ApiResponse<List<GroupResponse>>> listGroups(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) Boolean isActive,
            @RequestParam(required = false) String parentGroupId) {
        return ResponseEntity.ok(groupService.listGroups(page, limit, isActive, parentGroupId,
                securityUtils.getCurrentUserId(), securityUtils.isAdmin()));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Get group by ID (members only)")
    public ResponseEntity<ApiResponse<GroupResponse>> getGroupById(@PathVariable String id) {
        groupAuthorization.requireMember(id);
        GroupResponse group = groupService.getGroupById(id);
        return ResponseEntity.ok(ApiResponse.success(group));
    }

    @PatchMapping("/{id}")
    @Operation(summary = "Update group (creator only)")
    public ResponseEntity<ApiResponse<GroupResponse>> updateGroup(
            @PathVariable String id,
            @Valid @RequestBody UpdateGroupRequest request) {
        groupAuthorization.requireManager(id);
        GroupResponse group = groupService.updateGroup(id, request);
        return ResponseEntity.ok(ApiResponse.success(group, "Group updated successfully"));
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete group (soft delete, creator only)")
    public ResponseEntity<ApiResponse<GroupResponse>> deleteGroup(@PathVariable String id) {
        groupAuthorization.requireManager(id);
        GroupResponse group = groupService.deleteGroup(id);
        return ResponseEntity.ok(ApiResponse.success(group, "Group deleted successfully"));
    }

    @PutMapping("/{id}/image")
    @Operation(summary = "Set the team image (group managers only)")
    public ResponseEntity<ApiResponse<Void>> updateGroupImage(
            @PathVariable String id,
            @Valid @RequestBody ImageUploadRequest request) {
        groupAuthorization.requireManager(id);
        var outcome = groupService.updateImage(id, securityUtils.getCurrentUserId(),
                request.getImageBase64(), request.getContentType(), request.getClientActionAt());
        return ResponseEntity.ok(ApiResponse.success(null,
                outcome.applied() ? "Group image updated" : "A newer group image already exists"));
    }

    @GetMapping("/{id}/image")
    @Operation(summary = "Get the team image (members)")
    public ResponseEntity<byte[]> getGroupImage(@PathVariable String id) {
        groupAuthorization.requireMember(id);
        ImageUploads.StoredImage image = groupService.getImage(id);
        return ResponseEntity.ok()
                .header("Content-Type", image.contentType())
                .header("Cache-Control", "private, max-age=300")
                .body(image.bytes());
    }

    @PostMapping("/{id}/members")
    @Operation(summary = "Add user to group (creator only)")
    public ResponseEntity<ApiResponse<MembershipResponse>> addUserToGroup(
            @PathVariable String id,
            @Valid @RequestBody AddUserToGroupRequest request) {
        groupAuthorization.requireManager(id);
        String performedBy = securityUtils.getCurrentUserId();
        MembershipResponse membership = groupService.addUserToGroup(id, request.getUserId(), performedBy);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(membership, "User added to group successfully"));
    }

    @PostMapping("/{id}/members/bulk")
    @Operation(summary = "Add multiple users to group (creator only)")
    public ResponseEntity<ApiResponse<BulkAddUsersResponse>> bulkAddUsers(
            @PathVariable String id,
            @Valid @RequestBody BulkAddUsersRequest request) {
        groupAuthorization.requireManager(id);
        String performedBy = securityUtils.getCurrentUserId();
        BulkAddUsersResponse result = groupService.bulkAddUsers(id, request, performedBy);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success(result, "Users processed successfully"));
    }

    @GetMapping("/{id}/members")
    @Operation(summary = "Get group members (members only)")
    public ResponseEntity<ApiResponse<List<UserResponse>>> getGroupMembers(@PathVariable String id) {
        groupAuthorization.requireMember(id);
        List<UserResponse> members = groupService.getGroupMembers(id);
        return ResponseEntity.ok(ApiResponse.success(members));
    }

    @DeleteMapping("/{id}/members/{userId}")
    @Operation(summary = "Remove user from group (creator only)")
    public ResponseEntity<ApiResponse<MembershipResponse>> removeUserFromGroup(
            @PathVariable String id,
            @PathVariable String userId) {
        groupAuthorization.requireManager(id);
        String performedBy = securityUtils.getCurrentUserId();
        MembershipResponse membership = groupService.removeUserFromGroup(id, userId, performedBy);
        return ResponseEntity.ok(ApiResponse.success(membership, "User removed from group successfully"));
    }

    @GetMapping("/{id}/history")
    @Operation(summary = "Get group membership history (members only)")
    public ResponseEntity<ApiResponse<List<MembershipResponse>>> getGroupHistory(
            @PathVariable String id,
            @RequestParam(required = false) String userId) {
        groupAuthorization.requireMember(id);
        List<MembershipResponse> history = groupService.getGroupHistory(id, userId);
        return ResponseEntity.ok(ApiResponse.success(history));
    }

    @PostMapping("/bulk-add-users")
    @Operation(summary = "Add list of users to multiple existing groups")
    public ResponseEntity<ApiResponse<BulkAddUsersToGroupsResponse>> bulkAddUsersToGroups(
            @Valid @RequestBody BulkAddUsersToGroupsRequest request) {
        String performedBy = securityUtils.getCurrentUserId();
        BulkAddUsersToGroupsResponse result = groupService.bulkAddUsersToGroups(request, performedBy);
        return ResponseEntity.ok(ApiResponse.success(result, "Bulk add users to groups completed"));
    }

    @GetMapping("/{id}/invitations")
    @Operation(summary = "Get all invitations for a group (members only)")
    public ResponseEntity<ApiResponse<List<InvitationResponse>>> getGroupInvitations(@PathVariable String id) {
        groupAuthorization.requireMember(id);
        List<InvitationResponse> invitations = invitationService.getGroupInvitations(id);
        return ResponseEntity.ok(ApiResponse.success(invitations));
    }

    @GetMapping("/{id}/invitations/pending")
    @Operation(summary = "Get pending invitations for a group (members only)")
    public ResponseEntity<ApiResponse<List<InvitationResponse>>> getPendingGroupInvitations(@PathVariable String id) {
        groupAuthorization.requireMember(id);
        List<InvitationResponse> invitations = invitationService.getPendingGroupInvitations(id);
        return ResponseEntity.ok(ApiResponse.success(invitations));
    }

    @DeleteMapping("/{id}/invitations/{invitationId}")
    @Operation(summary = "Cancel a pending invitation (creator only)")
    public ResponseEntity<ApiResponse<InvitationResponse>> cancelInvitation(
            @PathVariable String id,
            @PathVariable String invitationId) {
        groupAuthorization.requireManager(id);
        boolean inGroup = invitationService.getGroupInvitations(id).stream()
                .anyMatch(inv -> invitationId.equals(inv.getId()));
        if (!inGroup) {
            throw new NotFoundException("Invitation not found: " + invitationId);
        }
        InvitationResponse invitation = invitationService.cancelInvitation(invitationId);
        return ResponseEntity.ok(ApiResponse.success(invitation, "Invitation cancelled"));
    }
}
