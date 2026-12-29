package com.myapp.identityservice.unit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.myapp.identityservice.config.JacksonConfig;
import com.myapp.identityservice.domain.*;
import com.myapp.identityservice.domain.ContextInvitation.ContextType;
import com.myapp.identityservice.domain.ContextInvitation.InvitationChannel;
import com.myapp.identityservice.dto.request.*;
import com.myapp.identityservice.dto.response.*;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class DtoTest {

    private static ValidatorFactory factory;
    private static Validator validator;
    private final ObjectMapper mapper = new JacksonConfig().objectMapper();

    @BeforeAll
    static void initValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    private static Set<String> invalidFields(Object o) {
        return validator.validate(o).stream()
                .map(v -> v.getPropertyPath().toString())
                .collect(Collectors.toSet());
    }

    private static Set<String> messages(Object o) {
        return validator.validate(o).stream().map(ConstraintViolation::getMessage).collect(Collectors.toSet());
    }

    // ================================================================== request validation

    @Nested
    @DisplayName("Request DTO validation")
    class ValidationTests {

        @Test
        @DisplayName("CreateUserRequest: name required; email/phone optional but validated when present")
        void createUser() {
            CreateUserRequest r = new CreateUserRequest();
            assertEquals(Set.of("name"), invalidFields(r));
            assertEquals(Set.of("Name is required"), messages(r));

            r.setName("A");
            assertTrue(invalidFields(r).isEmpty(), "email & phone are optional since 20 May 2026");

            r.setEmail("not-an-email");
            r.setPhone("abc");
            r.setDefaultMonthlyTaskLimit(-2);
            assertEquals(Set.of("email", "phone", "defaultMonthlyTaskLimit"), invalidFields(r));

            r.setEmail("a@b.com");
            r.setPhone("919876543210");
            r.setDefaultMonthlyTaskLimit(-1);
            assertTrue(invalidFields(r).isEmpty());
        }

        @ParameterizedTest(name = "''{0}''")
        @ValueSource(strings = {"+919876543210", "919876543210", "+12", "+123456789012345"})
        @DisplayName("Phone pattern accepts E.164 with or without +")
        void validPhones(String phone) {
            CreateUserRequest r = new CreateUserRequest();
            r.setName("A");
            r.setPhone(phone);
            assertTrue(invalidFields(r).isEmpty());
        }

        @ParameterizedTest(name = "''{0}''")
        @ValueSource(strings = {"+0919876543210", "+91 98765 43210", "+91-9876543210", "+1234567890123456", "+1", ""})
        @DisplayName("Phone pattern rejects leading 0, spaces, dashes, >15 digits, too short, empty")
        void invalidPhones(String phone) {
            CreateUserRequest r = new CreateUserRequest();
            r.setName("A");
            r.setPhone(phone);
            assertEquals(Set.of("phone"), invalidFields(r));
        }

        @Test
        @DisplayName("CreateUserRequest effective id: id wins over authUserId")
        void effectiveId() {
            CreateUserRequest r = new CreateUserRequest();
            assertFalse(r.hasValidId());
            assertNull(r.getEffectiveId());
            r.setAuthUserId("auth");
            assertTrue(r.hasValidId());
            assertEquals("auth", r.getEffectiveId());
            r.setId("id");
            assertEquals("id", r.getEffectiveId());
        }

        @Test
        @DisplayName("CreateUserRequest JSON hides effectiveId/validId helpers")
        void createUserJson() throws Exception {
            CreateUserRequest r = new CreateUserRequest();
            r.setId("id");
            JsonNode json = mapper.readTree(mapper.writeValueAsString(r));
            assertFalse(json.has("effectiveId"));
            assertFalse(json.has("validId"));
        }

        @Test
        @DisplayName("OnboardUserRequest: authUserId & name required, email format checked, phone free-form")
        void onboard() {
            OnboardUserRequest r = new OnboardUserRequest();
            assertEquals(Set.of("authUserId", "name"), invalidFields(r));
            r.setAuthUserId(" ");
            r.setName("");
            assertEquals(Set.of("authUserId", "name"), invalidFields(r));
            r.setAuthUserId("a");
            r.setName("n");
            r.setPhone("+91 98765 43210");
            assertTrue(invalidFields(r).isEmpty());
            r.setEmail("bad");
            assertEquals(Set.of("email"), invalidFields(r));
        }

        @Test
        @DisplayName("UpdateUserRequest: everything optional, but name must not be empty and email valid")
        void updateUser() {
            UpdateUserRequest r = new UpdateUserRequest();
            assertTrue(invalidFields(r).isEmpty());
            r.setName("");
            r.setEmail("bad");
            assertEquals(Set.of("name", "email"), invalidFields(r));
        }

        @Test
        @DisplayName("BatchResolveRequest: userIds must be non-empty and at most 100")
        void batchResolve() {
            BatchResolveRequest r = new BatchResolveRequest();
            assertEquals(Set.of("userIds"), invalidFields(r));
            r.setUserIds(List.of());
            assertEquals(Set.of("User IDs list is required"), messages(r));
            r.setUserIds(List.of("u1"));
            assertTrue(invalidFields(r).isEmpty());
            r.setUserIds(java.util.stream.IntStream.range(0, 100).mapToObj(i -> "u" + i).toList());
            assertTrue(invalidFields(r).isEmpty());
            r.setUserIds(java.util.stream.IntStream.range(0, 101).mapToObj(i -> "u" + i).toList());
            assertEquals(Set.of("userIds"), invalidFields(r));
        }

        @Test
        @DisplayName("ResolveOrCreateUserRequest: identityKey not blank, identityType required, alias optional")
        void resolveOrCreate() {
            ResolveOrCreateUserRequest r = new ResolveOrCreateUserRequest();
            assertEquals(Set.of("identityKey", "identityType"), invalidFields(r));
            r.setIdentityKey("  ");
            r.setIdentityType(IdentityType.PHONE);
            assertEquals(Set.of("identityKey"), invalidFields(r));
            r.setIdentityKey("+919876543210");
            assertTrue(invalidFields(r).isEmpty());
        }

        @Test
        @DisplayName("SetContactAliasRequest: target and alias required and not blank")
        void setAlias() {
            SetContactAliasRequest r = new SetContactAliasRequest();
            assertEquals(Set.of("targetUserId", "aliasName"), invalidFields(r));
            r.setTargetUserId("t");
            r.setAliasName("   ");
            assertEquals(Set.of("aliasName"), invalidFields(r));
        }

        @Test
        @DisplayName("CreateContextInvitationRequest: target, type, contextId, channel required")
        void contextInvitation() {
            CreateContextInvitationRequest r = new CreateContextInvitationRequest();
            assertEquals(Set.of("targetUserId", "contextType", "contextId", "channel"), invalidFields(r));
            r.setTargetUserId("t");
            r.setContextType(ContextType.TRIP);
            r.setContextId("c");
            r.setChannel(InvitationChannel.IN_APP);
            assertTrue(invalidFields(r).isEmpty());
        }

        @Test
        @DisplayName("CreateGroupWithUsersRequest: name required; nested users validated")
        void createGroup() {
            CreateGroupWithUsersRequest r = new CreateGroupWithUsersRequest();
            assertEquals(Set.of("name"), invalidFields(r));
            r.setName("G");
            CreateGroupWithUsersRequest.UserInfo u = new CreateGroupWithUsersRequest.UserInfo();
            u.setPhone("12 34");
            r.setUsers(List.of(u));
            assertEquals(Set.of("users[0].name", "users[0].phone"), invalidFields(r));

            CreateGroupRequest legacy = new CreateGroupRequest();
            assertEquals(Set.of("name"), invalidFields(legacy));
        }

        @Test
        @DisplayName("BulkAddUsersRequest: users non-empty, at most 100; nested name/phone validated")
        void bulkAdd() {
            BulkAddUsersRequest r = new BulkAddUsersRequest();
            assertEquals(Set.of("users"), invalidFields(r));
            BulkAddUsersRequest.UserInfo u = new BulkAddUsersRequest.UserInfo();
            u.setName("n");
            u.setPhone("+0123");
            r.setUsers(List.of(u));
            assertEquals(Set.of("users[0].phone"), invalidFields(r));

            List<BulkAddUsersRequest.UserInfo> many = new java.util.ArrayList<>();
            for (int i = 0; i < 101; i++) {
                BulkAddUsersRequest.UserInfo info = new BulkAddUsersRequest.UserInfo();
                info.setName("N" + i);
                info.setPhone("+919876543210");
                many.add(info);
            }
            r.setUsers(many);
            assertEquals(Set.of("users"), invalidFields(r));
        }

        @Test
        @DisplayName("BulkAddUsersToGroupsRequest: groupIds & users non-empty; phone required, name optional")
        void bulkAddToGroups() {
            BulkAddUsersToGroupsRequest r = new BulkAddUsersToGroupsRequest();
            assertEquals(Set.of("groupIds", "users"), invalidFields(r));
            BulkAddUsersToGroupsRequest.UserInfo u = new BulkAddUsersToGroupsRequest.UserInfo();
            r.setGroupIds(List.of("g"));
            r.setUsers(List.of(u));
            assertEquals(Set.of("users[0].phone"), invalidFields(r));
            u.setPhone("anything goes here");
            assertTrue(invalidFields(r).isEmpty(), "no phone pattern on this endpoint");
        }

        @Test
        @DisplayName("AddUserToGroupRequest / UpdateGroupRequest")
        void groupMembers() {
            assertEquals(Set.of("userId"), invalidFields(new AddUserToGroupRequest()));
            UpdateGroupRequest u = new UpdateGroupRequest();
            assertTrue(invalidFields(u).isEmpty());
            u.setName("");
            assertEquals(Set.of("name"), invalidFields(u));
        }

        @Test
        @DisplayName("Usage requests: amount required and >= 1")
        void usage() {
            UsageCheckRequest c = new UsageCheckRequest();
            assertEquals(Set.of("amount"), invalidFields(c));
            c.setAmount(0);
            assertEquals(Set.of("Amount must be greater than 0"), messages(c));
            c.setAmount(1);
            assertTrue(invalidFields(c).isEmpty());

            UsageConsumeRequest r = new UsageConsumeRequest();
            r.setAmount(-3);
            assertEquals(Set.of("amount"), invalidFields(r));
        }

        @Test
        @DisplayName("SubscriptionWebhookRequest: eventType and authUserId required")
        void webhook() {
            SubscriptionWebhookRequest r = new SubscriptionWebhookRequest();
            assertEquals(Set.of("eventType", "authUserId"), invalidFields(r));
            r.setEventType(SubscriptionWebhookRequest.EventType.SUBSCRIPTION_CANCELLED);
            r.setAuthUserId("a");
            r.setEffectiveFrom("2026-01-01");
            r.setEffectiveUntil("2026-12-31");
            assertTrue(invalidFields(r).isEmpty());
        }

        @Test
        @DisplayName("UserFilterRequest.hasFilters")
        void filter() {
            UserFilterRequest f = new UserFilterRequest();
            assertFalse(f.hasFilters());
            f.setSearch("x");
            assertTrue(f.hasFilters());
            f.setSearch(null);
            f.setVerified(false);
            assertTrue(f.hasFilters());
        }
    }

    // ================================================================== response mapping

    @Nested
    @DisplayName("Response DTO mapping")
    class ResponseTests {

        private User user() {
            User u = new User();
            u.setId("u1");
            u.setAuthUserId("u1");
            u.setName("Jane");
            u.setEmail("jane@example.com");
            u.setPhone("+919876543210");
            u.setVerified(true);
            u.setSubscriptionPlanId("PRO");
            u.setCreatedAt(Instant.parse("2026-01-01T00:00:00Z"));
            u.setUpdatedAt(Instant.parse("2026-01-02T00:00:00Z"));
            return u;
        }

        @Test
        @DisplayName("ApiResponse factories; JSON omits nulls")
        void apiResponse() throws Exception {
            ApiResponse<String> ok = ApiResponse.success("d");
            assertTrue(ok.isSuccess());
            assertNull(ok.getMessage());
            assertEquals("m", ApiResponse.success("d", "m").getMessage());
            assertEquals(2, ApiResponse.success("d", new PaginationInfo(2, 10, 0)).getPagination().getPage());
            ApiResponse<Object> err = ApiResponse.error("CODE", "msg");
            assertFalse(err.isSuccess());
            assertEquals("CODE", err.getError());
            assertEquals("msg", err.getMessage());

            JsonNode json = mapper.readTree(mapper.writeValueAsString(ApiResponse.error("boom")));
            assertEquals(Set.of("success", "error"), Set.copyOf(iter(json.fieldNames())));
        }

        private List<String> iter(java.util.Iterator<String> it) {
            List<String> out = new java.util.ArrayList<>();
            it.forEachRemaining(out::add);
            return out;
        }

        @Test
        @DisplayName("PaginationInfo computes totalPages with ceiling")
        void pagination() {
            assertEquals(0, new PaginationInfo(1, 20, 0).getTotalPages());
            assertEquals(1, new PaginationInfo(1, 20, 20).getTotalPages());
            assertEquals(2, new PaginationInfo(1, 20, 21).getTotalPages());
        }

        @Test
        @DisplayName("UserResponse maps every field; JSON uses 'verified' and ISO dates; usage only when requested")
        void userResponse() throws Exception {
            UserResponse r = UserResponse.fromEntity(user());
            assertEquals("u1", r.getId());
            assertEquals("Jane", r.getName());
            assertEquals("+919876543210", r.getPhone());
            assertTrue(r.isVerified());
            assertEquals(UserStatus.ACTIVE, r.getStatus());
            assertEquals("PRO", r.getSubscriptionPlanId());
            assertNull(r.getMonthlyUsage());

            JsonNode json = mapper.readTree(mapper.writeValueAsString(r));
            assertTrue(json.get("verified").asBoolean());
            assertEquals("2026-01-01T00:00:00Z", json.get("createdAt").asText());
            assertFalse(json.has("monthlyUsage"));

            assertEquals(0, UserResponse.fromEntityWithUsage(user(), List.of()).getMonthlyUsage().size());
        }

        @Test
        @DisplayName("Usage responses: check/consume/from-entity/default (limited & unlimited)")
        void usageResponses() {
            UsageCheckResponse c = UsageCheckResponse.from(10, 4, 6);
            assertTrue(c.isAllowed());
            assertEquals(6, c.getRemaining());
            assertFalse(UsageCheckResponse.from(10, 4, 7).isAllowed());
            assertTrue(UsageCheckResponse.from(-1, 4, 999).isAllowed());

            UsageConsumeResponse s = UsageConsumeResponse.from(10, 12);
            assertTrue(s.isSuccess());
            assertEquals(0, s.getRemaining());
            assertEquals(-1, UsageConsumeResponse.from(-1, 5).getRemaining());

            UserMonthlyUsage m = new UserMonthlyUsage();
            m.setId("m");
            m.setYear(2026);
            m.setMonth(3);
            m.setMonthlyLimit(10);
            m.setUtilised(3);
            UsageResponse fromEntity = UsageResponse.fromEntity(m);
            assertNull(fromEntity.getUserId(), "no user and no userId column value");
            assertEquals(7, fromEntity.getRemaining());

            UsageResponse def = UsageResponse.defaultUsage("u", 2026, 3, 0);
            assertEquals(0, def.getRemaining());
            assertFalse(def.isUnlimited());
        }

        @Test
        @DisplayName("Group / membership / invitation responses")
        void groupResponses() {
            UserGroup parent = new UserGroup();
            parent.setId("p");
            parent.setName("P");
            UserGroup g = new UserGroup();
            g.setId("g");
            g.setName("G");
            g.setParentGroup(parent);
            g.setCreatedBy("creator");

            GroupResponse plain = GroupResponse.fromEntity(g);
            assertNull(plain.getParentGroup());
            assertEquals("creator", plain.getCreatedBy());
            assertEquals("p", GroupResponse.fromEntityWithParent(g).getParentGroup().getId());
            assertNull(GroupResponse.fromEntityWithParent(parent).getParentGroup());
            assertEquals(4, GroupResponse.fromEntityWithChildCount(g, 4).get_count().getChildGroups());

            User u = user();
            UserGroupMembership m = new UserGroupMembership();
            m.setId("m");
            m.setGroup(g);
            m.setUser(u);
            m.setAction(GroupMembershipAction.ADDED);
            MembershipResponse mr = MembershipResponse.fromEntityWithUser(m);
            assertEquals("u1", mr.getUserId());
            assertEquals("g", mr.getGroupId());
            assertEquals("Jane", mr.getUser().getName());
            assertEquals("ACTIVE", mr.getUser().getStatus());
            UserGroupMembership bare = new UserGroupMembership();
            bare.setAction(GroupMembershipAction.REMOVED);
            assertNull(MembershipResponse.fromEntityWithUser(bare).getUser());

            Invitation inv = new Invitation();
            inv.setId("i");
            inv.setGroup(g);
            inv.setIdentifier("+91");
            inv.setIdentifierType(Invitation.IdentifierType.PHONE);
            inv.setStatus(InvitationStatus.PENDING);
            InvitationResponse ir = InvitationResponse.fromEntityWithGroup(inv);
            assertEquals("G", ir.getGroupName());
            assertEquals("PHONE", ir.getIdentifierType());
            assertNull(InvitationResponse.fromEntity(inv).getGroupName());
        }

        @Test
        @DisplayName("Bulk response counters and detail lists stay in sync")
        void bulkResponses() {
            BulkAddUsersResponse b = new BulkAddUsersResponse();
            b.addAddedUser(new UserResponse(), new MembershipResponse());
            b.addAlreadyMember(new UserResponse(), "already");
            b.addCreatedUser(new UserResponse(), true);
            b.addInvitedUser(new InvitationResponse());
            b.addSkippedUser("+91", "why");
            assertEquals(1, b.getAdded());
            assertEquals(1, b.getAlreadyMembers());
            assertEquals(1, b.getCreated());
            assertEquals(1, b.getInvited());
            assertEquals(1, b.getDetails().getSkipped().size());
            assertTrue(b.getDetails().getCreated().get(0).isVerified());

            BulkAddUsersToGroupsResponse many = new BulkAddUsersToGroupsResponse();
            many.addGroupResult(BulkAddUsersToGroupsResponse.GroupResult.success("g", "G", b));
            many.addGroupResult(BulkAddUsersToGroupsResponse.GroupResult.failure("h", "nope"));
            assertEquals(2, many.getTotalGroupsProcessed());
            assertEquals(1, many.getSuccessfulGroups());
            assertEquals(1, many.getFailedGroups());

            OnboardUserResponse o = new OnboardUserResponse(new UserResponse(), true);
            o.addResolvedInvitation(OnboardUserResponse.ResolvedInvitation.success("i", "g", "G", "by"));
            o.addResolvedInvitation(OnboardUserResponse.ResolvedInvitation.failure("j", "h", "err"));
            assertEquals(2, o.getInvitationsResolved());
            assertTrue(o.getResolvedInvitations().get(0).isMembershipCreated());
            assertEquals("err", o.getResolvedInvitations().get(1).getError());
        }

        @Test
        @DisplayName("Context invitation, alias, display info, resolve-or-create JSON shapes")
        void miscResponses() throws Exception {
            ContextInvitation ci = new ContextInvitation();
            ci.setId("c");
            ci.setContextType(ContextType.AGREEMENT);
            ci.setChannel(InvitationChannel.EMAIL);
            ContextInvitationResponse cr = ContextInvitationResponse.fromEntity(ci);
            assertEquals("AGREEMENT", cr.getContextType());
            assertEquals("EMAIL", cr.getChannel());
            assertEquals("PENDING", cr.getStatus());

            ContactAlias a = new ContactAlias();
            a.setId("a");
            a.setTargetUserId("t");
            a.setAliasName("Mom");
            assertEquals("Mom", ContactAliasResponse.fromEntity(a).getAliasName());

            JsonNode info = mapper.readTree(mapper.writeValueAsString(
                    new BatchResolveResponse(Map.of("u", new UserDisplayInfo("Jane", true, "Mom")))));
            assertEquals("Jane", info.at("/users/u/canonicalName").asText());
            assertTrue(info.at("/users/u/verified").asBoolean());
            assertEquals("Mom", info.at("/users/u/viewerAlias").asText());

            JsonNode roc = mapper.readTree(mapper.writeValueAsString(new ResolveOrCreateUserResponse("u", true, false)));
            assertEquals("u", roc.get("userId").asText());
            assertTrue(roc.get("isVerified").asBoolean());
            assertFalse(roc.get("isNew").asBoolean());

            // client-facing resolve response carries only the userId
            JsonNode slim = mapper.readTree(mapper.writeValueAsString(new ResolvedUserResponse("u")));
            assertEquals("u", slim.get("userId").asText());
            assertEquals(1, slim.size());
        }
    }
}
