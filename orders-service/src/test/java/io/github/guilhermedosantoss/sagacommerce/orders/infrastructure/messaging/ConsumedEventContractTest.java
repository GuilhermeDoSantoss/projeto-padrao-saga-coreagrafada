package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeReader;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.InvalidEventException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Consumer contract tests of Orders (ADR-013; D3 of the final review: Orders only had a producer-side test). The
 * fixtures of the four consumed events are valid against {@code contracts/events/<topic>/v1.schema.json} and
 * accepted by the deserializer the listeners use, extra fields included; every contract violation is rejected by
 * both, so the schema and the code cannot drift apart unnoticed.
 */
class ConsumedEventContractTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<Integer> V1 = Set.of(1);
    private final EnvelopeReader reader = new EnvelopeReader();

    private static final String INSUFFICIENT_STOCK = """
            {"eventId":"0194b9a6-0000-7000-8000-000000000011","eventType":"inventory.insufficient-stock",
             "schemaVersion":1,"producer":"inventory-service","aggregateType":"StockReservation",
             "aggregateId":"0194b9a6-0000-7000-8000-0000000000dd","correlationId":"0194b9a6-0000-7000-8000-0000000000aa",
             "causationId":"0194b9a6-0000-7000-8000-000000000001","occurredAt":"2026-12-14T10:00:00.5Z",
             "futureEnvelopeField":"ignored",
             "payload":{"orderId":"0194b9a6-0000-7000-8000-0000000000aa","reservationId":"0194b9a6-0000-7000-8000-0000000000dd",
                        "productId":"0194b9a6-0000-7000-8000-0000000000bb","requestedQuantity":2,
                        "reason":"INSUFFICIENT_STOCK","futurePayloadField":42}}""";

    private static final String STOCK_RELEASED = """
            {"eventId":"0194b9a6-0000-7000-8000-000000000012","eventType":"inventory.released","schemaVersion":1,
             "producer":"inventory-service","aggregateType":"StockReservation",
             "aggregateId":"0194b9a6-0000-7000-8000-0000000000dd","correlationId":"0194b9a6-0000-7000-8000-0000000000aa",
             "causationId":"0194b9a6-0000-7000-8000-000000000003","occurredAt":"2026-12-14T10:00:03Z",
             "payload":{"orderId":"0194b9a6-0000-7000-8000-0000000000aa","reservationId":"0194b9a6-0000-7000-8000-0000000000dd",
                        "productId":"0194b9a6-0000-7000-8000-0000000000bb","quantity":2,"releaseReason":"PAYMENT_DENIED",
                        "paymentId":"0194b9a6-0000-7000-8000-0000000000ee"}}""";

    private static final String PAYMENT_AUTHORIZED = """
            {"eventId":"0194b9a6-0000-7000-8000-000000000013","eventType":"payments.authorized","schemaVersion":1,
             "producer":"payments-service","aggregateType":"Payment","aggregateId":"0194b9a6-0000-7000-8000-0000000000ee",
             "correlationId":"0194b9a6-0000-7000-8000-0000000000aa","causationId":"0194b9a6-0000-7000-8000-0000000000cc",
             "occurredAt":"2026-12-14T10:00:02Z",
             "payload":{"orderId":"0194b9a6-0000-7000-8000-0000000000aa","paymentId":"0194b9a6-0000-7000-8000-0000000000ee",
                        "reservationId":"0194b9a6-0000-7000-8000-0000000000dd","amountCents":25980,"currency":"BRL",
                        "paymentType":"PIX"}}""";

    private static final String PAYMENT_DENIED = """
            {"eventId":"0194b9a6-0000-7000-8000-000000000014","eventType":"payments.denied","schemaVersion":1,
             "producer":"payments-service","aggregateType":"Payment","aggregateId":"0194b9a6-0000-7000-8000-0000000000ee",
             "correlationId":"0194b9a6-0000-7000-8000-0000000000aa","causationId":"0194b9a6-0000-7000-8000-0000000000cc",
             "occurredAt":"2026-12-14T10:00:02Z",
             "payload":{"orderId":"0194b9a6-0000-7000-8000-0000000000aa","paymentId":"0194b9a6-0000-7000-8000-0000000000ee",
                        "reservationId":"0194b9a6-0000-7000-8000-0000000000dd","amountCents":25980,"currency":"BRL",
                        "reason":"CARD_DECLINED"}}""";

    @Test
    void validFixturesSatisfyTheSchemasAndTheDeserializer() {
        assertThat(violations("inventory.insufficient-stock", INSUFFICIENT_STOCK))
                .isEmpty();
        assertThat(violations("inventory.released", STOCK_RELEASED)).isEmpty();
        assertThat(violations("payments.authorized", PAYMENT_AUTHORIZED)).isEmpty();
        assertThat(violations("payments.denied", PAYMENT_DENIED)).isEmpty();

        accept("inventory.insufficient-stock", INSUFFICIENT_STOCK);
        accept("inventory.released", STOCK_RELEASED);
        accept("payments.authorized", PAYMENT_AUTHORIZED);
        accept("payments.denied", PAYMENT_DENIED);
    }

    @ParameterizedTest(name = "{0}.{1} = {2}")
    @CsvSource({
        "inventory.insufficient-stock, requestedQuantity, 0",
        "inventory.insufficient-stock, requestedQuantity, 101",
        "inventory.insufficient-stock, reason, OUT_OF_LUCK",
        "inventory.released, quantity, 0",
        "inventory.released, releaseReason, EXPIRED",
        "payments.authorized, amountCents, 0",
        "payments.authorized, currency, USD",
        "payments.authorized, paymentType, BOLETO",
        "payments.denied, amountCents, 0",
        "payments.denied, currency, USD",
        "payments.denied, reason, FRAUD_SUSPECTED",
    })
    void contractViolationsAreRejectedByTheSchemaAndTheDeserializer(String topic, String field, String value) {
        String json = withPayload(fixture(topic), field, value);

        assertThat(violations(topic, json)).as("schema").isNotEmpty();
        assertThatThrownBy(() -> accept(topic, json)).as("deserializer").isInstanceOf(InvalidEventException.class);
    }

    @ParameterizedTest(name = "{0} without {1}")
    @CsvSource({
        "inventory.insufficient-stock, reservationId",
        "inventory.released, paymentId",
        "payments.authorized, reservationId",
        "payments.denied, paymentId",
    })
    void aMissingRequiredFieldIsRejectedByBoth(String topic, String field) {
        ObjectNode node = (ObjectNode) JSON.readTree(fixture(topic));
        ((ObjectNode) node.get("payload")).remove(field);
        String json = node.toString();

        assertThat(violations(topic, json)).isNotEmpty();
        assertThatThrownBy(() -> accept(topic, json)).isInstanceOf(InvalidEventException.class);
    }

    @Test
    void aFutureSchemaVersionIsRejectedByBoth() {
        String v2 = PAYMENT_DENIED.replace("\"schemaVersion\":1", "\"schemaVersion\":2");

        assertThat(violations("payments.denied", v2)).isNotEmpty();
        assertThatThrownBy(() -> accept("payments.denied", v2))
                .isInstanceOf(InvalidEventException.class)
                .hasMessageContaining("unsupported schemaVersion");
    }

    /** Reads the message the way {@link OrderEventListeners} does and applies the payload's contract checks. */
    private void accept(String topic, String json) {
        switch (topic) {
            case "inventory.insufficient-stock" ->
                reader.read(json, topic, V1, IncomingPayloads.InsufficientStock.class)
                        .payload()
                        .validate();
            case "inventory.released" ->
                reader.read(json, topic, V1, IncomingPayloads.StockReleased.class)
                        .payload()
                        .validate();
            case "payments.authorized" ->
                reader.read(json, topic, V1, IncomingPayloads.PaymentAuthorized.class)
                        .payload()
                        .validate();
            case "payments.denied" ->
                reader.read(json, topic, V1, IncomingPayloads.PaymentDenied.class)
                        .payload()
                        .validate();
            default -> throw new IllegalArgumentException(topic);
        }
    }

    private static String fixture(String topic) {
        return switch (topic) {
            case "inventory.insufficient-stock" -> INSUFFICIENT_STOCK;
            case "inventory.released" -> STOCK_RELEASED;
            case "payments.authorized" -> PAYMENT_AUTHORIZED;
            case "payments.denied" -> PAYMENT_DENIED;
            default -> throw new IllegalArgumentException(topic);
        };
    }

    private static List<String> violations(String topic, String json) {
        return schema(topic).validate(JSON.readTree(json)).stream()
                .map(Object::toString)
                .toList();
    }

    private static Schema schema(String topic) {
        Path path = Path.of("..", "contracts", "events", topic, "v1.schema.json");
        try (InputStream in = Files.newInputStream(path)) {
            return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                    .getSchema(in);
        } catch (IOException ex) {
            throw new IllegalStateException("cannot read " + path.toAbsolutePath(), ex);
        }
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
