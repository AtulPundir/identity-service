package com.myapp.identityservice.unit;

import com.myapp.identityservice.client.NotificationServiceClient;
import com.myapp.identityservice.domain.ContextInvitation;
import com.myapp.identityservice.domain.ContextInvitation.ContextInvitationStatus;
import com.myapp.identityservice.domain.ContextInvitation.ContextType;
import com.myapp.identityservice.domain.ContextInvitation.InvitationChannel;
import com.myapp.identityservice.domain.User;
import com.myapp.identityservice.dto.request.CreateContextInvitationRequest;
import com.myapp.identityservice.dto.response.ContextInvitationResponse;
import com.myapp.identityservice.event.EventPublisher;
import com.myapp.identityservice.exception.BadRequestException;
import com.myapp.identityservice.exception.ConflictException;
import com.myapp.identityservice.exception.NotFoundException;
import com.myapp.identityservice.repository.ContextInvitationRepository;
import com.myapp.identityservice.repository.UserRepository;
import com.myapp.identityservice.service.ContextInvitationService;
import com.myapp.identityservice.util.CuidGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ContextInvitationServiceTest {

    @Mock
    private ContextInvitationRepository invitationRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private CuidGenerator cuidGenerator;
    @Mock
    private EventPublisher eventPublisher;
    @Mock
    private NotificationServiceClient notificationServiceClient;

    private ContextInvitationService service;

    private User inviter;
    private User target;

    @BeforeEach
    void setUp() {
        service = new ContextInvitationService(invitationRepository, userRepository, cuidGenerator,
                eventPublisher, notificationServiceClient);
        ReflectionTestUtils.setField(service, "expiryDays", 30);

        inviter = user("inviter", "Alice", "+911111111111", "alice@example.com");
        target = user("target", "Bob", "+912222222222", "bob@example.com");
    }

    private static User user(String id, String name, String phone, String email) {
        User u = new User();
        u.setId(id);
        u.setName(name);
        u.setPhone(phone);
        u.setEmail(email);
        return u;
    }

    private static CreateContextInvitationRequest createRequest(ContextType type) {
        CreateContextInvitationRequest r = new CreateContextInvitationRequest();
        r.setTargetUserId("target");
        r.setContextType(type);
        r.setContextId("ctx-1");
        r.setChannel(InvitationChannel.SMS);
        r.setAliasName("Goa Trip");
        r.setMessage("Join us");
        return r;
    }

    private static ContextInvitation invitation(ContextType type, ContextInvitationStatus status) {
        ContextInvitation inv = new ContextInvitation();
        inv.setId("inv-1");
        inv.setInvitedBy("inviter");
        inv.setTargetUserId("target");
        inv.setContextType(type);
        inv.setContextId("ctx-1");
        inv.setContextRole("MEMBER");
        inv.setChannel(InvitationChannel.IN_APP);
        inv.setStatus(status);
        inv.setAliasName("Goa Trip");
        inv.setExpiresAt(Instant.now().plus(Duration.ofDays(1)));
        return inv;
    }

    @Nested
    @DisplayName("createInvitation")
    class CreateTests {

        private void stubHappyPath() {
            lenient().when(userRepository.findById("target")).thenReturn(Optional.of(target));
            lenient().when(userRepository.findById("inviter")).thenReturn(Optional.of(inviter));
            lenient().when(cuidGenerator.generate()).thenReturn("inv-1");
            lenient().when(invitationRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        }

        @Test
        @DisplayName("Creates a PENDING invitation with defaults and notifies the invitee")
        void shouldCreateInvitation() {
            stubHappyPath();

            ContextInvitationResponse result = service.createInvitation("inviter", createRequest(ContextType.TRIP));

            assertEquals("inv-1", result.getId());
            assertEquals("inviter", result.getInvitedBy());
            assertEquals("target", result.getTargetUserId());
            assertEquals("TRIP", result.getContextType());
            assertEquals("ctx-1", result.getContextId());
            assertEquals("MEMBER", result.getContextRole());
            assertEquals("SMS", result.getChannel());
            assertEquals("PENDING", result.getStatus());
            assertEquals("Goa Trip", result.getAliasName());
            assertEquals("Join us", result.getMessage());
            long days = Duration.between(Instant.now(), result.getExpiresAt()).toDays();
            assertTrue(days >= 29 && days <= 30, "expiry ~30 days, was " + days);
            verify(notificationServiceClient).sendInvitationCreated(
                    "+912222222222", "bob@example.com", "Alice", "TRIP", "Goa Trip", "Join us");
        }

        @Test
        @DisplayName("Uses an explicit context role when provided")
        void shouldUseExplicitRole() {
            stubHappyPath();
            CreateContextInvitationRequest r = createRequest(ContextType.COLLABORATION);
            r.setContextRole("EDITOR");

            assertEquals("EDITOR", service.createInvitation("inviter", r).getContextRole());
        }

        @Test
        @DisplayName("Rejects an unknown target user")
        void shouldRejectUnknownTarget() {
            when(userRepository.findById("target")).thenReturn(Optional.empty());

            NotFoundException ex = assertThrows(NotFoundException.class,
                    () -> service.createInvitation("inviter", createRequest(ContextType.TRIP)));
            assertEquals("Target user not found: target", ex.getMessage());
            verify(invitationRepository, never()).save(any());
        }

        @Test
        @DisplayName("Rejects a duplicate PENDING invitation for the same context")
        void shouldRejectDuplicatePending() {
            when(userRepository.findById("target")).thenReturn(Optional.of(target));
            when(invitationRepository.existsByTargetUserIdAndContextTypeAndContextIdAndStatus(
                    "target", ContextType.TRIP, "ctx-1", ContextInvitationStatus.PENDING)).thenReturn(true);

            ConflictException ex = assertThrows(ConflictException.class,
                    () -> service.createInvitation("inviter", createRequest(ContextType.TRIP)));
            assertEquals("A pending invitation already exists for this user in this context", ex.getMessage());
        }

        @Test
        @DisplayName("Rejects a duplicate when an invitation is awaiting user action")
        void shouldRejectDuplicateAwaitingAction() {
            when(userRepository.findById("target")).thenReturn(Optional.of(target));
            when(invitationRepository.existsByTargetUserIdAndContextTypeAndContextIdAndStatus(
                    "target", ContextType.AGREEMENT, "ctx-1", ContextInvitationStatus.PENDING)).thenReturn(false);
            when(invitationRepository.existsByTargetUserIdAndContextTypeAndContextIdAndStatus(
                    "target", ContextType.AGREEMENT, "ctx-1", ContextInvitationStatus.PENDING_USER_ACTION)).thenReturn(true);

            ConflictException ex = assertThrows(ConflictException.class,
                    () -> service.createInvitation("inviter", createRequest(ContextType.AGREEMENT)));
            assertEquals("An invitation for this user in this context is already awaiting user action", ex.getMessage());
        }

        @Test
        @DisplayName("Inviter without a profile is named 'Someone' in the notification")
        void shouldUseSomeoneWhenInviterMissing() {
            stubHappyPath();
            when(userRepository.findById("inviter")).thenReturn(Optional.empty());

            service.createInvitation("inviter", createRequest(ContextType.TRIP));

            verify(notificationServiceClient).sendInvitationCreated(
                    anyString(), anyString(), eq("Someone"), anyString(), anyString(), anyString());
        }

        @Test
        @DisplayName("Notification is skipped if the target disappeared, and failures never break creation")
        void shouldTolerateNotificationProblems() {
            stubHappyPath();
            when(userRepository.findById("target")).thenReturn(Optional.of(target), Optional.empty());

            assertDoesNotThrow(() -> service.createInvitation("inviter", createRequest(ContextType.TRIP)));
            verifyNoInteractions(notificationServiceClient);

            when(userRepository.findById("target")).thenReturn(Optional.of(target));
            doThrow(new RuntimeException("sms down")).when(notificationServiceClient)
                    .sendInvitationCreated(any(), any(), any(), any(), any(), any());
            assertDoesNotThrow(() -> service.createInvitation("inviter", createRequest(ContextType.TRIP)));
        }
    }

    @Nested
    @DisplayName("accept / reject")
    class ResolveTests {

        @Test
        @DisplayName("Accept: marks ACCEPTED, publishes INVITATION_ACCEPTED with the target's name, notifies inviter")
        void shouldAccept() {
            ContextInvitation inv = invitation(ContextType.TRIP, ContextInvitationStatus.PENDING);
            when(invitationRepository.findById("inv-1")).thenReturn(Optional.of(inv));
            when(invitationRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findById("target")).thenReturn(Optional.of(target));
            when(userRepository.findById("inviter")).thenReturn(Optional.of(inviter));

            ContextInvitationResponse result = service.acceptInvitation("inv-1", "target");

            assertEquals("ACCEPTED", result.getStatus());
            assertNotNull(result.getResolvedAt());
            verify(eventPublisher).publishInvitationAccepted(
                    "inv-1", "target", "TRIP", "ctx-1", "MEMBER", "Bob", "inviter");
            verify(notificationServiceClient).sendInvitationAccepted(
                    "+911111111111", "alice@example.com", "Bob", "TRIP", "Goa Trip");
        }

        @Test
        @DisplayName("Accept: an invitation awaiting user action can be accepted")
        void shouldAcceptPendingUserAction() {
            ContextInvitation inv = invitation(ContextType.EXPENSE_GROUP, ContextInvitationStatus.PENDING_USER_ACTION);
            when(invitationRepository.findById("inv-1")).thenReturn(Optional.of(inv));
            when(invitationRepository.save(any())).thenAnswer(i -> i.getArgument(0));

            assertEquals("ACCEPTED", service.acceptInvitation("inv-1", "target").getStatus());
        }

        @Test
        @DisplayName("Accept: display name falls back to the invitation alias; invitee name to alias, then 'Someone'")
        void shouldFallbackNames() {
            ContextInvitation inv = invitation(ContextType.TRIP, ContextInvitationStatus.PENDING);
            when(invitationRepository.findById("inv-1")).thenReturn(Optional.of(inv));
            when(invitationRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findById("target")).thenReturn(Optional.empty());
            when(userRepository.findById("inviter")).thenReturn(Optional.of(inviter));

            service.acceptInvitation("inv-1", "target");

            verify(eventPublisher).publishInvitationAccepted(any(), any(), any(), any(), any(), eq("Goa Trip"), any());
            verify(notificationServiceClient).sendInvitationAccepted(any(), any(), eq("Goa Trip"), any(), any());

            ContextInvitation noAlias = invitation(ContextType.TRIP, ContextInvitationStatus.PENDING);
            noAlias.setAliasName(null);
            when(invitationRepository.findById("inv-2")).thenReturn(Optional.of(noAlias));
            service.acceptInvitation("inv-2", "target");
            verify(eventPublisher).publishInvitationAccepted(any(), any(), any(), any(), any(), isNull(), any());
            verify(notificationServiceClient).sendInvitationAccepted(any(), any(), eq("Someone"), any(), isNull());
        }

        @Test
        @DisplayName("Accept: event and notification failures do not fail the acceptance; missing inviter skips notification")
        void shouldTolerateSideEffectFailures() {
            ContextInvitation inv = invitation(ContextType.TRIP, ContextInvitationStatus.PENDING);
            when(invitationRepository.findById("inv-1")).thenReturn(Optional.of(inv));
            when(invitationRepository.save(any())).thenAnswer(i -> i.getArgument(0));
            when(userRepository.findById("inviter")).thenReturn(Optional.empty());
            doThrow(new RuntimeException("outbox down")).when(eventPublisher)
                    .publishInvitationAccepted(any(), any(), any(), any(), any(), any(), any());

            assertEquals("ACCEPTED", service.acceptInvitation("inv-1", "target").getStatus());
            verifyNoInteractions(notificationServiceClient);
        }

        @Test
        @DisplayName("Accept/Reject: unknown invitation -> NotFound")
        void shouldRejectUnknownInvitation() {
            when(invitationRepository.findById("x")).thenReturn(Optional.empty());

            assertEquals("Invitation not found: x",
                    assertThrows(NotFoundException.class, () -> service.acceptInvitation("x", "target")).getMessage());
            assertThrows(NotFoundException.class, () -> service.rejectInvitation("x", "target"));
        }

        @Test
        @DisplayName("Accept/Reject: only the target user may resolve (null user too)")
        void shouldRejectWrongUser() {
            ContextInvitation inv = invitation(ContextType.TRIP, ContextInvitationStatus.PENDING);
            when(invitationRepository.findById("inv-1")).thenReturn(Optional.of(inv));

            assertEquals("You are not the target of this invitation",
                    assertThrows(BadRequestException.class, () -> service.acceptInvitation("inv-1", "intruder")).getMessage());
            assertThrows(BadRequestException.class, () -> service.rejectInvitation("inv-1", "intruder"));
            assertThrows(BadRequestException.class, () -> service.acceptInvitation("inv-1", null));
            verify(invitationRepository, never()).save(any());
        }

        @Test
        @DisplayName("Accept/Reject: expired invitation")
        void shouldRejectExpired() {
            ContextInvitation inv = invitation(ContextType.TRIP, ContextInvitationStatus.PENDING);
            inv.setExpiresAt(Instant.now().minusSeconds(5));
            when(invitationRepository.findById("inv-1")).thenReturn(Optional.of(inv));

            assertEquals("This invitation has expired",
                    assertThrows(BadRequestException.class, () -> service.acceptInvitation("inv-1", "target")).getMessage());
            assertEquals("This invitation has expired",
                    assertThrows(BadRequestException.class, () -> service.rejectInvitation("inv-1", "target")).getMessage());
        }

        @ParameterizedTest(name = "{0}")
        @EnumSource(value = ContextInvitationStatus.class, names = {"ACCEPTED", "REJECTED", "EXPIRED", "CANCELLED"})
        @DisplayName("Accept/Reject: already-resolved invitation")
        void shouldRejectResolved(ContextInvitationStatus status) {
            ContextInvitation inv = invitation(ContextType.TRIP, status);
            when(invitationRepository.findById("inv-1")).thenReturn(Optional.of(inv));

            assertEquals("This invitation has already been resolved",
                    assertThrows(BadRequestException.class, () -> service.acceptInvitation("inv-1", "target")).getMessage());
            assertThrows(BadRequestException.class, () -> service.rejectInvitation("inv-1", "target"));
        }

        @Test
        @DisplayName("Reject: marks REJECTED without publishing events or notifications")
        void shouldReject() {
            ContextInvitation inv = invitation(ContextType.TRIP, ContextInvitationStatus.PENDING);
            when(invitationRepository.findById("inv-1")).thenReturn(Optional.of(inv));
            when(invitationRepository.save(any())).thenAnswer(i -> i.getArgument(0));

            ContextInvitationResponse result = service.rejectInvitation("inv-1", "target");

            assertEquals("REJECTED", result.getStatus());
            assertNotNull(result.getResolvedAt());
            verifyNoInteractions(eventPublisher, notificationServiceClient);
        }
    }

    @Nested
    @DisplayName("queries, expiry and auto-accept")
    class OtherTests {

        @Test
        @DisplayName("getMyPendingInvitations maps actionable invitations")
        void shouldListActionable() {
            when(invitationRepository.findActionableByUserId(eq("target"), any()))
                    .thenReturn(List.of(invitation(ContextType.TRIP, ContextInvitationStatus.PENDING),
                            invitation(ContextType.AGREEMENT, ContextInvitationStatus.PENDING_USER_ACTION)));

            List<ContextInvitationResponse> result = service.getMyPendingInvitations("target");

            assertEquals(2, result.size());
            assertEquals("PENDING_USER_ACTION", result.get(1).getStatus());
        }

        @Test
        @DisplayName("expireOverdueInvitations returns the repository count (0 and >0)")
        void shouldExpire() {
            when(invitationRepository.expireOverdueInvitations(any())).thenReturn(3, 0);

            assertEquals(3, service.expireOverdueInvitations());
            assertEquals(0, service.expireOverdueInvitations());
        }

        @Test
        @DisplayName("autoAccept: TRIP/COLLABORATION accepted; EXPENSE_GROUP/AGREEMENT move to PENDING_USER_ACTION")
        void shouldApplyAcceptancePolicy() {
            ContextInvitation trip = invitation(ContextType.TRIP, ContextInvitationStatus.PENDING);
            ContextInvitation collab = invitation(ContextType.COLLABORATION, ContextInvitationStatus.PENDING);
            collab.setId("inv-collab");
            ContextInvitation expense = invitation(ContextType.EXPENSE_GROUP, ContextInvitationStatus.PENDING);
            expense.setId("inv-exp");
            ContextInvitation agreement = invitation(ContextType.AGREEMENT, ContextInvitationStatus.PENDING);
            agreement.setId("inv-agr");
            when(invitationRepository.findPendingByUserId(eq("target"), any()))
                    .thenReturn(List.of(trip, collab, expense, agreement));
            when(userRepository.findById("target")).thenReturn(Optional.of(target));

            List<ContextInvitation> accepted = service.autoAcceptPendingInvitations("target");

            assertEquals(List.of(trip, collab), accepted);
            assertEquals(ContextInvitationStatus.ACCEPTED, trip.getStatus());
            assertEquals(ContextInvitationStatus.ACCEPTED, collab.getStatus());
            assertEquals(ContextInvitationStatus.PENDING_USER_ACTION, expense.getStatus());
            assertEquals(ContextInvitationStatus.PENDING_USER_ACTION, agreement.getStatus());
            assertNull(expense.getResolvedAt());
            verify(invitationRepository, times(4)).save(any());
            verify(eventPublisher).publishInvitationAccepted(eq("inv-1"), eq("target"), eq("TRIP"), any(), any(), eq("Bob"), any());
            verify(eventPublisher).publishInvitationAccepted(eq("inv-collab"), any(), eq("COLLABORATION"), any(), any(), any(), any());
            verify(eventPublisher).publishPendingUserAction("inv-exp", "target", "EXPENSE_GROUP", "ctx-1");
            verify(eventPublisher).publishPendingUserAction("inv-agr", "target", "AGREEMENT", "ctx-1");
        }

        @Test
        @DisplayName("autoAccept: PENDING_USER_ACTION event failure is swallowed")
        void shouldSwallowPendingActionFailure() {
            ContextInvitation expense = invitation(ContextType.EXPENSE_GROUP, ContextInvitationStatus.PENDING);
            when(invitationRepository.findPendingByUserId(eq("target"), any())).thenReturn(List.of(expense));
            doThrow(new RuntimeException("down")).when(eventPublisher).publishPendingUserAction(any(), any(), any(), any());

            assertTrue(service.autoAcceptPendingInvitations("target").isEmpty());
            assertEquals(ContextInvitationStatus.PENDING_USER_ACTION, expense.getStatus());
        }

        @Test
        @DisplayName("autoAccept: nothing pending -> empty list")
        void shouldHandleNothingPending() {
            when(invitationRepository.findPendingByUserId(eq("target"), any())).thenReturn(List.of());

            assertTrue(service.autoAcceptPendingInvitations("target").isEmpty());
            verifyNoInteractions(eventPublisher);
        }

        @Test
        @DisplayName("Saved invitation passed to repository carries the generated id")
        void shouldUseGeneratedId() {
            when(userRepository.findById("target")).thenReturn(Optional.of(target));
            when(cuidGenerator.generate()).thenReturn("generated");
            when(invitationRepository.save(any())).thenAnswer(i -> i.getArgument(0));

            service.createInvitation("inviter", createRequest(ContextType.TRIP));

            ArgumentCaptor<ContextInvitation> captor = ArgumentCaptor.forClass(ContextInvitation.class);
            verify(invitationRepository).save(captor.capture());
            assertEquals("generated", captor.getValue().getId());
        }
    }
}
