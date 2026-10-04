package com.myapp.identityservice.unit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.myapp.identityservice.client.WowServiceClient;
import com.myapp.identityservice.domain.OutboundEvent;
import com.myapp.identityservice.domain.OutboundEvent.EventStatus;
import com.myapp.identityservice.event.KafkaEventPublisher;
import com.myapp.identityservice.event.OutboxCleanupJob;
import com.myapp.identityservice.event.OutboxEventPoller;
import com.myapp.identityservice.event.OutboxEventPublisher;
import com.myapp.identityservice.repository.OutboundEventRepository;
import com.myapp.identityservice.util.CuidGenerator;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EventPublishingTest {

    @Mock
    private OutboundEventRepository repository;
    @Mock
    private CuidGenerator cuidGenerator;
    @Mock
    private WowServiceClient wowServiceClient;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private Map<String, String> payloadOf(OutboundEvent e) throws Exception {
        return objectMapper.readValue(e.getPayload(), new com.fasterxml.jackson.core.type.TypeReference<>() {});
    }

    @Nested
    @DisplayName("OutboxEventPublisher")
    class OutboxPublisherTests {

        private OutboxEventPublisher publisher;
        private final ArgumentCaptor<OutboundEvent> saved = ArgumentCaptor.forClass(OutboundEvent.class);

        @BeforeEach
        void setUp() {
            publisher = new OutboxEventPublisher(repository, cuidGenerator, objectMapper);
            lenient().when(cuidGenerator.generate()).thenReturn("evt-id");
        }

        @Test
        @DisplayName("INVITATION_ACCEPTED: deterministic eventId INV_ACC:{id}, full payload, PENDING")
        void invitationAccepted() throws Exception {
            publisher.publishInvitationAccepted("inv", "u", "TRIP", "ctx", "EDITOR", "Bob", "alice");

            verify(repository).save(saved.capture());
            OutboundEvent e = saved.getValue();
            assertEquals("evt-id", e.getId());
            assertEquals("INVITATION_ACCEPTED", e.getEventType());
            assertEquals("INV_ACC:inv", e.getEventId());
            assertEquals(EventStatus.PENDING, e.getStatus());
            assertEquals(Map.of("invitationId", "inv", "targetUserId", "u", "contextType", "TRIP",
                    "contextId", "ctx", "contextRole", "EDITOR", "displayName", "Bob", "addedBy", "alice"), payloadOf(e));
        }

        @Test
        @DisplayName("INVITATION_ACCEPTED: null role/name/addedBy default to MEMBER/''/''")
        void invitationAcceptedDefaults() throws Exception {
            publisher.publishInvitationAccepted("inv", "u", "TRIP", "ctx", null, null, null);

            verify(repository).save(saved.capture());
            Map<String, String> p = payloadOf(saved.getValue());
            assertEquals("MEMBER", p.get("contextRole"));
            assertEquals("", p.get("displayName"));
            assertEquals("", p.get("addedBy"));
        }

        @Test
        @DisplayName("USER_NAME_UPDATED: eventId USR_UPD:{userId}:{updatedAtMillis}")
        void userNameUpdated() throws Exception {
            publisher.publishUserNameUpdated("u", "New Name", 1234L);

            verify(repository).save(saved.capture());
            assertEquals("USR_UPD:u:1234", saved.getValue().getEventId());
            assertEquals(Map.of("userId", "u", "newDisplayName", "New Name"), payloadOf(saved.getValue()));
        }

        @Test
        @DisplayName("PENDING_USER_ACTION: eventId PUA:{invitationId}")
        void pendingUserAction() throws Exception {
            publisher.publishPendingUserAction("inv", "u", "AGREEMENT", "ctx");

            verify(repository).save(saved.capture());
            assertEquals("PENDING_USER_ACTION", saved.getValue().getEventType());
            assertEquals("PUA:inv", saved.getValue().getEventId());
            assertEquals("AGREEMENT", payloadOf(saved.getValue()).get("contextType"));
        }

        @Test
        @DisplayName("USER_ID_MIGRATED: eventId UID_MIG:{old}:{new}")
        void userIdMigrated() throws Exception {
            publisher.publishUserIdMigrated("old", "new");

            verify(repository).save(saved.capture());
            assertEquals("UID_MIG:old:new", saved.getValue().getEventId());
            assertEquals(Map.of("oldUserId", "old", "newUserId", "new"), payloadOf(saved.getValue()));
        }

        @Test
        @DisplayName("Required fields that are null fail fast (Map.of) instead of storing a broken event")
        void nullRequiredField() {
            assertThrows(NullPointerException.class, () -> publisher.publishUserNameUpdated("u", null, 1L));
            verify(repository, never()).save(any());
        }

        @Test
        @DisplayName("Serialization failure is wrapped in RuntimeException")
        void serializationFailure() throws Exception {
            ObjectMapper broken = mock(ObjectMapper.class);
            when(broken.writeValueAsString(any())).thenThrow(new JsonProcessingException("nope") {});
            OutboxEventPublisher p = new OutboxEventPublisher(repository, cuidGenerator, broken);

            RuntimeException ex = assertThrows(RuntimeException.class, () -> p.publishUserIdMigrated("a", "b"));
            assertEquals("Failed to serialize outbound event payload", ex.getMessage());
            verify(repository, never()).save(any());
        }
    }

    @Nested
    @DisplayName("OutboxEventPoller")
    class PollerTests {

        private OutboxEventPoller poller;
        private SimpleMeterRegistry meters;

        @BeforeEach
        void setUp() {
            meters = new SimpleMeterRegistry();
            poller = new OutboxEventPoller(repository, wowServiceClient, objectMapper, meters);
            ReflectionTestUtils.setField(poller, "batchSize", 50);
            ReflectionTestUtils.setField(poller, "failureThreshold", 3);
            ReflectionTestUtils.setField(poller, "cooldownSeconds", 60L);
        }

        private OutboundEvent event(String type, String eventId, String payload) {
            OutboundEvent e = new OutboundEvent();
            e.setId(eventId);
            e.setEventType(type);
            e.setEventId(eventId);
            e.setPayload(payload);
            return e;
        }

        private void queue(OutboundEvent... events) {
            when(repository.findEventsToDeliver(any(Instant.class), any(Pageable.class)))
                    .thenReturn(new ArrayList<>(List.of(events)));
        }

        @Test
        @DisplayName("Nothing to deliver -> no calls")
        void empty() {
            when(repository.findEventsToDeliver(any(), any())).thenReturn(List.of());

            poller.pollAndDeliver();

            verifyNoInteractions(wowServiceClient);
            verify(repository, never()).save(any());
        }

        @Test
        @DisplayName("Requests a page of batchSize events")
        void usesBatchSize() {
            when(repository.findEventsToDeliver(any(), any())).thenReturn(List.of());
            poller.pollAndDeliver();

            ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
            verify(repository).findEventsToDeliver(any(), page.capture());
            assertEquals(50, page.getValue().getPageSize());
            assertEquals(0, page.getValue().getPageNumber());
        }

        @Test
        @DisplayName("Routes each event type to wow-service with its eventId and marks DELIVERED")
        void routesEventTypes() {
            OutboundEvent acc = event("INVITATION_ACCEPTED", "INV_ACC:i",
                    "{\"invitationId\":\"i\",\"targetUserId\":\"u\",\"contextType\":\"TRIP\",\"contextId\":\"c\","
                            + "\"contextRole\":\"MEMBER\",\"displayName\":\"Bob\",\"addedBy\":\"a\"}");
            OutboundEvent name = event("USER_NAME_UPDATED", "USR_UPD:u:1", "{\"userId\":\"u\",\"newDisplayName\":\"N\"}");
            OutboundEvent mig = event("USER_ID_MIGRATED", "UID_MIG:o:n", "{\"oldUserId\":\"o\",\"newUserId\":\"n\"}");
            OutboundEvent pua = event("PENDING_USER_ACTION", "PUA:i", "{\"invitationId\":\"i\",\"targetUserId\":\"u\"}");
            queue(acc, name, mig, pua);

            poller.pollAndDeliver();

            verify(wowServiceClient).notifyInvitationAccepted("i", "u", "TRIP", "c", "MEMBER", "Bob", "a", "INV_ACC:i");
            verify(wowServiceClient).notifyUserNameUpdated("u", "N", "USR_UPD:u:1");
            verify(wowServiceClient).notifyUserIdMigrated("o", "n", "UID_MIG:o:n");
            verifyNoMoreInteractions(wowServiceClient);
            for (OutboundEvent e : List.of(acc, name, mig, pua)) {
                assertEquals(EventStatus.DELIVERED, e.getStatus(), e.getEventType());
            }
            verify(repository, times(4)).save(any());
        }

        @Test
        @DisplayName("Delivery failure -> FAILED with backoff, error recorded, saved")
        void deliveryFailure() {
            OutboundEvent name = event("USER_NAME_UPDATED", "e1", "{\"userId\":\"u\",\"newDisplayName\":\"N\"}");
            queue(name);
            doThrow(new RuntimeException("503")).when(wowServiceClient).notifyUserNameUpdated(any(), any(), any());

            poller.pollAndDeliver();

            assertEquals(EventStatus.FAILED, name.getStatus());
            assertEquals(1, name.getRetryCount());
            assertEquals("503", name.getLastError());
            assertTrue(name.getNextRetryAt().isAfter(Instant.now()));
            verify(repository).save(name);
        }

        @Test
        @DisplayName("Unknown event type and malformed payload are treated as delivery failures")
        void unknownTypeAndBadPayload() {
            OutboundEvent unknown = event("SOMETHING_ELSE", "e1", "{}");
            OutboundEvent bad = event("USER_NAME_UPDATED", "e2", "not-json");
            queue(unknown, bad);

            poller.pollAndDeliver();

            assertEquals(EventStatus.FAILED, unknown.getStatus());
            assertEquals("Unknown event type: SOMETHING_ELSE", unknown.getLastError());
            assertEquals(EventStatus.FAILED, bad.getStatus());
            verifyNoInteractions(wowServiceClient);
        }

        @Test
        @DisplayName("Last retry -> PERMANENTLY_FAILED and the metric is incremented once")
        void permanentFailure() {
            OutboundEvent e = event("SOMETHING_ELSE", "e1", "{}");
            e.setMaxRetries(1);
            queue(e);

            poller.pollAndDeliver();

            assertEquals(EventStatus.PERMANENTLY_FAILED, e.getStatus());
            assertEquals(1.0, meters.get("outbox.events.permanently_failed").counter().count());
        }

        @Test
        @DisplayName("Circuit breaker opens after N consecutive failures, stops the batch, and skips later polls")
        void circuitBreakerOpens() {
            OutboundEvent[] events = new OutboundEvent[5];
            for (int i = 0; i < 5; i++) events[i] = event("SOMETHING_ELSE", "e" + i, "{}");
            queue(events);

            poller.pollAndDeliver();

            verify(repository, times(3)).save(any());
            assertEquals(EventStatus.PENDING, events[3].getStatus(), "not attempted after the circuit opened");
            assertEquals(1.0, meters.get("outbox.circuit_breaker.opened").counter().count());

            poller.pollAndDeliver();
            verify(repository, times(1)).findEventsToDeliver(any(), any());
        }

        @Test
        @DisplayName("After cooldown, a success closes the circuit and resets the failure counter")
        void circuitBreakerRecovers() {
            OutboundEvent[] failing = new OutboundEvent[3];
            for (int i = 0; i < 3; i++) failing[i] = event("SOMETHING_ELSE", "f" + i, "{}");
            OutboundEvent ok = event("PENDING_USER_ACTION", "ok", "{}");
            when(repository.findEventsToDeliver(any(), any()))
                    .thenReturn(new ArrayList<>(List.of(failing)), new ArrayList<>(List.of(ok)));

            poller.pollAndDeliver();
            ReflectionTestUtils.setField(poller, "circuitOpenUntil", Instant.now().minus(Duration.ofSeconds(1)));
            poller.pollAndDeliver();

            assertEquals(EventStatus.DELIVERED, ok.getStatus());
            assertEquals(0, (int) ReflectionTestUtils.getField(poller, "consecutiveFailures"));
        }

        @Test
        @DisplayName("A success between failures resets the consecutive-failure count (circuit stays closed)")
        void successResetsCounter() {
            OutboundEvent f1 = event("SOMETHING_ELSE", "f1", "{}");
            OutboundEvent f2 = event("SOMETHING_ELSE", "f2", "{}");
            OutboundEvent ok = event("PENDING_USER_ACTION", "ok", "{}");
            OutboundEvent f3 = event("SOMETHING_ELSE", "f3", "{}");
            OutboundEvent f4 = event("SOMETHING_ELSE", "f4", "{}");
            queue(f1, f2, ok, f3, f4);

            poller.pollAndDeliver();

            verify(repository, times(5)).save(any());
            assertEquals(0.0, meters.get("outbox.circuit_breaker.opened").counter().count());
        }
    }

    @Nested
    @DisplayName("OutboxCleanupJob")
    class CleanupTests {

        @Test
        @DisplayName("Deletes DELIVERED events older than the retention window")
        void cleanup() {
            OutboxCleanupJob job = new OutboxCleanupJob(repository);
            ReflectionTestUtils.setField(job, "retentionDays", 30);
            when(repository.deleteDeliveredOlderThan(any())).thenReturn(7, 0);

            job.cleanupDeliveredEvents();
            job.cleanupDeliveredEvents();

            ArgumentCaptor<Instant> cutoff = ArgumentCaptor.forClass(Instant.class);
            verify(repository, times(2)).deleteDeliveredOlderThan(cutoff.capture());
            long days = Duration.between(cutoff.getValue(), Instant.now()).toDays();
            assertEquals(30, days);
        }
    }

    @Nested
    @DisplayName("KafkaEventPublisher")
    class KafkaTests {

        @Mock
        private KafkaTemplate<String, String> kafkaTemplate;

        private KafkaEventPublisher publisher;

        @BeforeEach
        void setUp() {
            publisher = new KafkaEventPublisher(kafkaTemplate, objectMapper);
        }

        @SuppressWarnings("unchecked")
        private void sendSucceeds() {
            when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                    .thenReturn(CompletableFuture.completedFuture(mock(SendResult.class)));
        }

        @Test
        @DisplayName("Publishes each event to its topic keyed for partition locality")
        void publishesToTopics() throws Exception {
            sendSucceeds();

            publisher.publishInvitationAccepted("i", "u", "TRIP", "ctx", null, null, null);
            publisher.publishUserNameUpdated("u", "N", 1L);
            publisher.publishPendingUserAction("i", "u", "AGREEMENT", "ctx");
            publisher.publishUserIdMigrated("o", "n");

            ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
            verify(kafkaTemplate).send(eq(KafkaEventPublisher.TOPIC_INVITATION_ACCEPTED), eq("ctx"), json.capture());
            Map<String, String> p = objectMapper.readValue(json.getValue(), new com.fasterxml.jackson.core.type.TypeReference<>() {});
            assertEquals("MEMBER", p.get("contextRole"));
            assertEquals("", p.get("displayName"));
            verify(kafkaTemplate).send(eq(KafkaEventPublisher.TOPIC_USER_NAME_UPDATED), eq("u"), anyString());
            verify(kafkaTemplate).send(eq(KafkaEventPublisher.TOPIC_PENDING_USER_ACTION), eq("u"), anyString());
            verify(kafkaTemplate).send(eq(KafkaEventPublisher.TOPIC_USER_ID_MIGRATED), eq("o"), anyString());
        }

        @Test
        @DisplayName("Async send failures are logged, not thrown")
        void asyncFailureIsLogged() {
            when(kafkaTemplate.send(anyString(), anyString(), anyString()))
                    .thenReturn(CompletableFuture.failedFuture(new RuntimeException("broker down")));

            assertDoesNotThrow(() -> {
                publisher.publishInvitationAccepted("i", "u", "TRIP", "ctx", "R", "D", "A");
                publisher.publishUserNameUpdated("u", "N", 1L);
                publisher.publishPendingUserAction("i", "u", "TRIP", "ctx");
                publisher.publishUserIdMigrated("o", "n");
            });
        }

        @Test
        @DisplayName("Serialization failures are logged and nothing is sent")
        void serializationFailure() throws Exception {
            ObjectMapper broken = mock(ObjectMapper.class);
            when(broken.writeValueAsString(any())).thenThrow(new JsonProcessingException("x") {});
            KafkaEventPublisher p = new KafkaEventPublisher(kafkaTemplate, broken);

            assertDoesNotThrow(() -> {
                p.publishInvitationAccepted("i", "u", "TRIP", "ctx", null, null, null);
                p.publishUserNameUpdated("u", "N", 1L);
                p.publishPendingUserAction("i", "u", "TRIP", "ctx");
                p.publishUserIdMigrated("o", "n");
            });
            verifyNoInteractions(kafkaTemplate);
        }
    }
}
