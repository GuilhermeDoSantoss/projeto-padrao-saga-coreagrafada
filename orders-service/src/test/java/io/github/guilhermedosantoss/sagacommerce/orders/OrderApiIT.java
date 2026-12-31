package io.github.guilhermedosantoss.sagacommerce.orders;

import static io.github.guilhermedosantoss.sagacommerce.orders.BinaryUuids.bytes;
import static io.github.guilhermedosantoss.sagacommerce.orders.BinaryUuids.uuid;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.config.IdempotencyKeyPurgeJob;
import io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.messaging.OrdersCreatedContractTest;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Gate of the Orders API end to end against real MySQL and Kafka — atomic order + key + outbox,
 * publication of a schema-valid orders.created, HTTP idempotency (replay, conflict, concurrency,
 * retention), migrations and OpenAPI.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "saga.orders.scheduling.enabled=false")
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class OrderApiIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PRODUCT = "0194b9a6-7e3c-7d2a-9b41-5f8a2c1e0d33";

    @LocalServerPort
    private int port;

    @LocalManagementPort
    private int managementPort;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ConsumerFactory<String, String> consumerFactory;

    @Autowired
    private IdempotencyKeyPurgeJob purgeJob;

    @Test
    void placesAnOrderAtomicallyAndPublishesASchemaValidOrdersCreated() {
        String customer = uniqueCustomer();
        ResponseEntity<JsonNode> created = post(uniqueKey(), body(customer, 2, "PIX"));

        assertThat(created.getStatusCode().value()).isEqualTo(201);
        UUID orderId = UUID.fromString(created.getBody().get("orderId").asString());
        assertThat(created.getHeaders().getLocation()).hasToString("/api/v1/orders/" + orderId);
        assertThat(created.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("false");
        assertThat(created.getBody().get("status").asString()).isEqualTo("PENDING");
        assertThat(orderId.version()).isEqualTo(7);

        // one local transaction wrote the order, the idempotency key and the outbox row
        assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, bytes(orderId)))
                .isEqualTo("PENDING");
        Map<String, Object> key = jdbc.queryForMap(
                "SELECT request_fingerprint, created_at, expires_at FROM order_idempotency_keys WHERE order_id = ?",
                bytes(orderId));
        assertThat((String) key.get("request_fingerprint")).hasSize(64);
        assertThat(Duration.between((LocalDateTime) key.get("created_at"), (LocalDateTime) key.get("expires_at")))
                .isEqualTo(Duration.ofDays(7));
        Map<String, Object> outbox = jdbc.queryForMap(
                "SELECT id, event_type, topic, message_key FROM outbox_events WHERE aggregate_id = ?", bytes(orderId));
        assertThat(outbox)
                .containsEntry("event_type", "orders.created")
                .containsEntry("message_key", orderId.toString());
        UUID eventId = uuid((byte[]) outbox.get("id"));

        // the relay publishes after commit and marks SENT only after the broker acknowledgement
        await().atMost(Duration.ofSeconds(30)).until(() -> "SENT"
                .equals(jdbc.queryForObject(
                        "SELECT status FROM outbox_events WHERE id = ?", String.class, bytes(eventId))));
        assertThat(jdbc.queryForObject(
                        "SELECT published_at FROM outbox_events WHERE id = ?", LocalDateTime.class, bytes(eventId)))
                .isNotNull();

        List<ConsumerRecord<String, String>> records = consumeOrdersCreated(orderId.toString(), 1);
        assertThat(records).hasSize(1);
        ConsumerRecord<String, String> record = records.getFirst();
        assertThat(header(record, "event-id")).isEqualTo(eventId.toString());
        assertThat(header(record, "event-type")).isEqualTo("orders.created");
        JsonNode envelope = JSON.readTree(record.value());
        assertThat(OrdersCreatedContractTest.violations(envelope)).isEmpty();
        assertThat(envelope.get("eventId").asString()).isEqualTo(eventId.toString());
        assertThat(envelope.get("payload").get("customerId").asString()).isEqualTo(customer);
        assertThat(envelope.get("payload").get("quantity").asInt()).isEqualTo(2);

        ResponseEntity<JsonNode> fetched = get("/api/v1/orders/" + orderId);
        assertThat(fetched.getStatusCode().value()).isEqualTo(200);
        assertThat(fetched.getBody().get("status").asString()).isEqualTo("PENDING");
        assertThat(fetched.getBody().get("productId").asString()).isEqualTo(PRODUCT);
        assertThat(fetched.getBody().has("totalAmountCents")).isFalse();
        assertThat(fetched.getBody().get("createdAt"))
                .as("stored instant = returned instant")
                .isEqualTo(created.getBody().get("createdAt"));
    }

    @Test
    void sameKeyAndPayloadReplaysTheOriginalResponseWithoutNewEffects() {
        String key = uniqueKey();
        String customer = uniqueCustomer();
        ResponseEntity<JsonNode> first = post(key, body(customer, 1, "CREDIT_CARD"));
        // same payload, different JSON layout: the fingerprint is computed on the canonical form
        ResponseEntity<JsonNode> second = post(key, """
                { "paymentType" : "CREDIT_CARD", "quantity" : 1,
                  "productId" : "%s", "customerId" : "%s" }""".formatted(PRODUCT.toUpperCase(), customer));

        assertThat(second.getStatusCode().value()).isEqualTo(201);
        assertThat(second.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(second.getBody()).isEqualTo(first.getBody());
        assertThat(second.getHeaders().getLocation())
                .isEqualTo(first.getHeaders().getLocation());
        assertThat(ordersOf(customer)).isEqualTo(1);
        assertThat(outboxRowsOf(customer)).isEqualTo(1);
    }

    @Test
    void sameKeyWithAnotherPayloadIs409AndChangesNothing() {
        String key = uniqueKey();
        String customer = uniqueCustomer();
        post(key, body(customer, 1, "PIX"));

        ResponseEntity<JsonNode> conflict = post(key, body(customer, 5, "PIX"));

        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(conflict.getHeaders().getContentType().isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .isTrue();
        assertThat(conflict.getBody().get("code").asString()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(conflict.getBody().get("traceId").asString())
                .as("PEND-F6-02: the key to the request's trace and logs")
                .matches("[0-9a-f]{32}");
        assertThat(ordersOf(customer)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT quantity FROM orders WHERE customer_id = ?", Integer.class, customer))
                .isEqualTo(1);
    }

    @Test
    void keysAreCaseSensitive() {
        String customer = uniqueCustomer();
        String suffix = UUID.randomUUID().toString().substring(0, 8);

        ResponseEntity<JsonNode> upper = post("CaseKey-" + suffix.toUpperCase(), body(customer, 1, "PIX"));
        ResponseEntity<JsonNode> lower = post("casekey-" + suffix.toLowerCase(), body(customer, 1, "PIX"));

        assertThat(lower.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("false");
        assertThat(lower.getBody().get("orderId")).isNotEqualTo(upper.getBody().get("orderId"));
        assertThat(ordersOf(customer)).isEqualTo(2);
    }

    @Test
    void concurrentRequestsWithTheSameKeyCreateExactlyOneOrder() throws Exception {
        String key = uniqueKey();
        String customer = uniqueCustomer();
        int clients = 10;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(clients);
        try {
            List<Future<ResponseEntity<JsonNode>>> calls = new ArrayList<>();
            for (int i = 0; i < clients; i++) {
                calls.add(pool.submit(() -> {
                    start.await();
                    return post(key, body(customer, 3, "PIX"));
                }));
            }
            start.countDown();
            List<ResponseEntity<JsonNode>> responses = new ArrayList<>();
            for (Future<ResponseEntity<JsonNode>> call : calls) {
                responses.add(call.get(60, TimeUnit.SECONDS));
            }

            assertThat(responses)
                    .allSatisfy(r -> assertThat(r.getStatusCode().value()).isEqualTo(201));
            Set<String> orderIds = responses.stream()
                    .map(r -> r.getBody().get("orderId").asString())
                    .collect(Collectors.toSet());
            assertThat(orderIds).hasSize(1);
            assertThat(responses.stream()
                            .filter(r -> "false".equals(r.getHeaders().getFirst("Idempotent-Replayed"))))
                    .hasSize(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(ordersOf(customer)).isEqualTo(1);
        assertThat(outboxRowsOf(customer)).isEqualTo(1);
    }

    @Test
    void expiredKeysArePurgedAndThenCreateANewOrder() {
        String key = uniqueKey();
        String customer = uniqueCustomer();
        String firstId =
                post(key, body(customer, 1, "PIX")).getBody().get("orderId").asString();
        expire(key);

        // expired but not yet purged: the key no longer protects, and the stale row is replaced
        ResponseEntity<JsonNode> afterExpiry = post(key, body(customer, 1, "PIX"));
        assertThat(afterExpiry.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("false");
        String secondId = afterExpiry.getBody().get("orderId").asString();
        assertThat(secondId).isNotEqualTo(firstId);

        expire(key);
        assertThat(purgeJob.purgeNow()).isPositive();
        assertThat(jdbc.queryForObject(
                        "SELECT COUNT(*) FROM order_idempotency_keys WHERE idempotency_key = ?", Integer.class, key))
                .isZero();
        assertThat(ordersOf(customer)).as("orders are never purged").isEqualTo(2);
    }

    @Test
    void theRunningServiceRejectsNonIntegerQuantities() {
        String customer = uniqueCustomer();
        String decimal = body(customer, 2, "PIX").replace("\"quantity\":2", "\"quantity\":2.7");

        ResponseEntity<JsonNode> response = post(uniqueKey(), decimal);

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().get("code").asString()).isEqualTo("MALFORMED_REQUEST");
        assertThat(ordersOf(customer)).isZero();
    }

    private java.net.http.HttpResponse<String> postChunked(String content) throws Exception {
        return java.net.http.HttpClient.newHttpClient()
                .send(
                        java.net.http.HttpRequest.newBuilder(
                                        java.net.URI.create("http://localhost:" + port + "/api/v1/orders"))
                                .header("Idempotency-Key", uniqueKey())
                                .header("Content-Type", "application/json")
                                .POST(java.net.http.HttpRequest.BodyPublishers.ofInputStream(
                                        () -> new java.io.ByteArrayInputStream(
                                                content.getBytes(java.nio.charset.StandardCharsets.UTF_8))))
                                .build(),
                        java.net.http.HttpResponse.BodyHandlers.ofString());
    }

    /**
     * The database drops the connection while a statement of the order's transaction is running (MySQL restarted or
     * killed the session). Nothing is stored, and the client is told to retry with the same key, which then works.
     */
    @Test
    void aConnectionKilledInsideTheTransactionIsA503AndTheRetryPlacesTheOrder() throws Exception {
        String customer = uniqueCustomer();
        String key = null;
        ResponseEntity<JsonNode> response = null;
        for (int attempt = 0; response == null && attempt < 5; attempt++) {
            key = uniqueKey();
            response = placeOrderAndKillItsConnection(customer, key);
        }

        assertThat(response).as("the waiting session was found and killed").isNotNull();
        assertThat(response.getStatusCode().value())
                .as(String.valueOf(response.getBody()))
                .isEqualTo(503);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("5");
        assertThat(ordersOf(customer)).isZero();
        assertThat(post(key, body(customer, 1, "PIX")).getStatusCode().value()).isEqualTo(201);
        assertThat(ordersOf(customer)).isEqualTo(1);
    }

    /**
     * Holds the key in an uncommitted transaction, so the request waits for it inside its own, and kills the waiting
     * session. Null when the session was not caught in time: the wait lasts at most innodb_lock_wait_timeout (2 s).
     */
    private ResponseEntity<JsonNode> placeOrderAndKillItsConnection(String customer, String key) throws Exception {
        String earlierKey = uniqueKey();
        post(earlierKey, body(uniqueCustomer(), 1, "PIX"));
        ExecutorService client = Executors.newSingleThreadExecutor();
        try (Connection holder = jdbc.getDataSource().getConnection()) {
            holder.setAutoCommit(false);
            try (var claim = holder.prepareStatement(
                    "UPDATE order_idempotency_keys SET idempotency_key = ? WHERE idempotency_key = ?")) {
                claim.setString(1, key);
                claim.setString(2, earlierKey);
                claim.executeUpdate();
            }
            Future<ResponseEntity<JsonNode>> request = client.submit(() -> post(key, body(customer, 1, "PIX")));
            boolean killed = false;
            while (!killed && !request.isDone()) {
                killed = killSessionWaitingForAKey();
            }
            ResponseEntity<JsonNode> response = request.get(20, TimeUnit.SECONDS);
            holder.rollback();
            return killed ? response : null;
        } finally {
            client.shutdownNow();
        }
    }

    private boolean killSessionWaitingForAKey() {
        List<Long> waiting = jdbc.queryForList(
                "SELECT id FROM information_schema.processlist WHERE id <> CONNECTION_ID()"
                        + " AND info LIKE '%order_idempotency_keys%' AND info NOT LIKE 'SELECT%'",
                Long.class);
        if (waiting.isEmpty()) {
            return false;
        }
        try {
            jdbc.execute("KILL " + waiting.getFirst());
            return true;
        } catch (org.springframework.dao.DataAccessException alreadyGone) {
            return false;
        }
    }

    /** A-F6: a valid body padded past the limit is refused, whether its length is declared or chunked. */
    @Test
    void anOversizedBodyIsRefusedWith413WithoutCreatingAnOrder() throws Exception {
        String customer = uniqueCustomer();
        String padded = body(customer, 1, "PIX").replace("{", "{" + " ".repeat(20 * 1024));

        ResponseEntity<JsonNode> declared = post(uniqueKey(), padded);
        assertThat(declared.getStatusCode().value()).isEqualTo(413);
        assertThat(declared.getBody().get("code").asString()).isEqualTo("PAYLOAD_TOO_LARGE");

        // the limit is crossed between tokens and then inside a field value, where the JSON reader wraps the exception
        String oversizedField = body("x".repeat(20 * 1024), 1, "PIX");
        for (String content : List.of(padded, oversizedField)) {
            java.net.http.HttpResponse<String> chunked = postChunked(content);
            assertThat(chunked.statusCode()).as(chunked.body()).isEqualTo(413);
            assertThat(chunked.body()).contains("PAYLOAD_TOO_LARGE");
        }

        assertThat(ordersOf(customer)).isZero();
        assertThat(post(uniqueKey(), body(customer, 1, "PIX")).getStatusCode().value())
                .as("an ordinary body is still accepted")
                .isEqualTo(201);
    }

    @Test
    void livenessIncludesTheOutboxRelay() {
        ResponseEntity<JsonNode> liveness = RestClient.create("http://localhost:" + managementPort)
                .get()
                .uri("/actuator/health/liveness")
                .retrieve()
                .onStatus(HttpStatusCode::isError, (request, response) -> {})
                .toEntity(JsonNode.class);

        assertThat(liveness.getStatusCode().value()).isEqualTo(200);
        assertThat(liveness.getBody().at("/components/outboxRelay/status").asString())
                .isEqualTo("UP");
    }

    @Test
    void unknownOrderIs404ProblemDetail() {
        ResponseEntity<JsonNode> response = get("/api/v1/orders/" + UUID.randomUUID());

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(response.getBody().get("code").asString()).isEqualTo("ORDER_NOT_FOUND");
        assertThat(response.getBody().get("type").asString()).isEqualTo("urn:saga-commerce:problem:order-not-found");
    }

    @Test
    void checkConstraintsGuardTheInvariantsBelowTheDomain() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> insertOrder(id, 0, "PENDING", null, null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_orders_quantity");
        assertThatThrownBy(() -> insertOrder(id, 1, "CONFIRMED", null, null, null))
                .as("INV-06")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_orders_confirmed_authorized");
        assertThatThrownBy(() -> insertOrder(id, 1, "CANCELLED", null, null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_orders_cancelled_has_reason");
        assertThatThrownBy(() -> insertOrder(id, 1, "CANCELLED", "PAYMENT_DENIED", "DENIED", null))
                .as("INV-07")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_orders_denied_released");
        assertThatThrownBy(() -> insertOrder(id, 1, "PENDING", null, "DENIED", null, null))
                .as("a denial always names its payment, whatever the status")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_orders_denied_has_payment");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO orders (id, customer_id, product_id, quantity, payment_type, status, payment_outcome,
                                    payment_id, total_amount_cents, currency, created_at, updated_at, confirmed_at)
                VALUES (?, 'check-customer', ?, 1, 'PIX', 'CONFIRMED', 'AUTHORIZED', ?, 1000, 'BRL', NOW(6), NOW(6), NOW(6))""", bytes(id), bytes(UUID.randomUUID()), bytes(UUID.randomUUID())))
                .as("INV-06: orders.confirmed needs the reservation")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_orders_confirmed_reservation");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO orders (id, customer_id, product_id, quantity, payment_type, status, payment_outcome,
                                    payment_id, created_at, updated_at)
                VALUES (?, 'check-customer', ?, 1, 'PIX', 'CANCELLATION_PENDING', 'DENIED', ?, NOW(6), NOW(6))""", bytes(id), bytes(UUID.randomUUID()), bytes(UUID.randomUUID())))
                .as("INV-14: the compensation waits for a denial that names its payment and reservation")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_orders_cancellation_pending_denied");
        assertThatThrownBy(() -> insertOrder(id, 1, "CANCELLATION_PENDING", null, null, null))
                .as("INV-14: never CANCELLATION_PENDING without a payment outcome (NULL must not satisfy the CHECK)")
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_orders_cancellation_pending_denied");
        assertThatThrownBy(() -> insertOrder(id, 1, "SHIPPED", null, null, null))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_orders_status");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO order_idempotency_keys (idempotency_key, request_fingerprint, order_id, created_at, expires_at)
                VALUES ('orphan-key-0001', REPEAT('a', 64), ?, NOW(6), NOW(6) + INTERVAL 1 DAY)""", bytes(UUID.randomUUID())))
                .as("no key without its order")
                .isInstanceOf(DataIntegrityViolationException.class);

        insertOrder(id, 1, "CANCELLED", "PAYMENT_DENIED", "DENIED", Timestamp.from(Instant.now()));
        assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, bytes(id)))
                .isEqualTo("CANCELLED");
    }

    @Test
    void openApiDescribesTheAsynchronousContract() {
        ResponseEntity<JsonNode> docs = get("/v3/api-docs");

        assertThat(docs.getStatusCode().value()).isEqualTo(200);
        JsonNode paths = docs.getBody().get("paths");
        assertThat(paths.has("/api/v1/orders")).isTrue();
        assertThat(paths.has("/api/v1/orders/{orderId}")).isTrue();
        JsonNode post = paths.get("/api/v1/orders").get("post");
        assertThat(post.get("description").asString())
                .contains("not \"confirmed\"")
                .doesNotContain("  ");
        assertThat(post.get("responses").has("201")).isTrue();
        assertThat(post.get("responses").has("409")).isTrue();
        assertThat(post.toString()).contains("Idempotency-Key");
    }

    // ---------------------------------------------------------------- helpers

    private ResponseEntity<JsonNode> post(String key, String body) {
        return client().post()
                .uri("/api/v1/orders")
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (request, response) -> {})
                .toEntity(JsonNode.class);
    }

    private ResponseEntity<JsonNode> get(String path) {
        return client().get()
                .uri(path)
                .retrieve()
                .onStatus(HttpStatusCode::isError, (request, response) -> {})
                .toEntity(JsonNode.class);
    }

    private RestClient client() {
        return RestClient.create("http://localhost:" + port);
    }

    private static String body(String customer, int quantity, String paymentType) {
        return """
                {"customerId":"%s","productId":"%s","quantity":%d,"paymentType":"%s"}""".formatted(customer, PRODUCT, quantity, paymentType);
    }

    private static String uniqueKey() {
        return "it-" + UUID.randomUUID();
    }

    private static String uniqueCustomer() {
        return "it-customer-" + UUID.randomUUID().toString().substring(0, 8);
    }

    private int ordersOf(String customer) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE customer_id = ?", Integer.class, customer);
    }

    private int outboxRowsOf(String customer) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM outbox_events e JOIN orders o ON o.id = e.aggregate_id WHERE o.customer_id = ?""", Integer.class, customer);
    }

    private void expire(String key) {
        jdbc.update("""
                UPDATE order_idempotency_keys
                   SET created_at = UTC_TIMESTAMP(6) - INTERVAL 8 DAY, expires_at = UTC_TIMESTAMP(6) - INTERVAL 1 DAY
                 WHERE idempotency_key = ?""", key);
    }

    /** A payment outcome is always recorded with its payment, as the domain does. */
    private void insertOrder(UUID id, int quantity, String status, String reason, String outcome, Timestamp released) {
        insertOrder(id, quantity, status, reason, outcome, outcome == null ? null : UUID.randomUUID(), released);
    }

    private void insertOrder(
            UUID id, int quantity, String status, String reason, String outcome, UUID payment, Timestamp released) {
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO orders (id, customer_id, product_id, quantity, payment_type, status, cancellation_reason,
                                    payment_outcome, payment_id, stock_released_at, created_at, updated_at)
                VALUES (?, 'check-customer', ?, ?, 'PIX', ?, ?, ?, ?, ?, ?, ?)""",
                bytes(id),
                bytes(UUID.randomUUID()),
                quantity,
                status,
                reason,
                outcome,
                payment == null ? null : bytes(payment),
                released,
                now,
                now);
    }

    private List<ConsumerRecord<String, String>> consumeOrdersCreated(String key, int expected) {
        List<ConsumerRecord<String, String>> matching = new ArrayList<>();
        try (Consumer<String, String> consumer = consumerFactory.createConsumer("it-" + UUID.randomUUID(), "it")) {
            consumer.subscribe(List.of("orders.created"));
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (matching.size() < expected && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(r -> {
                    if (key.equals(r.key())) {
                        matching.add(r);
                    }
                });
            }
            consumer.poll(Duration.ofSeconds(1)).forEach(r -> {
                if (key.equals(r.key())) {
                    matching.add(r);
                }
            });
        }
        return matching;
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        var header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }
}
