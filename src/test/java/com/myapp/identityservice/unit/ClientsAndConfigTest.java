package com.myapp.identityservice.unit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.myapp.identityservice.client.AuthServiceClient;
import com.myapp.identityservice.client.NotificationServiceClient;
import com.myapp.identityservice.client.WowServiceClient;
import com.myapp.identityservice.config.JacksonConfig;
import com.myapp.identityservice.config.KafkaProducerConfig;
import com.myapp.identityservice.config.OpenApiConfig;
import com.myapp.identityservice.controller.HealthController;
import com.sun.net.httpserver.HttpServer;
import io.swagger.v3.oas.models.OpenAPI;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClientsAndConfigTest {

    private final ObjectMapper mapper = new ObjectMapper();

    /** Captured request against the stub server. */
    record Captured(String method, String path, Map<String, List<String>> headers, String body) {
        String header(String name) {
            return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                    .findFirst().map(e -> e.getValue().get(0)).orElse(null);
        }
    }

    private HttpServer server;
    private final List<Captured> requests = new CopyOnWriteArrayList<>();
    private volatile int status = 200;
    private volatile String responseBody = "{}";

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(new Captured(exchange.getRequestMethod(), exchange.getRequestURI().getPath(),
                    Map.copyOf(exchange.getRequestHeaders()), body));
            byte[] out = responseBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length == 0 ? -1 : out.length);
            if (out.length > 0) exchange.getResponseBody().write(out);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private JsonNode json(Captured c) throws IOException {
        return mapper.readTree(c.body());
    }

    @Nested
    @DisplayName("AuthServiceClient")
    class AuthClientTests {

        @Test
        @DisplayName("POSTs identity to /internal/users/resolve-or-create and maps the data block")
        void shouldResolve() throws Exception {
            responseBody = "{\"success\":true,\"data\":{\"userId\":\"u1\",\"isVerified\":true,\"isNew\":false,"
                    + "\"phone\":\"+91\",\"email\":\"e@x.com\",\"name\":\"Jane\"}}";
            AuthServiceClient client = new AuthServiceClient(baseUrl());

            AuthServiceClient.ResolveOrCreateResponse r = client.resolveOrCreateUser("+919876543210", "PHONE", "Mom");

            assertEquals(new AuthServiceClient.ResolveOrCreateResponse("u1", true, false, "+91", "e@x.com", "Jane"), r);
            Captured c = requests.get(0);
            assertEquals("POST", c.method());
            assertEquals("/internal/users/resolve-or-create", c.path());
            assertEquals("+919876543210", json(c).get("identityKey").asText());
            assertEquals("PHONE", json(c).get("identityType").asText());
            assertEquals("Mom", json(c).get("name").asText());
        }

        @Test
        @DisplayName("Omits 'name' when null; missing booleans default to false")
        void shouldOmitNullName() throws Exception {
            responseBody = "{\"success\":true,\"data\":{\"userId\":\"u1\"}}";

            AuthServiceClient.ResolveOrCreateResponse r = new AuthServiceClient(baseUrl())
                    .resolveOrCreateUser("a@b.com", "EMAIL", null);

            assertFalse(json(requests.get(0)).has("name"));
            assertFalse(r.isVerified());
            assertFalse(r.isNew());
        }

        @Test
        @DisplayName("success=false, missing data, HTTP 5xx and unreachable host all raise RuntimeException")
        void shouldFailOnBadResponses() {
            AuthServiceClient client = new AuthServiceClient(baseUrl());

            responseBody = "{\"success\":false}";
            assertTrue(assertThrows(RuntimeException.class, () -> client.resolveOrCreateUser("k", "PHONE", null))
                    .getMessage().contains("unsuccessful"));

            responseBody = "{\"success\":true}";
            assertTrue(assertThrows(RuntimeException.class, () -> client.resolveOrCreateUser("k", "PHONE", null))
                    .getMessage().contains("missing data"));

            status = 500;
            responseBody = "{\"success\":false}";
            assertThrows(RuntimeException.class, () -> client.resolveOrCreateUser("key", "PHONE", null));

            AuthServiceClient dead = new AuthServiceClient("http://127.0.0.1:1");
            assertTrue(assertThrows(RuntimeException.class, () -> dead.resolveOrCreateUser("key", "PHONE", null))
                    .getMessage().startsWith("Failed to resolve/create user in auth-service"));
        }
    }

    @Nested
    @DisplayName("WowServiceClient")
    class WowClientTests {

        @Test
        @DisplayName("Delivers each event with X-API-Key and eventId")
        void shouldDeliverEvents() throws Exception {
            WowServiceClient client = new WowServiceClient(baseUrl(), "wow-key");

            client.notifyInvitationAccepted("i", "u", "TRIP", "c", null, null, null, "INV_ACC:i");
            client.notifyUserIdMigrated("o", "n", "UID_MIG:o:n");
            client.notifyUserNameUpdated("u", "N", null);

            assertEquals(3, requests.size());
            Captured acc = requests.get(0);
            assertEquals("/internal/events/invitation-accepted", acc.path());
            assertEquals("wow-key", acc.header("X-API-Key"));
            assertEquals("MEMBER", json(acc).get("contextRole").asText());
            assertEquals("", json(acc).get("displayName").asText());
            assertEquals("", json(acc).get("addedBy").asText());
            assertEquals("INV_ACC:i", json(acc).get("eventId").asText());
            assertEquals("/internal/events/user-id-migrated", requests.get(1).path());
            assertEquals("n", json(requests.get(1)).get("newUserId").asText());
            assertEquals("/internal/events/user-name-updated", requests.get(2).path());
            assertFalse(json(requests.get(2)).has("eventId"), "null eventId is omitted");
        }

        @Test
        @DisplayName("Non-2xx responses propagate so the outbox poller retries")
        void shouldPropagateErrors() {
            status = 503;
            WowServiceClient client = new WowServiceClient(baseUrl(), "k");

            assertThrows(RuntimeException.class, () -> client.notifyUserNameUpdated("u", "N", "e"));
            assertThrows(RuntimeException.class, () -> client.notifyUserIdMigrated("o", "n", "e"));
            assertThrows(RuntimeException.class,
                    () -> client.notifyInvitationAccepted("i", "u", "T", "c", "R", "D", "A", "e"));
        }
    }

    @Nested
    @DisplayName("NotificationServiceClient")
    class NotificationClientTests {

        @Test
        @DisplayName("Invitation created: SMS + EMAIL with friendly context type and empty defaults")
        void shouldSendInvitationCreated() throws Exception {
            NotificationServiceClient client = new NotificationServiceClient(baseUrl(), "notif-key");

            client.sendInvitationCreated("+919876543210", "bob@example.com", "Alice", "EXPENSE_GROUP", null, null);

            assertEquals(2, requests.size());
            JsonNode sms = json(requests.get(0));
            assertEquals("/internal/notifications/send", requests.get(0).path());
            assertEquals("notif-key", requests.get(0).header("X-API-Key"));
            assertEquals("INVITATION_CREATED_SMS", sms.get("templateKey").asText());
            assertEquals("SMS", sms.get("channel").asText());
            assertEquals("+919876543210", sms.get("recipient").asText());
            assertEquals("NORMAL", sms.get("priority").asText());
            assertTrue(sms.get("idempotencyKey").asText().startsWith("INV_CREATED_SMS:+919876543210:"));
            assertEquals("expense group", sms.at("/data/contextType").asText());
            assertEquals("", sms.at("/data/contextName").asText());
            assertEquals("", sms.at("/data/message").asText());
            assertEquals("Alice", sms.at("/data/inviterName").asText());
            assertEquals("INVITATION_CREATED_EMAIL", json(requests.get(1)).get("templateKey").asText());
        }

        @Test
        @DisplayName("Context type formatting for every type, unknown and null")
        void shouldFormatContextTypes() throws Exception {
            NotificationServiceClient client = new NotificationServiceClient(baseUrl(), "k");
            String[] types = {"TRIP", "collaboration", "AGREEMENT", "CUSTOM_THING", null};
            String[] expected = {"trip", "collaboration", "agreement", "custom_thing", ""};
            for (String t : types) client.sendInvitationAccepted("+911234567890", null, "Bob", t, "Ctx");

            for (int i = 0; i < types.length; i++) {
                assertEquals(expected[i], json(requests.get(i)).at("/data/contextType").asText());
                assertEquals("INVITATION_ACCEPTED_SMS", json(requests.get(i)).get("templateKey").asText());
            }
        }

        @Test
        @DisplayName("Skips channels without a recipient; accepted/verified notifications are SMS only")
        void shouldSkipMissingRecipients() throws Exception {
            NotificationServiceClient client = new NotificationServiceClient(baseUrl(), "k");

            client.sendInvitationCreated(null, "  ", "A", "TRIP", "c", "m");
            client.sendInvitationAccepted(" ", "inviter@example.com", "B", "TRIP", "c");
            client.sendUserVerified(null, "x@y.com", "C");
            assertTrue(requests.isEmpty());

            client.sendUserVerified("+911234567890", null, "C");
            assertEquals("USER_VERIFIED_SMS", json(requests.get(0)).get("templateKey").asText());
            assertEquals("C", json(requests.get(0)).at("/data/userName").asText());
        }

        @Test
        @DisplayName("Notification delivery is best effort: HTTP errors and unreachable service are swallowed")
        void shouldSwallowErrors() {
            status = 500;
            NotificationServiceClient client = new NotificationServiceClient(baseUrl(), "k");
            assertDoesNotThrow(() -> client.sendInvitationCreated("+91123", "a@b.c", "A", "TRIP", "c", "m"));

            NotificationServiceClient dead = new NotificationServiceClient("http://127.0.0.1:1", "k");
            assertDoesNotThrow(() -> dead.sendUserVerified("+911234567890", null, "C"));
            assertDoesNotThrow(() -> dead.sendInvitationAccepted("12", null, "B", "TRIP", "c"));
        }
    }

    @Nested
    @DisplayName("Config beans")
    class ConfigTests {

        @Test
        @DisplayName("JacksonConfig writes ISO-8601 instants")
        void jackson() throws Exception {
            ObjectMapper m = new JacksonConfig().objectMapper();
            assertEquals("\"2026-01-01T00:00:00Z\"", m.writeValueAsString(Instant.parse("2026-01-01T00:00:00Z")));
        }

        @Test
        @DisplayName("OpenApiConfig declares bearer JWT security")
        void openApi() {
            OpenAPI api = new OpenApiConfig().customOpenAPI();
            assertEquals("1.0.0", api.getInfo().getVersion());
            assertEquals("bearer", api.getComponents().getSecuritySchemes().get("bearerAuth").getScheme());
            assertEquals("JWT", api.getComponents().getSecuritySchemes().get("bearerAuth").getBearerFormat());
        }

        @Test
        @DisplayName("KafkaProducerConfig: idempotent producer, acks=all, topics")
        void kafka() {
            KafkaProducerConfig config = new KafkaProducerConfig();
            ReflectionTestUtils.setField(config, "bootstrapServers", "broker:9092");

            Map<String, Object> props = ((DefaultKafkaProducerFactory<String, String>) config.producerFactory())
                    .getConfigurationProperties();
            assertEquals("broker:9092", props.get(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG));
            assertEquals("all", props.get(ProducerConfig.ACKS_CONFIG));
            assertEquals(true, props.get(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG));
            assertNotNull(config.kafkaTemplate());
            assertEquals("identity.invitation-accepted", config.invitationAcceptedTopic().name());
            assertEquals(3, config.userNameUpdatedTopic().numPartitions());
        }
    }

    @Nested
    @DisplayName("HealthController")
    class HealthTests {

        private DataSource dataSource;
        private StringRedisTemplate redis;
        private RedisConnection redisConnection;

        @BeforeEach
        void setUp() throws SQLException {
            dataSource = mock(DataSource.class);
            Connection conn = mock(Connection.class);
            Statement stmt = mock(Statement.class);
            lenient().when(dataSource.getConnection()).thenReturn(conn);
            lenient().when(conn.createStatement()).thenReturn(stmt);

            redis = mock(StringRedisTemplate.class);
            RedisConnectionFactory factory = mock(RedisConnectionFactory.class);
            redisConnection = mock(RedisConnection.class);
            lenient().when(redis.getConnectionFactory()).thenReturn(factory);
            lenient().when(factory.getConnection()).thenReturn(redisConnection);
        }

        @SuppressWarnings("unchecked")
        private Map<String, String> services(ResponseEntity<Map<String, Object>> r) {
            return (Map<String, String>) r.getBody().get("services");
        }

        @Test
        @DisplayName("All dependencies up -> 200 healthy")
        void healthy() {
            ResponseEntity<Map<String, Object>> r = new HealthController(dataSource, redis).health();

            assertEquals(200, r.getStatusCode().value());
            assertEquals(true, r.getBody().get("success"));
            assertEquals("Service is healthy", r.getBody().get("message"));
            assertEquals(Map.of("database", "connected", "redis", "connected"), services(r));
            assertFalse(r.getBody().containsKey("error"));
            assertNotNull(Instant.parse((String) r.getBody().get("timestamp")));
        }

        @Test
        @DisplayName("Database down -> 503 with database error")
        void databaseDown() throws SQLException {
            when(dataSource.getConnection()).thenThrow(new SQLException("refused"));

            ResponseEntity<Map<String, Object>> r = new HealthController(dataSource, redis).health();

            assertEquals(503, r.getStatusCode().value());
            assertEquals("disconnected", services(r).get("database"));
            assertEquals("connected", services(r).get("redis"));
            assertEquals("Database: refused", r.getBody().get("error"));
        }

        @Test
        @DisplayName("Redis down -> 503 with redis error")
        void redisDown() {
            when(redisConnection.ping()).thenThrow(new RuntimeException("no redis"));

            ResponseEntity<Map<String, Object>> r = new HealthController(dataSource, redis).health();

            assertEquals(503, r.getStatusCode().value());
            assertEquals("Service is unhealthy", r.getBody().get("message"));
            assertEquals("Redis: no redis", r.getBody().get("error"));
        }

        @Test
        @DisplayName("Both down -> errors concatenated")
        void bothDown() throws SQLException {
            when(dataSource.getConnection()).thenThrow(new SQLException("db"));
            when(redis.getConnectionFactory()).thenReturn(null);

            ResponseEntity<Map<String, Object>> r = new HealthController(dataSource, redis).health();

            assertEquals(503, r.getStatusCode().value());
            assertTrue(((String) r.getBody().get("error")).startsWith("Database: db; Redis: "));
        }
    }
}
