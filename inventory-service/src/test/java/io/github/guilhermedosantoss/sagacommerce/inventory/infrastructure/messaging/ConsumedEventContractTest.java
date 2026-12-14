package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.guilhermedosantoss.sagacommerce.inventory.EventContracts;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeReader;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.InvalidEventException;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Consumer contract tests (ADR-013): fixtures of the consumed events are valid against the schema and
 * accepted by the deserializer, extra fields included; contract violations are rejected by both.
 */
class ConsumedEventContractTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final EnvelopeReader reader = new EnvelopeReader();

    static final String ORDERS_CREATED = """
            {"eventId":"0194b9a6-0000-7000-8000-000000000001","eventType":"orders.created","schemaVersion":1,
             "producer":"orders-service","aggregateType":"Order","aggregateId":"0194b9a6-0000-7000-8000-0000000000aa",
             "correlationId":"0194b9a6-0000-7000-8000-0000000000aa","causationId":null,
             "occurredAt":"2026-12-14T10:00:00.123Z","futureEnvelopeField":"ignored",
             "payload":{"orderId":"0194b9a6-0000-7000-8000-0000000000aa","customerId":"demo-customer-001",
                        "productId":"0194b9a6-0000-7000-8000-0000000000bb","quantity":2,"paymentType":"PIX",
                        "futurePayloadField":42}}""";

    static final String ORDERS_CONFIRMED = """
            {"eventId":"0194b9a6-0000-7000-8000-000000000002","eventType":"orders.confirmed","schemaVersion":1,
             "producer":"orders-service","aggregateType":"Order","aggregateId":"0194b9a6-0000-7000-8000-0000000000aa",
             "correlationId":"0194b9a6-0000-7000-8000-0000000000aa","causationId":"0194b9a6-0000-7000-8000-0000000000cc",
             "occurredAt":"2026-12-14T10:00:01Z",
             "payload":{"orderId":"0194b9a6-0000-7000-8000-0000000000aa","reservationId":"0194b9a6-0000-7000-8000-0000000000dd",
                        "paymentId":"0194b9a6-0000-7000-8000-0000000000ee"}}""";

    static final String PAYMENTS_DENIED = """
            {"eventId":"0194b9a6-0000-7000-8000-000000000003","eventType":"payments.denied","schemaVersion":1,
             "producer":"payments-service","aggregateType":"Payment","aggregateId":"0194b9a6-0000-7000-8000-0000000000ee",
             "correlationId":"0194b9a6-0000-7000-8000-0000000000aa","causationId":"0194b9a6-0000-7000-8000-0000000000cc",
             "occurredAt":"2026-12-14T10:00:02Z",
             "payload":{"orderId":"0194b9a6-0000-7000-8000-0000000000aa","paymentId":"0194b9a6-0000-7000-8000-0000000000ee",
                        "reservationId":"0194b9a6-0000-7000-8000-0000000000dd","amountCents":25980,"currency":"BRL",
                        "reason":"CARD_DECLINED"}}""";

    @Test
    void validFixturesSatisfyTheSchemasAndTheDeserializer() {
        assertThat(EventContracts.violations("orders.created", JSON.readTree(ORDERS_CREATED)))
                .isEmpty();
        assertThat(EventContracts.violations("orders.confirmed", JSON.readTree(ORDERS_CONFIRMED)))
                .isEmpty();
        assertThat(EventContracts.violations("payments.denied", JSON.readTree(PAYMENTS_DENIED)))
                .isEmpty();

        reader.read(ORDERS_CREATED, "orders.created", Set.of(1), IncomingPayloads.OrdersCreated.class)
                .payload()
                .validate();
        reader.read(ORDERS_CONFIRMED, "orders.confirmed", Set.of(1), IncomingPayloads.OrdersConfirmed.class)
                .payload()
                .validate();
        reader.read(PAYMENTS_DENIED, "payments.denied", Set.of(1), IncomingPayloads.PaymentsDenied.class)
                .payload()
                .validate();
    }

    @ParameterizedTest(name = "orders.created {0} = {1}")
    @CsvSource({"quantity,0", "quantity,101", "paymentType,BOLETO", "customerId,x"})
    void ordersCreatedViolationsAreRejectedByBoth(String field, String value) {
        String json = withPayload(ORDERS_CREATED, field, value);

        assertThat(EventContracts.violations("orders.created", JSON.readTree(json)))
                .isNotEmpty();
        assertThatThrownBy(() -> reader.read(json, "orders.created", Set.of(1), IncomingPayloads.OrdersCreated.class)
                        .payload()
                        .validate())
                .isInstanceOf(InvalidEventException.class);
    }

    @ParameterizedTest(name = "payments.denied {0} = {1}")
    @CsvSource({"reason,FRAUD_SUSPECTED", "amountCents,0", "currency,USD"})
    void paymentsDeniedViolationsAreRejectedByBoth(String field, String value) {
        String json = withPayload(PAYMENTS_DENIED, field, value);

        assertThat(EventContracts.violations("payments.denied", JSON.readTree(json)))
                .isNotEmpty();
        assertThatThrownBy(() -> reader.read(json, "payments.denied", Set.of(1), IncomingPayloads.PaymentsDenied.class)
                        .payload()
                        .validate())
                .isInstanceOf(InvalidEventException.class);
    }

    @Test
    void missingRequiredFieldsAndFutureVersionsAreRejected() {
        ObjectNode noReservation = (ObjectNode) JSON.readTree(ORDERS_CONFIRMED);
        ((ObjectNode) noReservation.get("payload")).remove("reservationId");
        assertThat(EventContracts.violations("orders.confirmed", noReservation)).isNotEmpty();
        assertThatThrownBy(() -> reader.read(
                                noReservation.toString(),
                                "orders.confirmed",
                                Set.of(1),
                                IncomingPayloads.OrdersConfirmed.class)
                        .payload()
                        .validate())
                .isInstanceOf(InvalidEventException.class);

        String v2 = ORDERS_CREATED.replace("\"schemaVersion\":1", "\"schemaVersion\":2");
        assertThat(EventContracts.violations("orders.created", JSON.readTree(v2)))
                .isNotEmpty();
        assertThatThrownBy(() -> reader.read(v2, "orders.created", Set.of(1), IncomingPayloads.OrdersCreated.class))
                .isInstanceOf(InvalidEventException.class)
                .hasMessageContaining("unsupported schemaVersion");
    }

    private static String withPayload(String json, String field, String value) {
        ObjectNode node = (ObjectNode) JSON.readTree(json);
        ObjectNode payload = (ObjectNode) node.get("payload");
        if (value.chars().allMatch(Character::isDigit)) {
            payload.put(field, Long.parseLong(value));
        } else {
            payload.put(field, value);
        }
        return node.toString();
    }
}
