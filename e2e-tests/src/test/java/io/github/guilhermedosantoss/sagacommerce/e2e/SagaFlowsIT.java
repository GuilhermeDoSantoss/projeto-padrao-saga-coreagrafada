package io.github.guilhermedosantoss.sagacommerce.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The three business flows of the choreographed saga across the three real services (blueprint §13): success
 * (E2E-01), insufficient stock (E2E-02) and denied payment with compensation (E2E-03), plus a repeated
 * Idempotency-Key through the whole saga (E2E-13). Each test checks the HTTP answer, the state in the three
 * databases, the balances, every Kafka event of the saga, the inboxes and the outboxes.
 */
class SagaFlowsIT extends SagaEndToEndTest {

    private static final Duration SAGA = Duration.ofSeconds(60);

    @Test
    void e2e01SuccessfulOrderIsConfirmedAndTheReservedUnitsAreSold() {
        UUID product = createProduct(12_490, 10);

        UUID order = placeOrder("demo-customer-001", product, 2, "PIX");

        JsonNode confirmed = awaitOrderStatus(order, "CONFIRMED", SAGA);
        assertThat(confirmed.get("totalAmountCents").asLong()).isEqualTo(24_980);
        assertThat(confirmed.get("currency").asString()).isEqualTo("BRL");
        await().atMost(SAGA).until(() -> "CONFIRMED".equals(reservationStatus(order)));

        Map<String, Object> payment = paymentRow(order);
        assertThat(payment.get("status")).isEqualTo("AUTHORIZED");
        assertThat(payment.get("amount_cents")).isEqualTo(24_980L);
        assertThat(paymentCount(order)).as("one payment per order").isEqualTo(1);
        Map<String, Object> reservation = reservationRow(order);
        assertThat(reservation.get("total_amount_cents")).isEqualTo(24_980L);
        assertThat(uuid(orderRow(order).get("reservation_id"))).isEqualTo(reservation.get("id"));
        assertThat(uuid(orderRow(order).get("payment_id"))).isEqualTo(uuid(payment.get("id")));
        awaitBalances(product, SAGA, 8, 0, 2); // available, reserved, sold

        var events = sagaEvents(order, 4);
        assertThat(counts(events))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "orders.created", 1, "inventory.reserved", 1, "payments.authorized", 1, "orders.confirmed", 1));
        assertCausalChain(events, "orders.created", "inventory.reserved", "payments.authorized", "orders.confirmed");
        assertThat(get("payments-service", "/api/v1/payments?orderId=" + order)
                        .body()
                        .get("status")
                        .asString())
                .isEqualTo("AUTHORIZED");

        await().atMost(SAGA).untilAsserted(() -> {
            assertThat(outbox(ordersDb(), order)).containsExactly("orders.confirmed:SENT", "orders.created:SENT");
            assertThat(outbox(inventoryDb(), order)).containsExactly("inventory.reserved:SENT");
            assertThat(outbox(paymentsDb(), order)).containsExactly("payments.authorized:SENT");
        });
        assertThat(inbox(ordersDb(), order, true)).containsExactly("orders-service.payments.authorized:APPLIED");
        assertThat(inbox(inventoryDb(), order, false))
                .containsExactly(
                        "inventory-service.orders.confirmed:APPLIED", "inventory-service.orders.created:APPLIED");
        assertThat(inbox(paymentsDb(), order, true)).containsExactly("payments-service.inventory.reserved:APPLIED");
    }

    @Test
    void e2e02InsufficientStockCancelsTheOrderWithoutAnyPayment() {
        UUID product = createProduct(5_000, 1);

        UUID order = placeOrder("demo-customer-002", product, 2, "PIX");

        JsonNode cancelled = awaitOrderStatus(order, "CANCELLED", SAGA);
        assertThat(cancelled.get("cancellationReason").asString()).isEqualTo("INSUFFICIENT_STOCK");
        Map<String, Object> reservation = reservationRow(order);
        assertThat(reservation.get("status")).isEqualTo("REJECTED");
        assertThat(reservation.get("rejection_reason")).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(balances(product)).as("nothing reserved").containsExactly(1, 0, 0);

        var events = sagaEvents(order, 2);
        assertThat(counts(events))
                .containsExactlyInAnyOrderEntriesOf(Map.of("orders.created", 1, "inventory.insufficient-stock", 1));
        assertCausalChain(events, "orders.created", "inventory.insufficient-stock");
        assertThat(paymentCount(order))
                .as("Payments never sees a rejected reservation")
                .isZero();
        assertThat(inbox(ordersDb(), order, true))
                .containsExactly("orders-service.inventory.insufficient-stock:APPLIED");
        assertThat(inbox(paymentsDb(), order, true)).isEmpty();
        await().atMost(SAGA).untilAsserted(() -> assertThat(outbox(inventoryDb(), order))
                .containsExactly("inventory.insufficient-stock:SENT"));
    }

    @Test
    void e2e03DeniedPaymentReleasesTheStockOnceAndOnlyThenCancelsTheOrder() {
        // CREDIT_CARD above R$ 1.000,00 is declined by the simulated provider's business rule (no fault injection)
        UUID product = createProduct(60_000, 5);

        UUID order = placeOrder("demo-customer-003", product, 2, "CREDIT_CARD");

        JsonNode cancelled = awaitOrderStatus(order, "CANCELLED", SAGA);
        assertThat(cancelled.get("cancellationReason").asString()).isEqualTo("PAYMENT_DENIED");
        Map<String, Object> row = orderRow(order);
        assertThat(row.get("payment_outcome")).isEqualTo("DENIED");
        assertThat(row.get("stock_released_at"))
                .as("cancelled only with the evidence of the release")
                .isNotNull();
        Map<String, Object> payment = paymentRow(order);
        assertThat(payment.get("status")).isEqualTo("DENIED");
        assertThat(payment.get("denial_reason")).isEqualTo("AMOUNT_LIMIT_EXCEEDED");
        await().atMost(SAGA).until(() -> "RELEASED".equals(reservationStatus(order)));
        awaitBalances(product, SAGA, 5, 0, 0); // the compensation returned the units

        var events = sagaEvents(order, 4);
        assertThat(counts(events))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "orders.created", 1, "inventory.reserved", 1, "payments.denied", 1, "inventory.released", 1));
        assertCausalChain(events, "orders.created", "inventory.reserved", "payments.denied", "inventory.released");
        assertThat(events.get("payments.denied")
                        .getFirst()
                        .get("payload")
                        .get("reason")
                        .asString())
                .isEqualTo("AMOUNT_LIMIT_EXCEEDED");
        // payments.denied and inventory.released are consumed by independent groups: when the release comes first,
        // the order is already CANCELLED and the denial is a NO_OP (state-machines.md §1)
        await().atMost(SAGA).untilAsserted(() -> assertThat(inbox(ordersDb(), order, true))
                .hasSize(2)
                .contains("orders-service.inventory.released:APPLIED")
                .containsAnyOf("orders-service.payments.denied:APPLIED", "orders-service.payments.denied:NO_OP"));
        assertThat(inbox(inventoryDb(), order, false))
                .containsExactly(
                        "inventory-service.orders.created:APPLIED", "inventory-service.payments.denied:APPLIED");
    }

    @Test
    void e2e13RepeatedIdempotencyKeyRunsTheSagaOnce() {
        UUID product = createProduct(1_990, 10);
        String key = UUID.randomUUID().toString();

        Response first = placeOrder(key, "demo-customer-013", product, 1, "PIX");
        Response replay = placeOrder(key, "demo-customer-013", product, 1, "PIX");

        assertThat(first.status()).isEqualTo(201);
        assertThat(replay.status()).isEqualTo(201);
        UUID order = UUID.fromString(first.body().get("orderId").asString());
        assertThat(replay.body().get("orderId").asString()).isEqualTo(order.toString());
        awaitOrderStatus(order, "CONFIRMED", SAGA);
        // Orders confirms before Inventory consumes orders.confirmed: the balances follow eventually
        awaitBalances(product, SAGA, 9, 0, 1);
        assertThat(counts(sagaEvents(order, 4)))
                .containsExactlyInAnyOrderEntriesOf(Map.of(
                        "orders.created", 1, "inventory.reserved", 1, "payments.authorized", 1, "orders.confirmed", 1));
    }

    /**
     * Every event is schema-valid, carries the saga's correlation, and is caused by the previous one in the chain
     * (the first by an HTTP request, so without causation).
     */
    static void assertCausalChain(java.util.Map<String, List<JsonNode>> events, String... chain) {
        JsonNode previous = null;
        for (String topic : chain) {
            JsonNode event = events.get(topic).getFirst();
            assertThat(violations(event)).as(topic + " schema").isEmpty();
            assertThat(event.get("correlationId").asString())
                    .isEqualTo(event.get("payload").get("orderId").asString());
            if (previous == null) {
                assertThat(event.get("causationId").isNull())
                        .as(topic + " has no causation")
                        .isTrue();
            } else {
                assertThat(event.get("causationId").asString())
                        .as(topic + " is caused by " + previous.get("eventType").asString())
                        .isEqualTo(previous.get("eventId").asString());
            }
            previous = event;
        }
    }
}
