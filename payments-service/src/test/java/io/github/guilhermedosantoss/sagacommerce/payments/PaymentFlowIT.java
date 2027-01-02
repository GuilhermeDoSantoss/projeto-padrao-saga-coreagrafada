package io.github.guilhermedosantoss.sagacommerce.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

/**
 * Payments gate: inventory.reserved from Kafka → inbox → PENDING → worker → provider (outside any
 * transaction) → AUTHORIZED / DENIED / UNKNOWN → outbox → Kafka, with the simulator scenarios of decision D11.
 */
class PaymentFlowIT extends PaymentsIntegrationTest {

    @Test
    void anApprovedPaymentIsAuthorizedAndPublishesASchemaValidPaymentsAuthorized() {
        UUID order = UUID.randomUUID();
        UUID reservation = UUID.randomUUID();
        UUID event = UUID.randomUUID();

        publish(
                "inventory.reserved",
                order,
                inventoryReserved(event, order, reservation, "demo-customer-001", "PIX", 2, 12_990));

        Map<String, Object> payment = awaitPayment(order, "AUTHORIZED");
        UUID paymentId = uuid((byte[]) payment.get("id"));
        assertThat(payment.get("amount_cents")).isEqualTo(25_980L);
        assertThat(payment.get("attempt_count")).isEqualTo(1);
        assertThat(providerRecords(paymentId)).isEqualTo(1);
        ConsumerRecord<String, String> record =
                records("payments.authorized", order, 1).getFirst();
        JsonNode envelope = JSON.readTree(record.value());
        assertThat(EventContracts.violations("payments.authorized", envelope)).isEmpty();
        assertThat(envelope.get("causationId").asString()).isEqualTo(event.toString());
        assertThat(envelope.get("aggregateId").asString()).isEqualTo(paymentId.toString());
        assertThat(envelope.get("payload").get("reservationId").asString()).isEqualTo(reservation.toString());
        assertThat(envelope.get("payload").get("amountCents").asLong()).isEqualTo(25_980L);
        assertThat(count(
                        "SELECT COUNT(*) FROM payment_attempts WHERE payment_id = ? AND result = 'AUTHORIZED'",
                        bytes(paymentId)))
                .isEqualTo(1);
    }

    @Test
    void theWorkerContinuesTheTraceOfTheRequestThatCreatedThePayment() {
        UUID order = UUID.randomUUID();
        publish(
                "inventory.reserved",
                order,
                inventoryReserved(UUID.randomUUID(), order, UUID.randomUUID(), "demo-customer-001", "PIX", 1, 5_000));

        Map<String, Object> payment = awaitPayment(order, "AUTHORIZED");
        String requestTrace =
                traceId(header(records("inventory.reserved", order, 1).getFirst(), "traceparent"));
        assertThat(requestTrace).as("the request carries a W3C context").isNotNull();
        // stored by the consumer when the payment was created, read back by the worker on another thread
        assertThat(traceId((String) payment.get("traceparent"))).isEqualTo(requestTrace);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(
                        traceId(header(records("payments.authorized", order, 1).getFirst(), "traceparent")))
                .as("the decision published by the worker joins the same trace")
                .isEqualTo(requestTrace));
    }

    private static String traceId(String traceparent) {
        return traceparent == null || traceparent.length() < 35 ? null : traceparent.substring(3, 35);
    }

    @Test
    void aDefinitiveDeclineIsDeniedAndPublishesASchemaValidPaymentsDenied() {
        UUID order = UUID.randomUUID();

        publish(
                "inventory.reserved",
                order,
                inventoryReserved(
                        UUID.randomUUID(), order, UUID.randomUUID(), "sim-decline-001", "CREDIT_CARD", 1, 5_000));

        Map<String, Object> payment = awaitPayment(order, "DENIED");
        assertThat(payment.get("denial_reason")).isEqualTo("CARD_DECLINED");
        JsonNode envelope =
                JSON.readTree(records("payments.denied", order, 1).getFirst().value());
        assertThat(EventContracts.violations("payments.denied", envelope)).isEmpty();
        assertThat(envelope.get("payload").get("reason").asString()).isEqualTo("CARD_DECLINED");
        assertThat(outboxRows("payments.authorized", order)).isZero();
    }

    @Test
    void aCreditCardAboveTheLimitIsDeclinedWithAmountLimitExceeded() {
        UUID order = UUID.randomUUID();

        publish(
                "inventory.reserved",
                order,
                inventoryReserved(
                        UUID.randomUUID(), order, UUID.randomUUID(), "demo-customer-002", "CREDIT_CARD", 2, 60_000));

        assertThat(awaitPayment(order, "DENIED").get("denial_reason")).isEqualTo("AMOUNT_LIMIT_EXCEEDED");
    }

    @Test
    void aLostApprovalBecomesUnknownAndIsRecoveredWithoutASecondCharge() {
        UUID order = UUID.randomUUID();

        publish(
                "inventory.reserved",
                order,
                inventoryReserved(UUID.randomUUID(), order, UUID.randomUUID(), "sim-timeout-001", "PIX", 1, 7_000));

        Map<String, Object> payment = awaitPayment(order, "AUTHORIZED");
        UUID paymentId = uuid((byte[]) payment.get("id"));
        assertThat(providerRecords(paymentId))
                .as("the provider charged exactly once")
                .isEqualTo(1);
        assertThat(attemptResults(paymentId)).containsExactly("AUTHORIZE:UNKNOWN", "RECONCILE:AUTHORIZED");
        assertThat(outboxRows("payments.denied", order))
                .as("a timeout is never a denial")
                .isZero();
        assertThat(records("payments.authorized", order, 1)).hasSize(1);
    }

    /** PEND-AUD-01 against MySQL: an unclassified failure after the provider decided is never a second charge. */
    @Test
    void anUnclassifiedProviderFailureIsUnknownForReviewAndRecoveredWithoutASecondCharge() {
        UUID order = UUID.randomUUID();

        publish(
                "inventory.reserved",
                order,
                inventoryReserved(UUID.randomUUID(), order, UUID.randomUUID(), "sim-bug-001", "PIX", 1, 7_000));

        Map<String, Object> payment = awaitPayment(order, "AUTHORIZED");
        UUID paymentId = uuid((byte[]) payment.get("id"));
        assertThat(attemptResults(paymentId))
                .as("UNKNOWN (not PROCESSING re-claimed every lease), then reconciled by the status of the same key")
                .containsExactly("AUTHORIZE:UNKNOWN", "RECONCILE:AUTHORIZED");
        assertThat(providerRecords(paymentId))
                .as("the provider charged exactly once")
                .isEqualTo(1);
        assertThat(payment.get("requires_manual_review"))
                .as("the decision resolves the review the failure asked for")
                .isIn(false, 0, (byte) 0);
        assertThat(outboxRows("payments.denied", order)).as("never a denial").isZero();
        assertThat(records("payments.authorized", order, 1)).hasSize(1);
        String body = RestClient.create("http://localhost:" + port)
                .get()
                .uri("/api/v1/payments?orderId=" + order)
                .retrieve()
                .body(String.class);
        assertThat(body)
                .as("A-F2: the API shows a code, never an exception class, message or SQL")
                .contains("UNCLASSIFIED_PROVIDER_FAILURE")
                .doesNotContain("java.")
                .doesNotContain("Exception")
                .doesNotContain("SQL");
    }

    @Test
    void aLostDeclineIsRecoveredAsADenialNeverAsAnApproval() {
        UUID order = UUID.randomUUID();

        publish(
                "inventory.reserved",
                order,
                inventoryReserved(
                        UUID.randomUUID(), order, UUID.randomUUID(), "sim-timeout-decline-001", "PIX", 1, 7_000));

        Map<String, Object> payment = awaitPayment(order, "DENIED");
        assertThat(attemptResults(uuid((byte[]) payment.get("id"))))
                .containsExactly("AUTHORIZE:UNKNOWN", "RECONCILE:DENIED");
    }

    @Test
    void anUnavailableProviderLeavesThePaymentUnknownUntilItAnswers() {
        UUID order = UUID.randomUUID();

        publish(
                "inventory.reserved",
                order,
                inventoryReserved(UUID.randomUUID(), order, UUID.randomUUID(), "sim-unavailable-001", "PIX", 1, 7_000));

        Map<String, Object> payment = awaitPayment(order, "AUTHORIZED");
        UUID paymentId = uuid((byte[]) payment.get("id"));
        assertThat(attemptResults(paymentId))
                .containsExactly("AUTHORIZE:UNKNOWN", "RECONCILE:UNKNOWN", "RECONCILE:AUTHORIZED");
        assertThat(providerRecords(paymentId)).isEqualTo(1);
    }

    @Test
    void aDuplicatedRequestCreatesOnePaymentAndOneEvent() {
        UUID order = UUID.randomUUID();
        UUID reservation = UUID.randomUUID();
        String event = inventoryReserved(UUID.randomUUID(), order, reservation, "demo-customer-003", "PIX", 1, 3_000);

        publish("inventory.reserved", order, event);
        publish("inventory.reserved", order, event);
        UUID reissued = UUID.randomUUID();
        publish(
                "inventory.reserved",
                order,
                inventoryReserved(reissued, order, reservation, "demo-customer-003", "PIX", 1, 3_000));

        awaitPayment(order, "AUTHORIZED");
        await().atMost(Duration.ofSeconds(30))
                .until(() -> count("SELECT COUNT(*) FROM processed_messages WHERE event_id = ?", bytes(reissued)) == 1);
        assertThat(count("SELECT COUNT(*) FROM payments WHERE order_id = ?", bytes(order)))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject(
                        "SELECT outcome FROM processed_messages WHERE event_id = ?", String.class, bytes(reissued)))
                .isEqualTo("NO_OP");
        assertThat(outboxRows("payments.authorized", order)).isEqualTo(1);
    }

    @Test
    void anInconsistentAmountIsAContractErrorAndNoPaymentIsStarted() {
        UUID order = UUID.randomUUID();
        String inconsistent = inventoryReserved(
                        UUID.randomUUID(), order, UUID.randomUUID(), "demo-customer-004", "PIX", 2, 1_000)
                .replace("\"totalAmountCents\":2000", "\"totalAmountCents\":1");

        publish("inventory.reserved", order, inconsistent);

        ConsumerRecord<String, String> dead =
                records("inventory.reserved.payments-service.dlt", order, 1).getFirst();
        assertThat(header(dead, "x-error-category")).isEqualTo("CONTRACT");
        assertThat(paymentStatus(order)).isNull();
    }

    @Test
    void thePaymentAndItsAttemptsCanBeReadByOrder() {
        UUID order = UUID.randomUUID();
        publish(
                "inventory.reserved",
                order,
                inventoryReserved(UUID.randomUUID(), order, UUID.randomUUID(), "sim-timeout-002", "PIX", 1, 4_000));
        awaitPayment(order, "AUTHORIZED");
        RestClient client = RestClient.create("http://localhost:" + port);

        JsonNode body =
                client.get().uri("/api/v1/payments?orderId=" + order).retrieve().body(JsonNode.class);
        var notFound = client.get()
                .uri("/api/v1/payments?orderId=" + UUID.randomUUID())
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {})
                .toEntity(JsonNode.class);
        int missing = notFound.getStatusCode().value();
        assertThat(notFound.getBody().get("traceId").asString())
                .as("PEND-F6-02")
                .matches("[0-9a-f]{32}");

        assertThat(body.get("status").asString()).isEqualTo("AUTHORIZED");
        assertThat(body.get("attempts")).hasSize(2);
        assertThat(body.get("attempts").get(0).get("result").asString()).isEqualTo("UNKNOWN");
        assertThat(missing).isEqualTo(404);
        JsonNode noOrderId = client.get()
                .uri("/api/v1/payments")
                .retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {})
                .body(JsonNode.class);
        assertThat(noOrderId.get("status").asInt()).isEqualTo(400);
        assertThat(noOrderId.get("code").asString()).isEqualTo("MISSING_PARAMETER");
        assertThat(noOrderId.get("detail").asString()).contains("orderId");
        assertThat(client.get()
                        .uri("/v3/api-docs")
                        .retrieve()
                        .body(JsonNode.class)
                        .get("paths")
                        .has("/api/v1/payments"))
                .isTrue();
    }
}
