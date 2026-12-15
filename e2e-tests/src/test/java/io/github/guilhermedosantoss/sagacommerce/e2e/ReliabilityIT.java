package io.github.guilhermedosantoss.sagacommerce.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.guilhermedosantoss.sagacommerce.ops.DltReplayer;
import io.github.guilhermedosantoss.sagacommerce.ops.ReadinessCheck;
import io.github.guilhermedosantoss.sagacommerce.ops.ReplayDecision;
import io.github.guilhermedosantoss.sagacommerce.ops.ReplayPolicy;
import io.github.guilhermedosantoss.sagacommerce.ops.ReplayResult;
import io.github.guilhermedosantoss.sagacommerce.ops.ReplayStatus;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;

/**
 * Reliability scenarios across the three real services (Phase 5): an outage longer than the retry budget parks the
 * event in a dead-letter topic and nothing heals by itself; the audited replay recovers it exactly once; invalid
 * events are never replayed; Kafka and MySQL outages and crashed services recover without losing or duplicating
 * effects. Containers are frozen with {@code docker pause}, the harshest outage: connections are accepted and never
 * answered.
 */
class ReliabilityIT extends SagaEndToEndTest {

    private static final Duration SAGA = Duration.ofSeconds(90);
    private static final String ORDERS_CREATED_DLT = "orders.created.inventory-service.dlt";

    @Test
    void anOutageLongerThanTheRetryBudgetParksTheEventAndTheAuditedReplayRecoversItOnce() {
        UUID product = createProduct(7_000, 5);
        UUID order;
        try (DltReplayer replayer = replayer()) {
            stack.pause(stack.postgres);
            try {
                order = placeOrder("demo-customer-r1", product, 2, "PIX");
                ReplayDecision parked = awaitParked(replayer, ORDERS_CREATED_DLT, order);
                assertThat(parked.record().errorCategory()).contains("TECHNICAL");
                assertThat(parked.record().originalTopic()).contains("orders.created");
                assertThat(parked.verdict()).isEqualTo(ReplayDecision.Verdict.ELIGIBLE);

                // the gate refuses while the cause is still there: no publication, no audit line
                assertThatThrownBy(() -> replayer.replay(
                                ORDERS_CREATED_DLT,
                                List.of(parked.record().coordinates()),
                                "e2e-operator",
                                "too early",
                                false,
                                inventoryReady()))
                        .hasMessageContaining("not ready");
                // an operator who skips the gate sends it straight back into the failure: it is parked again
                replayer.replay(
                        ORDERS_CREATED_DLT,
                        List.of(parked.record().coordinates()),
                        "e2e-operator",
                        "replayed without the readiness gate",
                        false,
                        ReadinessCheck.none());
                await().atMost(SAGA).untilAsserted(() -> assertThat(replayer.status(ORDERS_CREATED_DLT))
                        .anySatisfy(s -> {
                            assertThat(s.audit().dltRecord())
                                    .isEqualTo(parked.record().coordinates());
                            assertThat(s.state()).isEqualTo(ReplayStatus.State.PARKED_AGAIN);
                        }));
            } finally {
                stack.unpause(stack.postgres);
            }

            // meanwhile the Orders reconciliation flags the order, without touching its status
            await().atMost(SAGA).until(() -> orderRow(order).get("stalled_since") != null);
            assertThat(orderRow(order).get("status")).isEqualTo("PENDING");

            // the database is back, but nothing reprocesses a parked event by itself
            await().atMost(SAGA).ignoreExceptions().until(() -> inventoryReadiness() == 200);
            sleep(Duration.ofSeconds(5));
            assertThat(reservationStatus(order))
                    .as("still parked: no automatic recovery")
                    .isNull();
            assertThat(orderRow(order).get("status")).isEqualTo("PENDING");

            List<ReplayResult> replay = replayer.replay(
                    ORDERS_CREATED_DLT, List.of(), "e2e-operator", "postgres is back", false, inventoryReady());
            assertThat(replay.stream().filter(r -> order.toString().equals(key(replayer, r.dltRecord()))))
                    .extracting(ReplayResult::outcome)
                    .containsExactlyInAnyOrder(
                            ReplayResult.Outcome.SKIPPED_ALREADY_REPLAYED, ReplayResult.Outcome.REPLAYED);

            awaitOrderStatus(order, "CONFIRMED", SAGA);
            await().atMost(SAGA).until(() -> "CONFIRMED".equals(reservationStatus(order)));
            awaitBalances(product, SAGA, 3, 0, 2);
            await().atMost(SAGA).untilAsserted(() -> assertThat(replayer.status(ORDERS_CREATED_DLT))
                    .anySatisfy(s -> assertThat(s.state()).isEqualTo(ReplayStatus.State.CONSUMED)));

            // a second replay run finds nothing to do, and even a duplicate publication changes nothing
            assertThat(replayer.replay(ORDERS_CREATED_DLT, List.of(), "e2e-operator", "again", false, inventoryReady()))
                    .noneMatch(r -> r.outcome() == ReplayResult.Outcome.REPLAYED);
            RecordMetadata duplicate = republish("orders.created", order, ordersCreatedOf(order));
            awaitConsumed("inventory-service.orders.created", duplicate); // the duplicate really went through
            awaitBalances(product, SAGA, 3, 0, 2);
            assertThat(count(inventoryDb(), "SELECT COUNT(*) FROM stock_reservations WHERE order_id = ?", order))
                    .isEqualTo(1);
            assertThat(paymentCount(order)).isEqualTo(1);
            assertThat(counts(sagaEvents(order, 4)))
                    .containsEntry("inventory.reserved", 1)
                    .containsEntry("payments.authorized", 1)
                    .containsEntry("orders.confirmed", 1);
        }
    }

    @Test
    void anInvalidEventIsParkedForInvestigationAndNeverReplayed() {
        UUID order = UUID.randomUUID();
        // produced by the wrong service: a contract violation, the same every time it is read
        republish(
                "orders.created",
                order,
                syntheticOrdersCreated(order).replace("\"orders-service\"", "\"payments-service\""));

        try (DltReplayer replayer = replayer()) {
            ReplayDecision parked = awaitParked(replayer, ORDERS_CREATED_DLT, order);
            assertThat(parked.record().errorCategory()).contains("CONTRACT");
            assertThat(parked.verdict()).isEqualTo(ReplayDecision.Verdict.MANUAL);

            List<ReplayResult> results = replayer.replay(
                    ORDERS_CREATED_DLT,
                    List.of(parked.record().coordinates()),
                    "e2e-operator",
                    "try anyway",
                    false,
                    inventoryReady());
            assertThat(results).singleElement().satisfies(r -> assertThat(r.outcome())
                    .isEqualTo(ReplayResult.Outcome.SKIPPED_MANUAL));
        }
        assertThat(reservationStatus(order)).isNull();
    }

    @Test
    void ordersAreAcceptedWhileKafkaIsDownAndTheSagaCompletesWhenItReturns() {
        UUID product = createProduct(3_300, 4);
        UUID order;
        stack.pause(stack.kafka);
        try {
            order = placeOrder("demo-customer-r3", product, 1, "PIX");
            sleep(Duration.ofSeconds(3));
            // committed with the order; PENDING, or IN_FLIGHT while the relay waits for the broker's ack
            assertThat(outbox(ordersDb(), order))
                    .as("the event waits in the outbox, never lost and not marked sent")
                    .singleElement()
                    .isIn("orders.created:PENDING", "orders.created:IN_FLIGHT");
        } finally {
            stack.unpause(stack.kafka);
        }
        awaitOrderStatus(order, "CONFIRMED", SAGA);
        awaitBalances(product, SAGA, 3, 0, 1);
        assertThat(counts(sagaEvents(order, 4))).containsEntry("orders.created", 1);
    }

    @Test
    void aShortMySqlOutageIsAbsorbedByTheRetriesWithoutAnyDeadLetter() {
        UUID product = createProduct(2_200, 4);
        stack.pause(stack.mysql);
        UUID order;
        try {
            // bounded, not instant: the request may wait for a pool slot (5 s) and then for the socket timeout of a
            // connection that froze mid-query (5 s here, 30 s in production)
            long started = System.nanoTime();
            Response refused = post(
                    "orders-service",
                    "/api/v1/orders",
                    UUID.randomUUID().toString(),
                    "{\"customerId\":\"demo-customer-r4\",\"productId\":\"%s\",\"quantity\":1,\"paymentType\":\"PIX\"}"
                            .formatted(product),
                    Duration.ofSeconds(25));
            Duration took = Duration.ofNanos(System.nanoTime() - started);
            assertThat(refused.status())
                    .as("the command is refused explicitly, with no effect")
                    .isEqualTo(503);
            assertThat(took).as("refused within the configured bounds").isLessThan(Duration.ofSeconds(20));
        } finally {
            stack.unpause(stack.mysql);
        }
        String key = UUID.randomUUID().toString();
        Response accepted = placeOrder(key, "demo-customer-r4", product, 1, "PIX");
        assertThat(accepted.status()).isEqualTo(201);
        order = UUID.fromString(accepted.body().get("orderId").asString());
        assertThat(orderRow(order).get("status"))
                .as("the saga is still in flight when MySQL freezes: Orders and Payments need it to finish")
                .isEqualTo("PENDING");
        // freeze MySQL for a moment while the saga is in flight: the consumers' retries cover it
        stack.pause(stack.mysql);
        sleep(Duration.ofSeconds(2));
        stack.unpause(stack.mysql);

        awaitOrderStatus(order, "CONFIRMED", SAGA);
        awaitBalances(product, SAGA, 3, 0, 1);
        try (DltReplayer replayer = replayer()) {
            for (String dlt : replayer.inventory().keySet()) {
                assertThat(replayer.plan(dlt))
                        .noneMatch(d -> order.toString().equals(d.record().key()));
            }
        }
    }

    @Test
    void crashedServicesResumeFromTheirCommittedState() {
        UUID product = createProduct(4_100, 4);
        ServiceProcess inventory = stack.service("inventory-service");
        ServiceProcess payments = stack.service("payments-service");

        inventory.kill();
        UUID first;
        try {
            first = placeOrder("demo-customer-r5", product, 1, "PIX");
            sleep(Duration.ofSeconds(2));
            assertThat(reservationStatus(first))
                    .as("nobody consumed orders.created")
                    .isNull();
        } finally {
            inventory.start();
            stack.awaitConsumersAssigned(Duration.ofSeconds(120));
        }
        awaitOrderStatus(first, "CONFIRMED", SAGA);

        // a payment whose provider answer is lost stays UNKNOWN; the Payments JVM crashes before reconciling it
        UUID second = placeOrder("sim-timeout-r5", product, 1, "PIX");
        await().atMost(SAGA)
                .until(() -> paymentCount(second) == 1
                        && "UNKNOWN".equals(paymentRow(second).get("status")));
        payments.kill();
        try {
            assertThat(paymentRow(second).get("status")).isEqualTo("UNKNOWN");
        } finally {
            payments.start();
            stack.awaitConsumersAssigned(Duration.ofSeconds(120));
        }
        awaitOrderStatus(second, "CONFIRMED", SAGA);
        assertThat(paymentRow(second).get("status")).isEqualTo("AUTHORIZED");
        assertThat(count(
                        paymentsDb(),
                        "SELECT COUNT(*) FROM sim_provider_transactions WHERE idempotency_key = ?",
                        uuid(paymentRow(second).get("id")).toString()))
                .as("one charge across the crash")
                .isEqualTo(1);
        awaitBalances(product, SAGA, 2, 0, 2);
    }

    @Test
    void aCompensationWaitsWhileInventoryIsDownAndIsAppliedOnceWhenItReturns() {
        // E2E-11: CREDIT_CARD above R$ 1.000,00 is declined; Inventory is down when the denial arrives
        UUID product = createProduct(150_000, 3);
        ServiceProcess inventory = stack.service("inventory-service");
        ServiceProcess payments = stack.service("payments-service");

        payments.kill();
        UUID order;
        try {
            order = placeOrder("demo-customer-r6", product, 1, "CREDIT_CARD");
            await().atMost(SAGA).until(() -> "RESERVED".equals(reservationStatus(order)));
            // only once inventory.reserved left Inventory's outbox: otherwise Payments has nothing to decide on
            await().atMost(SAGA).untilAsserted(() -> assertThat(outbox(inventoryDb(), order))
                    .containsExactly("inventory.reserved:SENT"));
            inventory.kill();
        } finally {
            payments.start();
        }
        try {
            // the killed Payments member stays in its group until the session timeout (45 s) before the new one
            // gets the partitions, hence the longer wait
            awaitOrderStatus(order, "CANCELLATION_PENDING", SAGA.plusSeconds(60));
            sleep(Duration.ofSeconds(3));
            assertThat(orderRow(order).get("status"))
                    .as("never cancelled without the evidence of the release")
                    .isEqualTo("CANCELLATION_PENDING");
            assertThat(reservationStatus(order)).isEqualTo("RESERVED");
            assertThat(balances(product)).containsExactly(2, 1, 0);
        } finally {
            inventory.start();
            stack.awaitConsumersAssigned(Duration.ofSeconds(120));
        }

        awaitOrderStatus(order, "CANCELLED", SAGA);
        assertThat(reservationStatus(order)).isEqualTo("RELEASED");
        awaitBalances(product, SAGA, 3, 0, 0);
        assertThat(paymentRow(order).get("status")).isEqualTo("DENIED");
        await().atMost(SAGA).untilAsserted(() -> assertThat(outbox(inventoryDb(), order))
                .containsExactlyInAnyOrder("inventory.reserved:SENT", "inventory.released:SENT"));
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    private static DltReplayer replayer() {
        return new DltReplayer(stack.kafka.getBootstrapServers(), new ReplayPolicy(3), Clock.systemUTC());
    }

    private static ReadinessCheck inventoryReady() {
        return ReadinessCheck.http(stack.service("inventory-service")
                .uri("/actuator/health/readiness")
                .toString());
    }

    private static int inventoryReadiness() {
        return get("inventory-service", "/actuator/health/readiness").status();
    }

    /** Waits until a record of this order is parked in the dead-letter topic and returns the newest one. */
    private static ReplayDecision awaitParked(DltReplayer replayer, String dlt, UUID order) {
        await().atMost(SAGA).pollInterval(Duration.ofSeconds(1)).until(() -> replayer.plan(dlt).stream()
                .anyMatch(d -> order.toString().equals(d.record().key())));
        List<ReplayDecision> parked = replayer.plan(dlt).stream()
                .filter(d -> order.toString().equals(d.record().key()))
                .toList();
        return parked.getLast();
    }

    private static String key(DltReplayer replayer, String coordinates) {
        String dlt = coordinates.substring(0, coordinates.indexOf(':'));
        return replayer.plan(dlt).stream()
                .filter(d -> d.record().coordinates().equals(coordinates))
                .map(d -> d.record().key())
                .findFirst()
                .orElse(null);
    }

    /** The orders.created event the Orders service published for this order, read back from its outbox. */
    private static String ordersCreatedOf(UUID order) {
        List<Map<String, Object>> rows = rows(
                ordersDb(),
                "SELECT payload FROM outbox_events WHERE event_type = 'orders.created' AND message_key = ?",
                order.toString());
        assertThat(rows)
                .as("the event republished must be the one Orders really produced")
                .hasSize(1);
        return String.valueOf(rows.getFirst().get("payload"));
    }

    /** A well-formed orders.created for an order that does not exist (only for the invalid-event test). */
    private static String syntheticOrdersCreated(UUID order) {
        return """
                {"eventId":"%s","eventType":"orders.created","schemaVersion":1,"producer":"orders-service",
                 "aggregateType":"Order","aggregateId":"%s","correlationId":"%s","causationId":null,
                 "occurredAt":"2026-12-15T10:00:00Z",
                 "payload":{"orderId":"%s","customerId":"demo-customer-001","productId":"%s","quantity":1,
                            "paymentType":"PIX"}}""".formatted(UUID.randomUUID(), order, order, order, UUID.randomUUID());
    }

    /** Waits until {@code group} committed past {@code record}: it was delivered and processed (or deduplicated). */
    private static void awaitConsumed(String group, RecordMetadata record) {
        TopicPartition partition = new TopicPartition(record.topic(), record.partition());
        try (Admin admin =
                Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, stack.kafka.getBootstrapServers()))) {
            await().atMost(SAGA).pollInterval(Duration.ofMillis(500)).until(() -> {
                OffsetAndMetadata committed = admin.listConsumerGroupOffsets(group)
                        .partitionsToOffsetAndMetadata()
                        .get(10, TimeUnit.SECONDS)
                        .get(partition);
                return committed != null && committed.offset() > record.offset();
            });
        }
    }

    private static RecordMetadata republish(String topic, UUID key, String value) {
        Map<String, Object> config = Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, stack.kafka.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        try (var producer = new KafkaProducer<String, String>(config)) {
            return producer.send(new ProducerRecord<>(topic, key.toString(), value))
                    .get(10, TimeUnit.SECONDS);
        } catch (Exception ex) {
            throw new IllegalStateException("cannot publish to " + topic, ex);
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
