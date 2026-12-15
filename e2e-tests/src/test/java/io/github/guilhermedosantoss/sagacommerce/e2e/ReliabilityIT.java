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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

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
        assertThat(attemptResults(uuid(paymentRow(second).get("id"))))
                .as(
                        "the attempt the crash interrupted is UNKNOWN; the next one reconciles by status, never re-authorizes")
                .last()
                .isEqualTo("RECONCILE:AUTHORIZED");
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

    @Test
    void twoPaymentsInstancesShareTheWorkWithoutProcessingAnyPaymentTwice() throws Exception {
        // E2E-19: two JVMs of Payments in the same consumer group and on the same database. The group splits the
        // partitions of inventory.reserved, and both workers claim pending payments under lease and fencing.
        ServiceProcess second = stack.anotherInstance("payments-service");
        second.start();
        try {
            stack.awaitConsumersAssigned(Duration.ofSeconds(120));
            assertThat(members("payments-service.inventory.reserved"))
                    .as("both JVMs consume")
                    .isEqualTo(2);
            UUID product = createProduct(1_000, 20);
            List<UUID> orders = java.util.stream.IntStream.range(0, 12)
                    .parallel()
                    .mapToObj(i -> placeOrder("demo-customer-r8-" + i, product, 1, "PIX"))
                    .toList();

            for (UUID order : orders) {
                awaitOrderStatus(order, "CONFIRMED", SAGA);
            }
            awaitBalances(product, SAGA, 8, 0, 12);
            for (UUID order : orders) {
                assertThat(paymentCount(order)).as("one payment for " + order).isEqualTo(1);
                assertThat(charges(order)).as("one charge for " + order).isEqualTo(1);
                // the two counts above hold by construction (unique keys); this is what proves that no payment was
                // claimed or sent to the provider by both JVMs
                assertThat(attemptResults(uuid(paymentRow(order).get("id"))))
                        .as("one attempt, no FENCED or RECONCILE: exactly one JVM processed " + order)
                        .containsExactly("AUTHORIZE:AUTHORIZED");
            }
            assertThat(orphanProviderCharges()).isZero();
        } finally {
            second.stop();
            stack.awaitConsumersAssigned(Duration.ofSeconds(120));
        }
    }

    /**
     * E2E-15 in one test through the real relay: Orders' relay dies after the broker acknowledged orders.created and
     * before marking it SENT. The test leaves the outbox row in exactly that state (IN_FLIGHT, a lease owned by a
     * relay that no longer exists and has expired, the event already in Kafka) instead of killing the JVM at that
     * instant, which nothing outside the relay could time deterministically; no fault-injection hook is added to
     * production code. The live relay reclaims the row and publishes the same event again; the saga ignores the
     * duplicate. The crash of a real relay process at that point is covered by
     * MySqlOutboxRelayIT.republishesWithTheSameEventIdAfterACrashAndFencesTheStaleRelay.
     */
    @Test
    void aRelayThatDiedAfterTheBrokerAckRepublishesAndTheSagaIgnoresTheDuplicate() throws Exception {
        UUID product = createProduct(5_000, 3);
        UUID order = placeOrder("demo-customer-r15", product, 1, "PIX");
        awaitOrderStatus(order, "CONFIRMED", SAGA);
        awaitBalances(product, SAGA, 2, 0, 1);
        await().atMost(SAGA).until(() -> outboxSettled(Set.of(order)));
        Map<String, Object> before = effects(product, Set.of(order), true);
        String eventId = sagaEvents(order, 4)
                .get("orders.created")
                .getFirst()
                .get("eventId")
                .asString();

        assertThat(execute(
                        ordersDb(),
                        "UPDATE outbox_events SET status = 'IN_FLIGHT', published_at = NULL,"
                                + " lease_owner = 'orders-relay-died-after-ack',"
                                + " lease_until = UTC_TIMESTAMP(6) - INTERVAL 1 SECOND"
                                + " WHERE event_type = 'orders.created' AND message_key = ? AND status = 'SENT'",
                        order.toString()))
                .isEqualTo(1);
        await().atMost(SAGA).until(() -> outbox(ordersDb(), order).contains("orders.created:SENT"));

        List<JsonNode> published = sagaEvents(order, 5).get("orders.created");
        assertThat(published)
                .as("published twice by the outbox, with the same eventId: at-least-once")
                .hasSize(2)
                .allSatisfy(event -> assertThat(event.get("eventId").asString()).isEqualTo(eventId));
        Map<TopicPartition, Long> partitions = firstOffsets("orders.created", Set.of(order));
        endOffsets(partitions.keySet())
                .forEach((partition, end) -> awaitConsumed("inventory-service.orders.created", partition, end));
        assertThat(effects(product, Set.of(order), true))
                .as("the Inbox discarded the duplicate: same states, balances, payments, charges and events")
                .isEqualTo(before);
    }

    @Test
    void everyConsumerRedeliveredAfterItsCommitProducesNoSecondEffect() throws Exception {
        // E2E-06: a consumer that crashes after its database commit but before the offset is stored receives the same
        // records again. Here the eight consumer groups are all rewound at once, after three finished sagas that
        // together touch the seven topics (confirmed, payment denied, insufficient stock).
        UUID product = createProduct(30_000, 6);
        Set<UUID> orders = threeFinishedSagas(product, "demo-customer-r7");
        Map<String, Object> before = effects(product, orders, true);

        redeliverEverythingOf(orders);

        assertThat(effects(product, orders, true))
                .as("no consumer produced a second effect: same states, balances, payments, charges and events")
                .isEqualTo(before);
    }

    @Test
    void aRedeliveryAfterTheInboxRetentionStillProducesNoSecondEffect() throws Exception {
        // The inbox keeps processed events for 30 days. After that, only the business guards stand: UNIQUE(order_id)
        // of reservations and payments, and the state machines (terminal states answer NO_OP or ANOMALY). This also
        // covers a DLT replay of a very old event, which reaches every consumer group of its original topic.
        UUID product = createProduct(30_000, 6);
        Set<UUID> orders = threeFinishedSagas(product, "demo-customer-r9");
        Map<String, Object> before = effects(product, orders, false);
        for (UUID order : orders) {
            execute(ordersDb(), "DELETE FROM processed_messages WHERE order_id = ?", bytes(order));
            execute(paymentsDb(), "DELETE FROM processed_messages WHERE order_id = ?", bytes(order));
            execute(inventoryDb(), "DELETE FROM processed_messages WHERE order_id = ?", order);
        }

        redeliverEverythingOf(orders);

        assertThat(effects(product, orders, false))
                .as("without the inbox, the business guards alone prevent any second effect or event")
                .isEqualTo(before);
        for (UUID order : orders) {
            assertThat(inboxRows(order))
                    .as("every consumer received the old event again and recognised it as already applied")
                    .isNotEmpty()
                    .allMatch(row -> row.endsWith(":NO_OP"));
        }
    }

    /** Places a confirmed, a payment-denied and an insufficient-stock order (5 units are left afterwards). */
    private static Set<UUID> threeFinishedSagas(UUID product, String customer) {
        UUID confirmed = placeOrder(customer, product, 1, "PIX");
        awaitOrderStatus(confirmed, "CONFIRMED", SAGA);
        UUID denied = placeOrder(customer, product, 4, "CREDIT_CARD"); // R$ 1.200,00: declined
        awaitOrderStatus(denied, "CANCELLED", SAGA);
        UUID rejected = placeOrder(customer, product, 10, "PIX"); // 5 left
        awaitOrderStatus(rejected, "CANCELLED", SAGA);
        awaitBalances(product, SAGA, 5, 0, 1);
        Set<UUID> orders = Set.of(confirmed, denied, rejected);
        await().atMost(SAGA).until(() -> outboxSettled(orders));
        return orders;
    }

    /**
     * Stops the three services, rewinds the eight consumer groups to the first record of these orders (as if no
     * offset had been stored after the database commit), restarts them and waits until every rewound record was
     * delivered again.
     */
    private static void redeliverEverythingOf(Set<UUID> orders) throws Exception {
        List<ServiceProcess> services = List.of(
                stack.service("orders-service"), stack.service("inventory-service"), stack.service("payments-service"));
        Map<String, Map<TopicPartition, Long>> consumedUpTo = new LinkedHashMap<>();
        services.forEach(ServiceProcess::stop);
        try (Admin admin =
                Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, stack.kafka.getBootstrapServers()))) {
            for (String group : SagaStack.CONSUMER_GROUPS) {
                String topic = group.substring(group.indexOf('.') + 1);
                Map<TopicPartition, Long> first = firstOffsets(topic, orders);
                assertThat(first).as("the sagas left records on " + topic).isNotEmpty();
                await().atMost(Duration.ofSeconds(60)).until(() -> admin.describeConsumerGroups(List.of(group))
                        .all()
                        .get(10, TimeUnit.SECONDS)
                        .get(group)
                        .members()
                        .isEmpty());
                Map<TopicPartition, OffsetAndMetadata> rewind = new HashMap<>();
                first.forEach((partition, offset) -> rewind.put(partition, new OffsetAndMetadata(offset)));
                admin.alterConsumerGroupOffsets(group, rewind).all().get(10, TimeUnit.SECONDS);
                consumedUpTo.put(group, endOffsets(first.keySet()));
            }
        } finally {
            services.forEach(ServiceProcess::start);
            stack.awaitConsumersAssigned(Duration.ofSeconds(120));
        }
        consumedUpTo.forEach((group, ends) -> ends.forEach((partition, end) -> awaitConsumed(group, partition, end)));
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    private static DltReplayer replayer() {
        return new DltReplayer(stack.kafka.getBootstrapServers(), new ReplayPolicy(3), Clock.systemUTC());
    }

    private static ReadinessCheck inventoryReady() {
        return ReadinessCheck.http(stack.service("inventory-service")
                .managementUri("/actuator/health/readiness")
                .toString());
    }

    private static int inventoryReadiness() {
        try {
            return java.net.http.HttpClient.newHttpClient()
                    .send(
                            java.net.http.HttpRequest.newBuilder(stack.service("inventory-service")
                                            .managementUri("/actuator/health/readiness"))
                                    .timeout(Duration.ofSeconds(5))
                                    .build(),
                            java.net.http.HttpResponse.BodyHandlers.discarding())
                    .statusCode();
        } catch (java.io.IOException ex) {
            return -1;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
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

    /** Everything a consumer could change for these orders, in the three databases. */
    private static Map<String, Object> effects(UUID product, Set<UUID> orders, boolean withInbox) {
        Map<String, Object> effects = new LinkedHashMap<>();
        effects.put("balances", balances(product));
        for (UUID order : orders.stream().sorted().toList()) {
            Map<String, Object> row = orderRow(order);
            effects.put(
                    order + " order",
                    List.of(
                            String.valueOf(row.get("status")),
                            String.valueOf(row.get("cancellation_reason")),
                            String.valueOf(row.get("payment_outcome")),
                            String.valueOf(row.get("stock_released_at"))));
            effects.put(order + " reservation", reservationStatus(order));
            effects.put(order + " payments", paymentCount(order));
            effects.put(order + " charges", charges(order));
            effects.put(
                    order + " outbox",
                    List.of(outbox(ordersDb(), order), outbox(inventoryDb(), order), outbox(paymentsDb(), order)));
            if (withInbox) {
                effects.put(order + " inbox", inboxRows(order));
            }
        }
        return effects;
    }

    /** Charges the simulated provider holds for the payment of this order. */
    private static long charges(UUID order) {
        return count(
                paymentsDb(),
                "SELECT COUNT(*) FROM sim_provider_transactions t JOIN payments p"
                        + " ON t.idempotency_key = p.provider_idempotency_key WHERE p.order_id = ?",
                bytes(order));
    }

    private static int members(String group) throws Exception {
        try (Admin admin =
                Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, stack.kafka.getBootstrapServers()))) {
            return admin.describeConsumerGroups(List.of(group))
                    .all()
                    .get(10, TimeUnit.SECONDS)
                    .get(group)
                    .members()
                    .size();
        }
    }

    /** The inbox rows of this order in the three services, as {@code consumer:outcome}. */
    private static List<String> inboxRows(UUID order) {
        List<String> rows = new java.util.ArrayList<>();
        rows.addAll(inbox(ordersDb(), order, true));
        rows.addAll(inbox(inventoryDb(), order, false));
        rows.addAll(inbox(paymentsDb(), order, true));
        return rows;
    }

    private static boolean outboxSettled(Set<UUID> orders) {
        return orders.stream()
                .flatMap(order -> java.util.stream.Stream.of(
                        outbox(ordersDb(), order), outbox(inventoryDb(), order), outbox(paymentsDb(), order)))
                .flatMap(List::stream)
                .allMatch(row -> row.endsWith(":SENT"));
    }

    /** Per partition of {@code topic}, the offset of the first record keyed by one of {@code orders}. */
    private static Map<TopicPartition, Long> firstOffsets(String topic, Set<UUID> orders) {
        Set<String> keys = new HashSet<>();
        orders.forEach(order -> keys.add(order.toString()));
        Map<TopicPartition, Long> first = new HashMap<>();
        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, stack.kafka.getBootstrapServers(),
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class))) {
            List<TopicPartition> partitions = consumer.partitionsFor(topic, Duration.ofSeconds(10)).stream()
                    .map(info -> new TopicPartition(topic, info.partition()))
                    .toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (partitions.stream().anyMatch(p -> consumer.position(p) < ends.get(p))
                    && System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (keys.contains(record.key())) {
                        first.merge(new TopicPartition(record.topic(), record.partition()), record.offset(), Math::min);
                    }
                }
            }
        }
        return first;
    }

    private static Map<TopicPartition, Long> endOffsets(Set<TopicPartition> partitions) {
        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, stack.kafka.getBootstrapServers(),
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class))) {
            return new HashMap<>(consumer.endOffsets(partitions));
        }
    }

    private static void awaitConsumed(String group, TopicPartition partition, long end) {
        try (Admin admin =
                Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, stack.kafka.getBootstrapServers()))) {
            await().atMost(SAGA).pollInterval(Duration.ofMillis(500)).until(() -> {
                OffsetAndMetadata committed = admin.listConsumerGroupOffsets(group)
                        .partitionsToOffsetAndMetadata()
                        .get(10, TimeUnit.SECONDS)
                        .get(partition);
                return committed != null && committed.offset() >= end;
            });
        }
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
