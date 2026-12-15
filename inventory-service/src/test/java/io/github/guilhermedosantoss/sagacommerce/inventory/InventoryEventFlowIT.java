package io.github.guilhermedosantoss.sagacommerce.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.AbstractMessageListenerContainer;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.MessageListenerContainer;
import tools.jackson.databind.JsonNode;

/**
 * Inventory gate, event side: real Kafka records go through the listeners, the inbox, the domain and the
 * outbox, and the produced events come back from Kafka (E2E-01/02/03 Inventory part, E2E-04, E2E-06,
 * E2E-08, E2E-16, E2E-17 Inventory part).
 */
class InventoryEventFlowIT extends InventoryIntegrationTest {

    private static final String RESERVE_CONSUMER = "inventory-service.orders.created";
    private static final String CONFIRM_CONSUMER = "inventory-service.orders.confirmed";
    private static final String RELEASE_CONSUMER = "inventory-service.payments.denied";

    @Autowired
    private Admin sagaKafkaAdminClient;

    @Autowired
    private KafkaListenerEndpointRegistry listeners;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private CommonErrorHandler errorHandler;

    @Test
    void ordersCreatedReservesStockAndPublishesASchemaValidInventoryReserved() {
        UUID product = createProduct("Keyboard", 12_990, 5);
        UUID order = UUID.randomUUID();
        UUID event = UUID.randomUUID();

        publish("orders.created", order, ordersCreated(event, order, product, 2));

        Map<String, Object> reservation = awaitReservation(order);
        assertThat(reservation.get("status")).isEqualTo("RESERVED");
        assertThat(reservation.get("unit_price_cents")).isEqualTo(12_990L);
        assertThat(reservation.get("total_amount_cents")).isEqualTo(25_980L);
        assertThat(balances(product)).containsExactly(3, 2, 0);
        assertThat(inboxOutcome(RESERVE_CONSUMER, event)).isEqualTo("APPLIED");

        ConsumerRecord<String, String> record =
                records("inventory.reserved", order, 1).getFirst();
        JsonNode envelope = JSON.readTree(record.value());
        assertThat(EventContracts.violations("inventory.reserved", envelope)).isEmpty();
        assertThat(envelope.get("causationId").asString()).isEqualTo(event.toString());
        assertThat(envelope.get("correlationId").asString()).isEqualTo(order.toString());
        assertThat(envelope.get("aggregateId").asString())
                .isEqualTo(reservation.get("id").toString());
        assertThat(header(record, "event-id")).isEqualTo(envelope.get("eventId").asString());
    }

    @Test
    void insufficientStockAndUnknownProductAreDurableRejectionsThatMoveNothing() {
        UUID product = createProduct("Monitor", 89_900, 1);
        UUID tooMany = UUID.randomUUID();
        UUID unknown = UUID.randomUUID();

        publish("orders.created", tooMany, ordersCreated(UUID.randomUUID(), tooMany, product, 2));
        publish("orders.created", unknown, ordersCreated(UUID.randomUUID(), unknown, UUID.randomUUID(), 1));

        assertThat(awaitReservation(tooMany).get("rejection_reason")).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(awaitReservation(unknown).get("rejection_reason")).isEqualTo("PRODUCT_NOT_FOUND");
        assertThat(balances(product)).containsExactly(1, 0, 0);
        JsonNode rejected = JSON.readTree(
                records("inventory.insufficient-stock", tooMany, 1).getFirst().value());
        assertThat(EventContracts.violations("inventory.insufficient-stock", rejected))
                .isEmpty();
        assertThat(rejected.get("payload").get("reason").asString()).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(outboxRows("inventory.reserved", tooMany)).isZero();
        assertThat(records("inventory.reserved", tooMany, 0)).isEmpty();
    }

    @Test
    void ordersConfirmedMovesReservedUnitsToSoldWithoutAnEvent() {
        UUID product = createProduct("Mouse", 5_000, 4);
        UUID order = reserve(product, 3);
        UUID reservation = (UUID) awaitReservation(order).get("id");
        UUID confirmation = UUID.randomUUID();

        publish("orders.confirmed", order, ordersConfirmed(confirmation, order, reservation));

        await().atMost(Duration.ofSeconds(30)).until(() -> "CONFIRMED".equals(reservationStatus(order)));
        assertThat(balances(product)).containsExactly(1, 0, 3);
        assertThat(inboxOutcome(CONFIRM_CONSUMER, confirmation)).isEqualTo("APPLIED");
    }

    @Test
    void paymentsDeniedReleasesTheReservationExactlyOnceAndPublishesInventoryReleased() {
        UUID product = createProduct("Headset", 30_000, 2);
        UUID order = reserve(product, 2);
        UUID reservation = (UUID) awaitReservation(order).get("id");
        UUID denial = UUID.randomUUID();
        UUID payment = UUID.randomUUID();
        String denied = paymentsDenied(denial, order, reservation, payment, 60_000);

        publish("payments.denied", order, denied);
        publish("payments.denied", order, denied); // redelivery of the same event

        await().atMost(Duration.ofSeconds(30)).until(() -> "RELEASED".equals(reservationStatus(order)));
        await().atMost(Duration.ofSeconds(10)).until(() -> balances(product).equals(List.of(2, 0, 0)));
        List<ConsumerRecord<String, String>> released = records("inventory.released", order, 1);
        assertThat(released).hasSize(1);
        JsonNode envelope = JSON.readTree(released.getFirst().value());
        assertThat(EventContracts.violations("inventory.released", envelope)).isEmpty();
        assertThat(envelope.get("causationId").asString()).isEqualTo(denial.toString());
        assertThat(envelope.get("payload").get("paymentId").asString()).isEqualTo(payment.toString());
        assertThat(balances(product)).containsExactly(2, 0, 0);
    }

    @Test
    void aDuplicatedOrdersCreatedHasNoSecondEffect() {
        UUID product = createProduct("Webcam", 20_000, 10);
        UUID order = UUID.randomUUID();
        String event = ordersCreated(UUID.randomUUID(), order, product, 2);
        // same event three times, plus the same fact re-emitted with a new eventId (producer bug)
        publish("orders.created", order, event);
        publish("orders.created", order, event);
        publish("orders.created", order, event);
        UUID reissued = UUID.randomUUID();
        publish("orders.created", order, ordersCreated(reissued, order, product, 2));

        awaitReservation(order);
        await().atMost(Duration.ofSeconds(30)).until(() -> inboxOutcome(RESERVE_CONSUMER, reissued) != null);
        assertThat(reservationCount(order)).isEqualTo(1);
        assertThat(balances(product)).containsExactly(8, 2, 0);
        assertThat(inboxOutcome(RESERVE_CONSUMER, reissued)).isEqualTo("NO_OP");
        assertThat(records("inventory.reserved", order, 1)).hasSize(1);
    }

    @Test
    void aReleasedReservationIsNeverConfirmedAndTheAnomalyIsRecorded() {
        UUID product = createProduct("Chair", 99_000, 1);
        UUID order = reserve(product, 1);
        UUID reservation = (UUID) awaitReservation(order).get("id");
        publish(
                "payments.denied",
                order,
                paymentsDenied(UUID.randomUUID(), order, reservation, UUID.randomUUID(), 99_000));
        await().atMost(Duration.ofSeconds(30)).until(() -> "RELEASED".equals(reservationStatus(order)));
        UUID lateConfirmation = UUID.randomUUID();

        publish("orders.confirmed", order, ordersConfirmed(lateConfirmation, order, reservation));

        await().atMost(Duration.ofSeconds(30)).until(() -> inboxOutcome(CONFIRM_CONSUMER, lateConfirmation) != null);
        assertThat(inboxOutcome(CONFIRM_CONSUMER, lateConfirmation)).isEqualTo("ANOMALY");
        assertThat(reservationStatus(order)).isEqualTo("RELEASED");
        assertThat(balances(product)).containsExactly(1, 0, 0);
    }

    @Test
    void aConfirmedReservationIsNeverReleased() {
        UUID product = createProduct("Desk", 150_000, 1);
        UUID order = reserve(product, 1);
        UUID reservation = (UUID) awaitReservation(order).get("id");
        publish("orders.confirmed", order, ordersConfirmed(UUID.randomUUID(), order, reservation));
        await().atMost(Duration.ofSeconds(30)).until(() -> "CONFIRMED".equals(reservationStatus(order)));
        UUID lateDenial = UUID.randomUUID();

        publish("payments.denied", order, paymentsDenied(lateDenial, order, reservation, UUID.randomUUID(), 150_000));

        await().atMost(Duration.ofSeconds(30)).until(() -> inboxOutcome(RELEASE_CONSUMER, lateDenial) != null);
        assertThat(inboxOutcome(RELEASE_CONSUMER, lateDenial)).isEqualTo("ANOMALY");
        assertThat(balances(product)).containsExactly(0, 0, 1);
        // the outbox row would be written in the same transaction as the inbox outcome: its absence is conclusive
        assertThat(outboxRows("inventory.released", order)).isZero();
        assertThat(records("inventory.released", order, 0)).isEmpty();
    }

    @Test
    void aContractViolationGoesToTheDeadLetterTopicWithoutBlockingThePartition() {
        UUID product = createProduct("Lamp", 7_000, 3);
        UUID broken = UUID.randomUUID();
        String v2 = ordersCreated(UUID.randomUUID(), broken, product, 1)
                .replace("\"schemaVersion\":1", "\"schemaVersion\":2");

        publish("orders.created", broken, v2);
        UUID next = reserve(product, 1); // a valid record after it is still processed

        ConsumerRecord<String, String> dead =
                records("orders.created.inventory-service.dlt", broken, 1).getFirst();
        assertThat(dead.value()).isEqualTo(v2);
        assertThat(header(dead, "x-error-category")).isEqualTo("CONTRACT");
        assertThat(reservationCount(broken)).isZero();
        assertThat(awaitReservation(next).get("status")).isEqualTo("RESERVED");
    }

    @Test
    void aDenialForAnUnknownOrderIsASemanticErrorNeverACompensation() {
        UUID order = UUID.randomUUID();

        publish(
                "payments.denied",
                order,
                paymentsDenied(UUID.randomUUID(), order, UUID.randomUUID(), UUID.randomUUID()));

        ConsumerRecord<String, String> dead =
                records("payments.denied.inventory-service.dlt", order, 1).getFirst();
        assertThat(header(dead, "x-error-category")).isEqualTo("SEMANTIC");
        assertThat(outboxRows("inventory.released", order)).isZero();
        assertThat(records("inventory.released", order, 0)).isEmpty();
    }

    @Test
    void aDenialWithAnotherAmountThanTheReservationIsNeverACompensation() {
        UUID product = createProduct("Speaker", 10_000, 2);
        UUID order = reserve(product, 2);
        UUID reservation = (UUID) awaitReservation(order).get("id");

        publish("payments.denied", order, paymentsDenied(UUID.randomUUID(), order, reservation, UUID.randomUUID(), 1));

        ConsumerRecord<String, String> dead =
                records("payments.denied.inventory-service.dlt", order, 1).getFirst();
        assertThat(header(dead, "x-error-category")).isEqualTo("SEMANTIC");
        assertThat(reservationStatus(order)).isEqualTo("RESERVED");
        assertThat(balances(product)).containsExactly(0, 2, 0);
        assertThat(outboxRows("inventory.released", order)).isZero();
    }

    @Test
    void everyListenerContainerUsesTheDeadLetterErrorHandler() {
        // if a second CommonErrorHandler bean appeared, Spring Boot would silently fall back to its default handler
        // (log and skip): this guards the wiring explicitly, not only through the DLT header assertions
        assertThat(listeners.getListenerContainers()).hasSize(3).allSatisfy(container -> assertThat(
                        ((AbstractMessageListenerContainer<?, ?>) container).getCommonErrorHandler())
                .isSameAs(errorHandler));
    }

    @Test
    void redeliveryAfterAConsumerRestartIsAbsorbedByTheInbox() throws Exception {
        UUID product = createProduct("Cable", 1_500, 20);
        UUID order = reserve(product, 4);
        awaitReservation(order);
        MessageListenerContainer container = listeners.getListenerContainer(RESERVE_CONSUMER);
        double duplicatesBefore = duplicates();

        // crash after commit, before the offset is stored: rewind the group and restart the consumer
        container.stop();
        await().atMost(Duration.ofSeconds(30)).until(() -> !container.isRunning());
        rewindTo(RESERVE_CONSUMER, records("orders.created", order, 1).getFirst());
        container.start();

        await().atMost(Duration.ofSeconds(60)).until(() -> duplicates() > duplicatesBefore);
        assertThat(reservationCount(order)).isEqualTo(1);
        assertThat(balances(product)).containsExactly(16, 4, 0);
        assertThat(records("inventory.reserved", order, 1)).hasSize(1);
    }

    private UUID reserve(UUID product, int quantity) {
        UUID order = UUID.randomUUID();
        publish("orders.created", order, ordersCreated(UUID.randomUUID(), order, product, quantity));
        return order;
    }

    /** Deliveries the inbox rejected as duplicates ({@code inbox.duplicates} counter). */
    private double duplicates() {
        return InventoryMetrics.counter(meters, "inbox.duplicates", RESERVE_CONSUMER);
    }

    /** Moves the group back to the record of this order, as if its offset had never been committed. */
    private void rewindTo(String group, ConsumerRecord<String, String> record) throws Exception {
        TopicPartition partition = new TopicPartition(record.topic(), record.partition());
        sagaKafkaAdminClient
                .alterConsumerGroupOffsets(group, Map.of(partition, new OffsetAndMetadata(record.offset())))
                .all()
                .get(10, TimeUnit.SECONDS);
    }
}
