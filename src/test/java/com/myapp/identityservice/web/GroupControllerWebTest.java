package com.myapp.identityservice.web;

import com.myapp.identityservice.controller.GroupController;
import com.myapp.identityservice.domain.GroupMembershipAction;
import com.myapp.identityservice.dto.request.*;
import com.myapp.identityservice.dto.response.*;
import com.myapp.identityservice.exception.BadRequestException;
import com.myapp.identityservice.exception.ConflictException;
import com.myapp.identityservice.exception.NotFoundException;
import com.myapp.identityservice.service.GroupAuthorizationService;
import com.myapp.identityservice.service.GroupService;
import com.myapp.identityservice.service.InvitationService;
import com.myapp.identityservice.support.TestJwt;
import com.myapp.identityservice.support.WebMvcSecurityTestConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(controllers = GroupController.class)
@Import(WebMvcSecurityTestConfig.class)
@ActiveProfiles("test")
class GroupControllerWebTest {

    private static final String ME = "me";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private GroupService groupService;
    @MockBean
    private InvitationService invitationService;
    @MockBean
    private GroupAuthorizationService groupAuthorization;

    private final String auth = TestJwt.user(ME);

    private static GroupResponse group(String id) {
        GroupResponse g = new GroupResponse();
        g.setId(id);
        g.setName("Trip");
        g.setActive(true);
        return g;
    }

    private static MembershipResponse membership(GroupMembershipAction action) {
        MembershipResponse m = new MembershipResponse();
        m.setId("m1");
        m.setAction(action);
        m.setPerformedBy(ME);
        return m;
    }

    @Test
    @DisplayName("Requires a JWT")
    void requiresJwt() throws Exception {
        mockMvc.perform(get("/groups")).andExpect(status().isUnauthorized());
        verifyNoInteractions(groupService, invitationService);
    }

    @Test
    @DisplayName("POST /groups -> 201, creator is the JWT user")
    void create() throws Exception {
        when(groupService.createGroupWithUsers(any(), eq(ME)))
                .thenReturn(new CreateGroupWithUsersResponse(group("g1"), new BulkAddUsersResponse()));

        mockMvc.perform(post("/groups").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Trip\",\"users\":[{\"name\":\"A\",\"phone\":\"+919876543210\"}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.message", is("Group created successfully")))
                .andExpect(jsonPath("$.data.group.id", is("g1")))
                .andExpect(jsonPath("$.data.users.added", is(0)));

        ArgumentCaptor<CreateGroupWithUsersRequest> r = ArgumentCaptor.forClass(CreateGroupWithUsersRequest.class);
        verify(groupService).createGroupWithUsers(r.capture(), eq(ME));
        assertEquals("+919876543210", r.getValue().getUsers().get(0).getPhone());
    }

    @Test
    @DisplayName("POST /groups validation: blank name and invalid nested phone -> 400")
    void createValidation() throws Exception {
        mockMvc.perform(post("/groups").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\",\"users\":[{\"name\":\"A\",\"phone\":\"98765 43210\"}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("\"field\":\"name\"")))
                .andExpect(jsonPath("$.error", containsString("users[0].phone")));
        verifyNoInteractions(groupService);
    }

    @Test
    @DisplayName("POST /groups conflicts / missing parent / inactive parent -> 409 / 404 / 400")
    void createErrors() throws Exception {
        when(groupService.createGroupWithUsers(any(), eq(ME)))
                .thenThrow(ConflictException.groupNameExistsForUser())
                .thenThrow(NotFoundException.parentGroup())
                .thenThrow(new BadRequestException("Parent group is not active"));
        String body = "{\"name\":\"Trip\",\"parentGroupId\":\"p\"}";

        mockMvc.perform(post("/groups").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error", is("You have already created a group with this name")));
        mockMvc.perform(post("/groups").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/groups").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("GET /groups passes paging and filters (defaults 1/20) scoped to the caller")
    void list() throws Exception {
        when(groupService.listGroups(1, 20, null, null, ME, false))
                .thenReturn(ApiResponse.success(List.of(group("g1")), new PaginationInfo(1, 20, 1)));
        when(groupService.listGroups(2, 5, false, "p", ME, false))
                .thenReturn(ApiResponse.success(List.of(), new PaginationInfo(2, 5, 0)));

        mockMvc.perform(get("/groups").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.pagination.total", is(1)));
        mockMvc.perform(get("/groups").header("Authorization", auth)
                        .param("page", "2").param("limit", "5").param("isActive", "false").param("parentGroupId", "p"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    @Test
    @DisplayName("GET /groups as a platform admin lists all groups (isAdmin=true forwarded)")
    void listAsAdmin() throws Exception {
        when(groupService.listGroups(1, 20, null, null, "boss", true))
                .thenReturn(ApiResponse.success(List.of(group("g1"), group("g2")), new PaginationInfo(1, 20, 2)));

        mockMvc.perform(get("/groups").header("Authorization", TestJwt.admin("boss")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)));
    }

    @Test
    @DisplayName("GET/PATCH/DELETE /groups/{id}")
    void crud() throws Exception {
        when(groupService.getGroupById("g1")).thenReturn(group("g1"));
        when(groupService.getGroupById("x")).thenThrow(NotFoundException.group("x"));
        when(groupService.updateGroup(eq("g1"), any())).thenReturn(group("g1"));
        GroupResponse deleted = group("g1");
        deleted.setActive(false);
        when(groupService.deleteGroup("g1")).thenReturn(deleted);
        when(groupService.deleteGroup("parent"))
                .thenThrow(new BadRequestException("Cannot delete group with active child groups"));

        mockMvc.perform(get("/groups/g1").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id", is("g1")));
        mockMvc.perform(get("/groups/x").header("Authorization", auth))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error", is("Group not found")));
        mockMvc.perform(patch("/groups/g1").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"d\",\"isActive\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.message", is("Group updated successfully")));
        mockMvc.perform(patch("/groups/g1").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(delete("/groups/g1").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message", is("Group deleted successfully")))
                .andExpect(jsonPath("$.data.active", is(false)));
        mockMvc.perform(delete("/groups/parent").header("Authorization", auth))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("Cannot delete group with active child groups")));
    }

    @Test
    @DisplayName("Members: add (201), validation, already member (409), list, remove, not-in-group (400)")
    void members() throws Exception {
        when(groupService.addUserToGroup("g1", "u2", ME)).thenReturn(membership(GroupMembershipAction.ADDED));
        when(groupService.addUserToGroup("g1", "u3", ME)).thenThrow(ConflictException.userAlreadyInGroup());
        when(groupService.getGroupMembers("g1")).thenReturn(List.of(new UserResponse()));
        when(groupService.removeUserFromGroup("g1", "u2", ME)).thenReturn(membership(GroupMembershipAction.REMOVED));
        when(groupService.removeUserFromGroup("g1", "u9", ME)).thenThrow(new BadRequestException("User is not in this group"));

        mockMvc.perform(post("/groups/g1/members").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"u2\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.message", is("User added to group successfully")))
                .andExpect(jsonPath("$.data.action", is("ADDED")));
        mockMvc.perform(post("/groups/g1/members").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("User ID is required")));
        mockMvc.perform(post("/groups/g1/members").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"u3\"}"))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/groups/g1/members").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(1)));
        mockMvc.perform(delete("/groups/g1/members/u2").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message", is("User removed from group successfully")))
                .andExpect(jsonPath("$.data.action", is("REMOVED")));
        mockMvc.perform(delete("/groups/g1/members/u9").header("Authorization", auth))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Bulk add members: 201; empty list / invalid phone -> 400; duplicate group -> 409")
    void bulkMembers() throws Exception {
        when(groupService.bulkAddUsers(eq("g1"), any(), eq(ME))).thenReturn(new BulkAddUsersResponse());
        when(groupService.bulkAddUsers(eq("dup"), any(), eq(ME))).thenThrow(ConflictException.duplicateGroup("g2", "Trip"));
        String ok = "{\"users\":[{\"name\":\"A\",\"phone\":\"919876543210\"}]}";

        mockMvc.perform(post("/groups/g1/members/bulk").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content(ok))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.message", is("Users processed successfully")))
                .andExpect(jsonPath("$.data.details.skipped", hasSize(0)));
        mockMvc.perform(post("/groups/g1/members/bulk").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"users\":[]}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/groups/g1/members/bulk").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"users\":[{\"name\":\"A\",\"phone\":\"+91-98\"}]}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/groups/dup/members/bulk").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content(ok))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error", containsString("groupId: g2")));
    }

    @Test
    @DisplayName("POST /groups/bulk-add-users -> 200 with per-group results; validation -> 400")
    void bulkAddUsersToGroups() throws Exception {
        BulkAddUsersToGroupsResponse r = new BulkAddUsersToGroupsResponse();
        r.addGroupResult(BulkAddUsersToGroupsResponse.GroupResult.failure("x", "Group not found"));
        when(groupService.bulkAddUsersToGroups(any(), eq(ME))).thenReturn(r);

        mockMvc.perform(post("/groups/bulk-add-users").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"groupIds\":[\"x\"],\"users\":[{\"phone\":\"+919876543210\"}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message", is("Bulk add users to groups completed")))
                .andExpect(jsonPath("$.data.failedGroups", is(1)))
                .andExpect(jsonPath("$.data.results[0].error", is("Group not found")))
                .andExpect(jsonPath("$.data.results[0].usersResult").doesNotExist());
        mockMvc.perform(post("/groups/bulk-add-users").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"groupIds\":[],\"users\":[{}]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("groupIds")))
                .andExpect(jsonPath("$.error", containsString("users[0].phone")));
    }

    @Test
    @DisplayName("History with and without userId filter")
    void history() throws Exception {
        when(groupService.getGroupHistory("g1", null)).thenReturn(List.of(membership(GroupMembershipAction.ADDED)));
        when(groupService.getGroupHistory("g1", "u2")).thenReturn(List.of());

        mockMvc.perform(get("/groups/g1/history").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(1)));
        mockMvc.perform(get("/groups/g1/history").param("userId", "u2").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(0)));
        verify(groupService).getGroupHistory(eq("g1"), isNull());
    }

    @Test
    @DisplayName("Invitations: all, pending, cancel (and cancel of a non-pending -> 400)")
    void invitations() throws Exception {
        InvitationResponse inv = new InvitationResponse();
        inv.setId("i1");
        inv.setStatus("EXPIRED");
        InvitationResponse cancelled = new InvitationResponse();
        cancelled.setId("i2");
        when(invitationService.getGroupInvitations("g1")).thenReturn(List.of(inv, cancelled));
        when(invitationService.getPendingGroupInvitations("g1")).thenReturn(List.of());
        when(invitationService.cancelInvitation("i1")).thenReturn(inv);
        when(invitationService.cancelInvitation("i2")).thenThrow(new BadRequestException("Can only cancel pending invitations"));
        when(invitationService.getGroupInvitations("x")).thenThrow(NotFoundException.group("x"));

        mockMvc.perform(get("/groups/g1/invitations").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(2)));
        mockMvc.perform(get("/groups/g1/invitations/pending").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(0)));
        mockMvc.perform(delete("/groups/g1/invitations/i1").header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message", is("Invitation cancelled")))
                .andExpect(jsonPath("$.data.status", is("EXPIRED")));
        mockMvc.perform(delete("/groups/g1/invitations/i2").header("Authorization", auth))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/groups/x/invitations").header("Authorization", auth))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("Cancelling an invitation through another group's URL is rejected")
    void cancelInvitationOfOtherGroup() throws Exception {
        mockMvc.perform(delete("/groups/other-group/invitations/i1").header("Authorization", auth))
                .andExpect(status().isNotFound());
        verify(invitationService, never()).cancelInvitation(any());
    }

    @Test
    @DisplayName("Non-members are masked with 404 on reads; the service is never reached")
    void nonMemberReadsMaskedAs404() throws Exception {
        doThrow(NotFoundException.group("g1")).when(groupAuthorization).requireMember("g1");

        mockMvc.perform(get("/groups/g1").header("Authorization", auth))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("Group not found")));
        mockMvc.perform(get("/groups/g1/members").header("Authorization", auth))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/groups/g1/history").header("Authorization", auth))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/groups/g1/invitations").header("Authorization", auth))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/groups/g1/invitations/pending").header("Authorization", auth))
                .andExpect(status().isNotFound());

        verifyNoInteractions(groupService, invitationService);
    }

    @Test
    @DisplayName("Members who are not the creator get 403 on writes; outsiders get 404")
    void writesRequireCreator() throws Exception {
        doThrow(new org.springframework.security.access.AccessDeniedException("Only the group creator can modify this group"))
                .when(groupAuthorization).requireManager("g1");
        doThrow(NotFoundException.group("ghost")).when(groupAuthorization).requireManager("ghost");

        mockMvc.perform(patch("/groups/g1").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"description\":\"d\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error", is("Access denied")));
        mockMvc.perform(delete("/groups/g1").header("Authorization", auth))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/groups/g1/members").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"userId\":\"u2\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/groups/g1/members/bulk").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"users\":[{\"name\":\"A\",\"phone\":\"+919876543210\"}]}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/groups/g1/members/u2").header("Authorization", auth))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/groups/g1/invitations/i1").header("Authorization", auth))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/groups/ghost").header("Authorization", auth))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("Group not found")));

        verifyNoInteractions(groupService, invitationService);
    }

    @Test
    @DisplayName("POST /groups/g1/members/bulk rejects more than 100 users per request")
    void bulkMembersCapped() throws Exception {
        StringBuilder users = new StringBuilder();
        for (int i = 0; i < 101; i++) {
            if (i > 0) users.append(',');
            users.append("{\"name\":\"U").append(i).append("\",\"phone\":\"+9198765432").append(String.format("%02d", i % 100)).append("\"}");
        }

        mockMvc.perform(post("/groups/g1/members/bulk").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"users\":[" + users + "]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", containsString("At most 100 users")));
        verifyNoInteractions(groupService);
    }
}
