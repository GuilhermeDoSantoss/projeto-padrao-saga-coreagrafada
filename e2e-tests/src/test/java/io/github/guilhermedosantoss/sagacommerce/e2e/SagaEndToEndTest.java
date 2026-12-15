package io.github.guilhermedosantoss.sagacommerce.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeAll;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Helpers of the end-to-end tests. Everything is observed from outside the services, the way an operator would:
 * HTTP APIs, the three databases (read with each service's own user) and the Kafka topics.
 */
abstract class SagaEndToEndTest {

    static final JsonMapper JSON = JsonMapper.builder().build();
    static final List<String> SAGA_TOPICS = List.of(
            "orders.created",
            "orders.confirmed",
            "inventory.reserved",
            "inventory.insufficient-stock",
            "inventory.released",
            "payments.authorized",
            "payments.denied");
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    static SagaStack stack;

    @BeforeAll
    static void startStack() {
        stack = SagaStack.get();
    }

    // ---- HTTP ---------------------------------------------------------------------------------------------

    record Response(int status, JsonNode body) {}

    static Response post(String service, String path, String idempotencyKey, String body) {
        return post(service, path, idempotencyKey, body, Duration.ofSeconds(10));
    }

    static Response post(String service, String path, String idempotencyKey, String body, Duration timeout) {
        HttpRequest.Builder request = HttpRequest.newBuilder(
                        stack.service(service).uri(path))
                .timeout(timeout)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        return send(request.build());
    }

    static Response get(String service, String path) {
        return send(HttpRequest.newBuilder(stack.service(service).uri(path))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build());
    }

    private static Response send(HttpRequest request) {
        try {
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            String body = response.body();
            return new Response(response.statusCode(), body == null || body.isBlank() ? null : JSON.readTree(body));
        } catch (IOException ex) {
            throw new IllegalStateException("HTTP call failed: " + request.uri(), ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    /** Creates a product with its initial balance through the Inventory API. */
    static UUID createProduct(long unitPriceCents, int quantity) {
        Response created = post(
                "inventory-service",
                "/api/v1/products",
                null,
                "{\"name\":\"E2E product %s\",\"unitPriceCents\":%d,\"initialQuantity\":%d}"
                        .formatted(UUID.randomUUID().toString().substring(0, 8), unitPriceCents, quantity));
        assertThat(created.status()).as("product creation").isEqualTo(201);
        return UUID.fromString(created.body().get("productId").asString());
    }

    static Response placeOrder(String idempotencyKey, String customerId, UUID product, int quantity, String type) {
        return post(
                "orders-service",
                "/api/v1/orders",
                idempotencyKey,
                "{\"customerId\":\"%s\",\"productId\":\"%s\",\"quantity\":%d,\"paymentType\":\"%s\"}"
                        .formatted(customerId, product, quantity, type));
    }

    /** Places an order and returns its id; the HTTP answer is always 201 PENDING, never the saga outcome. */
    static UUID placeOrder(String customerId, UUID product, int quantity, String type) {
        Response created = placeOrder(UUID.randomUUID().toString(), customerId, product, quantity, type);
        assertThat(created.status()).as("order creation").isEqualTo(201);
        assertThat(created.body().get("status").asString()).isEqualTo("PENDING");
        return UUID.fromString(created.body().get("orderId").asString());
    }

    static JsonNode awaitOrderStatus(UUID order, String status, Duration timeout) {
        await().atMost(timeout)
                .pollInterval(Duration.ofMillis(200))
                .ignoreExceptions() // a transient HTTP error while the saga runs is not the answer
                .until(() -> status.equals(get("orders-service", "/api/v1/orders/" + order)
                        .body()
                        .get("status")
                        .asString()));
        return get("orders-service", "/api/v1/orders/" + order).body();
    }

    // ---- databases ----------------------------------------------------------------------------------------

    static Map<String, Object> orderRow(UUID order) {
        return single(ordersDb(), "SELECT * FROM orders WHERE id = ?", bytes(order));
    }

    static Map<String, Object> paymentRow(UUID order) {
        return single(paymentsDb(), "SELECT * FROM payments WHERE order_id = ?", bytes(order));
    }

    static long paymentCount(UUID order) {
        return count(paymentsDb(), "SELECT COUNT(*) FROM payments WHERE order_id = ?", bytes(order));
    }

    static Map<String, Object> reservationRow(UUID order) {
        return single(inventoryDb(), "SELECT * FROM stock_reservations WHERE order_id = ?", order);
    }

    /** Status of the reservation decision, or {@code null} while Inventory has not decided yet. */
    static String reservationStatus(UUID order) {
        List<Map<String, Object>> rows =
                rows(inventoryDb(), "SELECT status FROM stock_reservations WHERE order_id = ?", order);
        return rows.isEmpty() ? null : (String) rows.getFirst().get("status");
    }

    /**
     * Every charge recorded by the simulated provider must belong to some payment (its key is the payment id).
     * A second authorization under a new key would leave an orphan charge here, which per-key counts cannot see.
     */
    /** {@code operation:result} of every provider attempt of a payment, in order (e.g. {@code AUTHORIZE:AUTHORIZED}). */
    static List<String> attemptResults(UUID payment) {
        return rows(
                        paymentsDb(),
                        "SELECT operation, result FROM payment_attempts WHERE payment_id = ? ORDER BY attempt_number",
                        bytes(payment))
                .stream()
                .map(row -> row.get("operation") + ":" + row.get("result"))
                .toList();
    }

    /** Charges the simulated provider holds for this payment (its key is the payment id). */
    static long providerCharges(UUID payment) {
        return count(
                paymentsDb(),
                "SELECT COUNT(*) FROM sim_provider_transactions WHERE idempotency_key = ?",
                payment.toString());
    }

    static long orphanProviderCharges() {
        return count(paymentsDb(), """
                SELECT COUNT(*) FROM sim_provider_transactions s
                 WHERE NOT EXISTS (SELECT 1 FROM payments p WHERE p.provider_idempotency_key = s.idempotency_key)
                """);
    }

    /** Waits until the Inventory balances reach the expected {available, reserved, sold}. */
    static void awaitBalances(UUID product, Duration timeout, Integer... expected) {
        await().atMost(timeout).pollInterval(Duration.ofMillis(200)).untilAsserted(() -> assertThat(balances(product))
                .containsExactly(expected));
    }

    /** {available, reserved, sold} as persisted by Inventory. */
    static List<Integer> balances(UUID product) {
        Map<String, Object> row = single(
                inventoryDb(), "SELECT available, reserved, sold FROM stock_levels WHERE product_id = ?", product);
        return List.of(
                ((Number) row.get("available")).intValue(),
                ((Number) row.get("reserved")).intValue(),
                ((Number) row.get("sold")).intValue());
    }

    /** Outbox rows of one saga, by event type and status, in the given service database. */
    static List<String> outbox(Connection db, UUID order) {
        return rows(
                        db,
                        "SELECT event_type, status FROM outbox_events WHERE message_key = ? ORDER BY event_type",
                        order.toString())
                .stream()
                .map(row -> row.get("event_type") + ":" + row.get("status"))
                .toList();
    }

    /** Inbox rows of one saga, as {@code consumer:outcome}; MySQL stores the order id as BINARY(16). */
    static List<String> inbox(Connection db, UUID order, boolean binaryIds) {
        return rows(
                        db,
                        "SELECT consumer_name, outcome FROM processed_messages WHERE order_id = ? ORDER BY consumer_name",
                        binaryIds ? bytes(order) : order)
                .stream()
                .map(row -> row.get("consumer_name") + ":" + row.get("outcome"))
                .toList();
    }

    static Connection ordersDb() {
        return connect(stack.mysqlUrl("orders_db"), stack.orders);
    }

    static Connection paymentsDb() {
        return connect(stack.mysqlUrl("payments_db"), stack.payments);
    }

    static Connection inventoryDb() {
        return connect(stack.postgresUrl(), stack.inventory);
    }

    private static Connection connect(String url, SagaStack.Credentials credentials) {
        try {
            return DriverManager.getConnection(url, credentials.username(), credentials.password());
        } catch (SQLException ex) {
            throw new IllegalStateException("cannot connect to " + url, ex);
        }
    }

    static long count(Connection db, String sql, Object... args) {
        return ((Number) single(db, sql, args).values().iterator().next()).longValue();
    }

    static Map<String, Object> single(Connection db, String sql, Object... args) {
        List<Map<String, Object>> rows = rows(db, sql, args);
        assertThat(rows).as(sql).hasSize(1);
        return rows.getFirst();
    }

    static List<Map<String, Object>> rows(Connection db, String sql, Object... args) {
        try (db;
                PreparedStatement statement = db.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            List<Map<String, Object>> result = new ArrayList<>();
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int c = 1; c <= rs.getMetaData().getColumnCount(); c++) {
                        row.put(rs.getMetaData().getColumnLabel(c).toLowerCase(java.util.Locale.ROOT), rs.getObject(c));
                    }
                    result.add(row);
                }
            }
            return result;
        } catch (SQLException ex) {
            throw new IllegalStateException(sql, ex);
        }
    }

    /** Runs one update statement (auto-commit) and returns the rows it changed. */
    static int execute(Connection db, String sql, Object... args) {
        try (db;
                PreparedStatement statement = db.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) {
                statement.setObject(i + 1, args[i]);
            }
            return statement.executeUpdate();
        } catch (SQLException ex) {
            throw new IllegalStateException(sql, ex);
        }
    }

    static byte[] bytes(UUID uuid) {
        return ByteBuffer.allocate(16)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits())
                .array();
    }

    static UUID uuid(Object binary) {
        ByteBuffer buffer = ByteBuffer.wrap((byte[]) binary);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    // ---- Kafka --------------------------------------------------------------------------------------------

    /**
     * Records of one saga (Kafka key = orderId) on each of the seven topics, read from the beginning. Waits until
     * at least {@code expected} records are seen in total, then drains briefly so an unexpected extra is caught.
     */
    static Map<String, List<JsonNode>> sagaEvents(UUID order, int expected) {
        Map<String, List<JsonNode>> byTopic = new LinkedHashMap<>();
        SAGA_TOPICS.forEach(topic -> byTopic.put(topic, new ArrayList<>()));
        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                stack.kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "e2e-reader-" + UUID.randomUUID(),
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                false,
                ConsumerConfig.ISOLATION_LEVEL_CONFIG,
                "read_committed"))) {
            List<TopicPartition> partitions = new ArrayList<>();
            for (String topic : SAGA_TOPICS) {
                for (PartitionInfo info : consumer.partitionsFor(topic, Duration.ofSeconds(10))) {
                    partitions.add(new TopicPartition(topic, info.partition()));
                }
            }
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            int seen = 0;
            while (System.nanoTime() < deadline && seen < expected) {
                seen += collect(consumer, order, byTopic, Duration.ofMillis(500));
            }
            collect(consumer, order, byTopic, Duration.ofSeconds(2));
        }
        return byTopic;
    }

    private static int collect(
            KafkaConsumer<String, String> consumer, UUID order, Map<String, List<JsonNode>> byTopic, Duration poll) {
        int added = 0;
        for (ConsumerRecord<String, String> record : consumer.poll(poll)) {
            if (order.toString().equals(record.key())) {
                byTopic.get(record.topic()).add(JSON.readTree(record.value()));
                added++;
            }
        }
        return added;
    }

    /** Number of records per topic, keeping only the topics that have any. */
    static Map<String, Integer> counts(Map<String, List<JsonNode>> events) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        events.forEach((topic, records) -> {
            if (!records.isEmpty()) {
                counts.put(topic, records.size());
            }
        });
        return counts;
    }

    /** Validates a message against its published JSON Schema (contracts/events/<type>/v1.schema.json). */
    static List<String> violations(JsonNode message) {
        Path schema = Path.of(System.getProperty("saga.root", ".."))
                .resolve("contracts/events")
                .resolve(message.get("eventType").asString())
                .resolve("v1.schema.json");
        try (InputStream in = Files.newInputStream(schema)) {
            return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                    .getSchema(in)
                    .validate(message)
                    .stream()
                    .map(Object::toString)
                    .toList();
        } catch (IOException ex) {
            throw new IllegalStateException("cannot read " + schema.toAbsolutePath(), ex);
        }
    }
}
