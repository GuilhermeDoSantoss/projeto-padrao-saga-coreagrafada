package io.github.guilhermedosantoss.sagacommerce.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderRepository;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.StalledOrders;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.ReconcileStalledOrdersUseCase;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.StalledOrder;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Money;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.Order;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderStatus;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.ReservationId;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Phase 4 gate of Orders as a saga participant, against real MySQL and Kafka: the four consumed outcomes
 * (blueprint §13), their interleavings and duplicates, late events against terminal states, orders.confirmed
 * through the outbox, dead-letter routing, serialization of concurrent events on the order row and the
 * preservation of {@code stalled_since} (PEND-F2-08).
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "saga.orders.scheduling.enabled=false",
            "saga.messaging.outbox.relay.poll-interval=100ms",
            "saga.messaging.consumer.retry.initial-interval=200ms",
            "saga.messaging.consumer.retry.max-interval=400ms",
            "saga.messaging.consumer.retry.jitter=0ms",
            "saga.messaging.consumer.retry.max-deliveries=3"
        })
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
class OrderSagaEventsIT {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PRODUCT = "0194b9a6-7e3c-7d2a-9b41-5f8a2c1e0d33";
    private static final long TOTAL = 24_980;

    @LocalServerPort
    private int port;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private KafkaTemplate<String, String> kafka;

    @Autowired
    private KafkaContainer kafkaContainer;

    @Autowired
    private OrderRepository orders;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ReconcileStalledOrdersUseCase reconcile;

    @Autowired
    private StalledOrders stalledOrders;

    @Test
    void authorizationConfirmsTheOrderAndPublishesASchemaValidOrdersConfirmedOnce() {
        UUID order = placeOrder();
        UUID payment = UUID.randomUUID();
        UUID reservation = UUID.randomUUID();
        UUID authorized = UUID.randomUUID();

        publish("payments.authorized", order, paymentsAuthorized(authorized, order, payment, reservation));
        publish(
                "payments.authorized",
                order,
                paymentsAuthorized(authorized, order, payment, reservation)); // redelivery

        await().atMost(Duration.ofSeconds(30)).until(() -> "CONFIRMED".equals(status(order)));
        Map<String, Object> row = orderRow(order);
        assertThat(row.get("payment_outcome")).isEqualTo("AUTHORIZED");
        assertThat(row.get("total_amount_cents")).isEqualTo(TOTAL);
        assertThat(uuid(row.get("payment_id"))).isEqualTo(payment);
        assertThat(uuid(row.get("reservation_id"))).isEqualTo(reservation);
        assertThat(row.get("confirmed_at")).isNotNull();

        ConsumerRecord<String, String> confirmed =
                records("orders.confirmed", order, 1).getFirst();
        JsonNode envelope = JSON.readTree(confirmed.value());
        assertThat(violations("orders.confirmed", envelope)).isEmpty();
        assertThat(envelope.get("causationId").asString()).isEqualTo(authorized.toString());
        assertThat(envelope.get("correlationId").asString()).isEqualTo(order.toString());
        assertThat(envelope.get("payload").get("reservationId").asString()).isEqualTo(reservation.toString());
        assertThat(envelope.get("payload").get("paymentId").asString()).isEqualTo(payment.toString());
        assertThat(records("orders.confirmed", order, 2))
                .as("the duplicate had no effect")
                .hasSize(1);
        assertThat(inboxRows("orders-service.payments.authorized", order)).isEqualTo(1);
    }

    @Test
    void denialWaitsForTheReleaseBeforeCancelling() {
        UUID order = placeOrder();
        UUID payment = UUID.randomUUID();
        UUID reservation = UUID.randomUUID();

        publish("payments.denied", order, paymentsDenied(UUID.randomUUID(), order, payment, reservation));
        await().atMost(Duration.ofSeconds(30)).until(() -> "CANCELLATION_PENDING".equals(status(order)));
        assertThat(orderRow(order).get("cancellation_reason")).isNull();

        publish("inventory.released", order, inventoryReleased(UUID.randomUUID(), order, payment, reservation));
        await().atMost(Duration.ofSeconds(30)).until(() -> "CANCELLED".equals(status(order)));
        Map<String, Object> row = orderRow(order);
        assertThat(row.get("cancellation_reason")).isEqualTo("PAYMENT_DENIED");
        assertThat(row.get("payment_outcome")).isEqualTo("DENIED");
        assertThat(row.get("stock_released_at")).isNotNull();
        assertThat(outboxRows("orders.confirmed", order)).isZero();
    }

    @Test
    void releaseBeforeDenialCancelsAndTheLateDenialIsRecordedAsNoOp() {
        UUID order = placeOrder();
        UUID payment = UUID.randomUUID();
        UUID reservation = UUID.randomUUID();
        UUID denial = UUID.randomUUID();

        publish("inventory.released", order, inventoryReleased(UUID.randomUUID(), order, payment, reservation));
        await().atMost(Duration.ofSeconds(30)).until(() -> "CANCELLED".equals(status(order)));
        publish("payments.denied", order, paymentsDenied(denial, order, payment, reservation));

        await().atMost(Duration.ofSeconds(30))
                .until(() -> "NO_OP".equals(inboxOutcome("orders-service.payments.denied", denial)));
        assertThat(status(order)).isEqualTo("CANCELLED");
    }

    @Test
    void lateEventsNeverReverseATerminalState() {
        UUID cancelled = placeOrder();
        UUID payment = UUID.randomUUID();
        UUID reservation = UUID.randomUUID();
        publish("payments.denied", cancelled, paymentsDenied(UUID.randomUUID(), cancelled, payment, reservation));
        publish("inventory.released", cancelled, inventoryReleased(UUID.randomUUID(), cancelled, payment, reservation));
        await().atMost(Duration.ofSeconds(30)).until(() -> "CANCELLED".equals(status(cancelled)));
        UUID lateAuthorization = UUID.randomUUID();
        publish(
                "payments.authorized",
                cancelled,
                paymentsAuthorized(lateAuthorization, cancelled, payment, reservation));

        UUID confirmed = placeOrder();
        UUID otherPayment = UUID.randomUUID();
        publish(
                "payments.authorized",
                confirmed,
                paymentsAuthorized(UUID.randomUUID(), confirmed, otherPayment, reservation));
        await().atMost(Duration.ofSeconds(30)).until(() -> "CONFIRMED".equals(status(confirmed)));
        UUID lateDenial = UUID.randomUUID();
        publish("payments.denied", confirmed, paymentsDenied(lateDenial, confirmed, otherPayment, reservation));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(inboxOutcome("orders-service.payments.authorized", lateAuthorization))
                    .isEqualTo("ANOMALY");
            assertThat(inboxOutcome("orders-service.payments.denied", lateDenial))
                    .isEqualTo("ANOMALY");
        });
        assertThat(status(cancelled)).isEqualTo("CANCELLED");
        assertThat(outboxRows("orders.confirmed", cancelled)).isZero();
        assertThat(status(confirmed)).isEqualTo("CONFIRMED");
    }

    @Test
    void rejectedReservationCancelsWithTheCustomerFacingReason() {
        UUID noStock = placeOrder();
        UUID inactive = placeOrder();

        publish(
                "inventory.insufficient-stock",
                noStock,
                insufficientStock(UUID.randomUUID(), noStock, "INSUFFICIENT_STOCK"));
        publish(
                "inventory.insufficient-stock",
                inactive,
                insufficientStock(UUID.randomUUID(), inactive, "PRODUCT_INACTIVE"));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(orderRow(noStock).get("cancellation_reason")).isEqualTo("INSUFFICIENT_STOCK");
            assertThat(orderRow(inactive).get("cancellation_reason")).isEqualTo("PRODUCT_UNAVAILABLE");
        });
        assertThat(status(noStock)).isEqualTo("CANCELLED");
        assertThat(orderRow(noStock).get("payment_id")).isNull();

        UUID lateDenial = UUID.randomUUID();
        publish("payments.denied", noStock, paymentsDenied(lateDenial, noStock, UUID.randomUUID(), UUID.randomUUID()));
        await().atMost(Duration.ofSeconds(30))
                .until(() -> "ANOMALY".equals(inboxOutcome("orders-service.payments.denied", lateDenial)));
        assertThat(orderRow(noStock).get("cancellation_reason")).isEqualTo("INSUFFICIENT_STOCK");
    }

    @Test
    void transitionsPreserveStalledSince() {
        UUID order = placeOrder();
        Instant stalled = Instant.parse("2026-12-14T09:00:00.123456Z");
        jdbc.update("UPDATE orders SET stalled_since = ? WHERE id = ?", java.sql.Timestamp.from(stalled), bytes(order));

        publish(
                "payments.authorized",
                order,
                paymentsAuthorized(UUID.randomUUID(), order, UUID.randomUUID(), UUID.randomUUID()));

        await().atMost(Duration.ofSeconds(30)).until(() -> "CONFIRMED".equals(status(order)));
        assertThat(jdbc.queryForObject(
                                "SELECT stalled_since FROM orders WHERE id = ?", java.sql.Timestamp.class, bytes(order))
                        .toInstant())
                .as("owned by the reconciliation (Phase 5), never erased by a transition")
                .isEqualTo(stalled);
    }

    @Test
    void anUpdateNeverWritesStalledSinceEvenWhenTheRowChangedInTheSameTransaction() {
        // stronger than transitionsPreserveStalledSince: the column changes after the order was read, so an
        // update that copied the value it read would overwrite it
        UUID id = placeOrder();
        Instant marked = Instant.parse("2026-12-14T09:30:00.654321Z");

        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            Order order = orders.lockById(new OrderId(id)).orElseThrow();
            jdbc.update("UPDATE orders SET stalled_since = ? WHERE id = ?", java.sql.Timestamp.from(marked), bytes(id));
            order.onPaymentAuthorized(
                    new PaymentId(UUID.randomUUID()),
                    new ReservationId(UUID.randomUUID()),
                    Money.of(TOTAL, "BRL"),
                    Instant.now());
            orders.update(order);
        });

        assertThat(status(id)).isEqualTo("CONFIRMED");
        assertThat(jdbc.queryForObject(
                                "SELECT stalled_since FROM orders WHERE id = ?", java.sql.Timestamp.class, bytes(id))
                        .toInstant())
                .isEqualTo(marked);
    }

    /**
     * Review finding M2: the reconciliation used to lock every stalled candidate for the whole run (one sorted
     * {@code FOR UPDATE} over all of them), so a consumer applying an event to one of them waited. It now locks one
     * order at a time, by id, with {@code SKIP LOCKED}: an order a consumer holds is skipped, not waited on, and is
     * marked on the next run.
     */
    @Test
    void reconciliationSkipsAnOrderAConsumerHoldsAndLocksNothingBetweenRows() throws Exception {
        UUID held = placeOrder();
        UUID other = placeOrder();
        java.time.LocalDateTime longAgo =
                java.time.LocalDateTime.ofInstant(Instant.now().minus(Duration.ofHours(2)), java.time.ZoneOffset.UTC);
        for (UUID order : List.of(held, other)) {
            jdbc.update("UPDATE orders SET updated_at = ? WHERE id = ?", longAgo, bytes(order));
        }
        java.util.concurrent.CountDownLatch locked = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        Thread consumer = Thread.ofVirtual()
                .start(() -> new org.springframework.transaction.support.TransactionTemplate(transactionManager)
                        .executeWithoutResult(tx -> {
                            jdbc.queryForList("SELECT id FROM orders WHERE id = ? FOR UPDATE", bytes(held));
                            locked.countDown();
                            try {
                                release.await();
                            } catch (InterruptedException ex) {
                                Thread.currentThread().interrupt();
                            }
                        }));
        try {
            assertThat(locked.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            long start = System.nanoTime();

            List<StalledOrder> marked = stalledOrders.markStalled(Instant.now().minusSeconds(60), Instant.now(), 100);

            assertThat(Duration.ofNanos(System.nanoTime() - start))
                    .as("the run never waits for the order a consumer holds")
                    .isLessThan(Duration.ofSeconds(2));
            assertThat(marked)
                    .extracting(o -> o.orderId().value())
                    .contains(other)
                    .doesNotContain(held);
        } finally {
            release.countDown();
            consumer.join(10_000);
        }
        assertThat(stalledOrders.markStalled(Instant.now().minusSeconds(60), Instant.now(), 100))
                .as("marked on the next run, once the consumer committed")
                .extracting(o -> o.orderId().value())
                .contains(held);
    }

    @Test
    void reconciliationMarksStalledOrdersWithoutEverChangingTheirStatus() {
        UUID stalledPending = placeOrder();
        UUID stalledCancelling = placeOrder();
        UUID fresh = placeOrder();
        UUID confirmed = placeOrder();
        UUID movesOn = placeOrder();
        publish(
                "payments.denied",
                stalledCancelling,
                paymentsDenied(UUID.randomUUID(), stalledCancelling, UUID.randomUUID(), UUID.randomUUID()));
        publish(
                "payments.authorized",
                confirmed,
                paymentsAuthorized(UUID.randomUUID(), confirmed, UUID.randomUUID(), UUID.randomUUID()));
        await().atMost(Duration.ofSeconds(30))
                .until(() -> "CANCELLATION_PENDING".equals(status(stalledCancelling))
                        && "CONFIRMED".equals(status(confirmed)));
        java.time.LocalDateTime longAgo =
                java.time.LocalDateTime.ofInstant(Instant.now().minus(Duration.ofHours(1)), java.time.ZoneOffset.UTC);
        for (UUID order : List.of(stalledPending, stalledCancelling, confirmed, movesOn)) {
            jdbc.update("UPDATE orders SET updated_at = ? WHERE id = ?", longAgo, bytes(order));
        }

        List<StalledOrder> marked = reconcile.run();

        assertThat(marked).extracting(o -> o.orderId().value()).contains(stalledPending, stalledCancelling);
        assertThat(marked).extracting(o -> o.orderId().value()).doesNotContain(fresh, confirmed);
        assertThat(marked.stream()
                        .filter(o -> o.orderId().value().equals(stalledCancelling))
                        .findFirst()
                        .orElseThrow()
                        .waitingFor())
                .contains("inventory.released");
        assertThat(status(stalledPending))
                .as("never cancelled because time passed")
                .isEqualTo("PENDING");
        assertThat(status(stalledCancelling)).isEqualTo("CANCELLATION_PENDING");
        assertThat(orderRow(stalledPending).get("stalled_since")).isNotNull();
        assertThat(orderRow(fresh).get("stalled_since")).isNull();
        assertThat(orderRow(confirmed).get("stalled_since"))
                .as("terminal orders are not reported")
                .isNull();
        assertThat(reconcile.run())
                .as("an order is marked once")
                .extracting(o -> o.orderId().value())
                .doesNotContain(stalledPending, stalledCancelling);
        assertThat(stalledOrders.countStalled().get(OrderStatus.PENDING)).isGreaterThanOrEqualTo(1);

        // an order that moves on after the mark is no longer counted as stalled...
        assertThat(orderRow(movesOn).get("stalled_since")).isNotNull();
        long cancellingStalled = stalledOrders.countStalled().get(OrderStatus.CANCELLATION_PENDING);
        publish(
                "payments.denied",
                movesOn,
                paymentsDenied(UUID.randomUUID(), movesOn, UUID.randomUUID(), UUID.randomUUID()));
        await().atMost(Duration.ofSeconds(30)).until(() -> "CANCELLATION_PENDING".equals(status(movesOn)));
        assertThat(stalledOrders.countStalled().get(OrderStatus.CANCELLATION_PENDING))
                .as("the mark of an order that progressed afterwards does not count")
                .isEqualTo(cancellingStalled);
        // ...and when it stalls again it is marked and reported again
        java.time.LocalDateTime markedEarlier =
                java.time.LocalDateTime.ofInstant(Instant.now().minus(Duration.ofHours(2)), java.time.ZoneOffset.UTC);
        jdbc.update(
                "UPDATE orders SET stalled_since = ?, updated_at = ? WHERE id = ?",
                markedEarlier,
                longAgo,
                bytes(movesOn));
        assertThat(reconcile.run()).extracting(o -> o.orderId().value()).contains(movesOn);
        assertThat(stalledOrders.countStalled().get(OrderStatus.CANCELLATION_PENDING))
                .isEqualTo(cancellingStalled + 1);

        // the late event still completes the saga, and the mark stays as history
        publish(
                "payments.authorized",
                stalledPending,
                paymentsAuthorized(UUID.randomUUID(), stalledPending, UUID.randomUUID(), UUID.randomUUID()));
        await().atMost(Duration.ofSeconds(30)).until(() -> "CONFIRMED".equals(status(stalledPending)));
        assertThat(orderRow(stalledPending).get("stalled_since")).isNotNull();
    }

    @Test
    void contradictoryEventsDeliveredConcurrentlyLeaveOneCoherentOutcomePerOrder() throws Exception {
        // authorized and denied for the same order race on the row lock: exactly one of them wins
        List<UUID> orders = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            orders.add(placeOrder());
        }
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        try {
            for (UUID order : orders) {
                UUID payment = UUID.randomUUID();
                UUID reservation = UUID.randomUUID();
                pool.submit(() -> {
                    start.await();
                    publish(
                            "payments.authorized",
                            order,
                            paymentsAuthorized(UUID.randomUUID(), order, payment, reservation));
                    return null;
                });
                pool.submit(() -> {
                    start.await();
                    publish("payments.denied", order, paymentsDenied(UUID.randomUUID(), order, payment, reservation));
                    return null;
                });
            }
            start.countDown();
        } finally {
            pool.shutdown();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            for (UUID order : orders) {
                assertThat(inboxRows("orders-service.payments.authorized", order))
                        .isEqualTo(1);
                assertThat(inboxRows("orders-service.payments.denied", order)).isEqualTo(1);
            }
        });
        for (UUID order : orders) {
            String status = status(order);
            assertThat(status).isIn("CONFIRMED", "CANCELLATION_PENDING");
            assertThat(outboxRows("orders.confirmed", order)).isEqualTo("CONFIRMED".equals(status) ? 1 : 0);
            String loser = "CONFIRMED".equals(status)
                    ? "orders-service.payments.denied"
                    : "orders-service.payments.authorized";
            assertThat(jdbc.queryForObject(
                            "SELECT outcome FROM processed_messages WHERE consumer_name = ? AND order_id = ?",
                            String.class,
                            loser,
                            bytes(order)))
                    .isEqualTo("ANOMALY");
        }
    }

    @Test
    void contractAndSemanticErrorsGoToTheDeadLetterTopic() {
        UUID broken = placeOrder();
        String wrongProducer = paymentsAuthorized(UUID.randomUUID(), broken, UUID.randomUUID(), UUID.randomUUID())
                .replace("\"producer\":\"payments-service\"", "\"producer\":\"inventory-service\"");
        publish("payments.authorized", broken, wrongProducer);
        UUID unknownOrder = UUID.randomUUID();
        publish(
                "payments.denied",
                unknownOrder,
                paymentsDenied(UUID.randomUUID(), unknownOrder, UUID.randomUUID(), UUID.randomUUID()));

        ConsumerRecord<String, String> contract =
                records("payments.authorized.orders-service.dlt", broken, 1).getFirst();
        assertThat(header(contract, "x-error-category")).isEqualTo("CONTRACT");
        ConsumerRecord<String, String> semantic =
                records("payments.denied.orders-service.dlt", unknownOrder, 1).getFirst();
        assertThat(header(semantic, "x-error-category")).isEqualTo("SEMANTIC");
        assertThat(status(broken)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE id = ?", Integer.class, bytes(unknownOrder)))
                .as("a saga event never creates an order")
                .isZero();
    }

    // ---- helpers -------------------------------------------------------------------------------------------

    private UUID placeOrder() {
        ResponseEntity<JsonNode> created = RestClient.create("http://localhost:" + port)
                .post()
                .uri("/api/v1/orders")
                .contentType(MediaType.APPLICATION_JSON)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .body("{\"customerId\":\"demo-customer-001\",\"productId\":\"" + PRODUCT
                        + "\",\"quantity\":2,\"paymentType\":\"PIX\"}")
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {})
                .toEntity(JsonNode.class);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        return UUID.fromString(created.getBody().get("orderId").asString());
    }

    private void publish(String topic, UUID orderId, String value) {
        try {
            kafka.send(topic, orderId.toString(), value).get(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("cannot publish to " + topic, ex);
        }
    }

    private static String paymentsAuthorized(UUID eventId, UUID orderId, UUID paymentId, UUID reservationId) {
        return """
                {"eventId":"%s","eventType":"payments.authorized","schemaVersion":1,"producer":"payments-service",
                 "aggregateType":"Payment","aggregateId":"%s","correlationId":"%s","causationId":"%s",
                 "occurredAt":"2026-12-14T10:00:05Z",
                 "payload":{"orderId":"%s","paymentId":"%s","reservationId":"%s","amountCents":%d,
                            "currency":"BRL","paymentType":"PIX"}}""".formatted(eventId, paymentId, orderId, UUID.randomUUID(), orderId, paymentId, reservationId, TOTAL);
    }

    private static String paymentsDenied(UUID eventId, UUID orderId, UUID paymentId, UUID reservationId) {
        return """
                {"eventId":"%s","eventType":"payments.denied","schemaVersion":1,"producer":"payments-service",
                 "aggregateType":"Payment","aggregateId":"%s","correlationId":"%s","causationId":"%s",
                 "occurredAt":"2026-12-14T10:00:05Z",
                 "payload":{"orderId":"%s","paymentId":"%s","reservationId":"%s","amountCents":%d,
                            "currency":"BRL","reason":"CARD_DECLINED"}}""".formatted(eventId, paymentId, orderId, UUID.randomUUID(), orderId, paymentId, reservationId, TOTAL);
    }

    private static String inventoryReleased(UUID eventId, UUID orderId, UUID paymentId, UUID reservationId) {
        return """
                {"eventId":"%s","eventType":"inventory.released","schemaVersion":1,"producer":"inventory-service",
                 "aggregateType":"StockReservation","aggregateId":"%s","correlationId":"%s","causationId":"%s",
                 "occurredAt":"2026-12-14T10:00:06.250Z",
                 "payload":{"orderId":"%s","reservationId":"%s","productId":"%s","quantity":2,
                            "releaseReason":"PAYMENT_DENIED","paymentId":"%s"}}""".formatted(
                        eventId, reservationId, orderId, UUID.randomUUID(), orderId, reservationId, PRODUCT, paymentId);
    }

    private static String insufficientStock(UUID eventId, UUID orderId, String reason) {
        UUID reservation = UUID.randomUUID();
        return """
                {"eventId":"%s","eventType":"inventory.insufficient-stock","schemaVersion":1,
                 "producer":"inventory-service","aggregateType":"StockReservation","aggregateId":"%s",
                 "correlationId":"%s","causationId":"%s","occurredAt":"2026-12-14T10:00:01Z",
                 "payload":{"orderId":"%s","reservationId":"%s","productId":"%s","requestedQuantity":2,
                            "reason":"%s"}}""".formatted(eventId, reservation, orderId, UUID.randomUUID(), orderId, reservation, PRODUCT, reason);
    }

    private String status(UUID order) {
        return jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, bytes(order));
    }

    private Map<String, Object> orderRow(UUID order) {
        return jdbc.queryForMap("SELECT * FROM orders WHERE id = ?", bytes(order));
    }

    private int outboxRows(String eventType, UUID order) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM outbox_events WHERE event_type = ? AND message_key = ?",
                Integer.class,
                eventType,
                order.toString());
    }

    private int inboxRows(String consumer, UUID order) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM processed_messages WHERE consumer_name = ? AND order_id = ?",
                Integer.class,
                consumer,
                bytes(order));
    }

    private String inboxOutcome(String consumer, UUID eventId) {
        List<String> outcomes = jdbc.queryForList(
                "SELECT outcome FROM processed_messages WHERE consumer_name = ? AND event_id = ?",
                String.class,
                consumer,
                bytes(eventId));
        return outcomes.isEmpty() ? null : outcomes.getFirst();
    }

    private List<ConsumerRecord<String, String>> records(String topic, UUID key, int expected) {
        List<ConsumerRecord<String, String>> found = new ArrayList<>();
        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                kafkaContainer.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "it-reader-" + UUID.randomUUID(),
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                false))) {
            List<TopicPartition> partitions = new ArrayList<>();
            for (PartitionInfo info : consumer.partitionsFor(topic, Duration.ofSeconds(10))) {
                partitions.add(new TopicPartition(topic, info.partition()));
            }
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (System.nanoTime() < deadline && found.size() < expected) {
                consumer.poll(Duration.ofMillis(500)).forEach(r -> {
                    if (key.toString().equals(r.key())) {
                        found.add(r);
                    }
                });
            }
            consumer.poll(Duration.ofSeconds(1)).forEach(r -> {
                if (key.toString().equals(r.key())) {
                    found.add(r);
                }
            });
        }
        return found;
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        var header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private static List<String> violations(String eventType, JsonNode message) {
        Path schema = Path.of("..", "contracts", "events", eventType, "v1.schema.json");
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

    private static UUID uuid(Object binary) {
        var buffer = java.nio.ByteBuffer.wrap((byte[]) binary);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    private static byte[] bytes(UUID uuid) {
        return java.nio.ByteBuffer.allocate(16)
                .putLong(uuid.getMostSignificantBits())
                .putLong(uuid.getLeastSignificantBits())
                .array();
    }
}
