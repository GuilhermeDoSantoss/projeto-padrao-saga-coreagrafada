package io.github.guilhermedosantoss.sagacommerce.messaging.envelope;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EnvelopeReaderTest {

    record Payload(UUID orderId, Integer quantity, String paymentType) {}

    private static final UUID EVENT = UUID.fromString("0193b8a0-5f2e-7c41-9a0e-3f5c2d7e8a11");
    private static final UUID ORDER = UUID.fromString("0193b8a0-4a01-7e33-b1c2-aa00bb11cc22");

    private final EnvelopeReader reader = new EnvelopeReader();

    @Test
    void readsAValidEnvelopeAndIgnoresUnknownFields() {
        EventEnvelope<Payload> envelope = read(json("\"quantity\": 2, \"futureField\": true", "\"extra\": 1"));

        assertThat(envelope.eventId()).isEqualTo(EVENT);
        assertThat(envelope.correlationId()).isEqualTo(ORDER);
        assertThat(envelope.causationId()).isNull();
        assertThat(envelope.occurredAt()).isEqualTo(Instant.parse("2026-12-14T18:00:00.123Z"));
        assertThat(envelope.payload()).isEqualTo(new Payload(ORDER, 2, "PIX"));
    }

    @Test
    void rejectsATopicMismatch() {
        assertThatThrownBy(() -> reader.read(json("\"quantity\": 2", ""), "orders.confirmed", Set.of(1), Payload.class))
                .isInstanceOf(InvalidEventException.class)
                .hasMessageContaining("does not match topic");
    }

    @Test
    void rejectsAnUnsupportedSchemaVersion() {
        String v2 = json("\"quantity\": 2", "").replace("\"schemaVersion\": 1", "\"schemaVersion\": 2");

        assertThatThrownBy(() -> read(v2))
                .isInstanceOf(InvalidEventException.class)
                .hasMessageContaining("unsupported schemaVersion 2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"quantity\": 2.7", "\"quantity\": \"2\"", "\"quantity\": true"})
    void rejectsIntegerFieldsThatAreNotJsonIntegers(String quantity) {
        assertThatThrownBy(() -> read(json(quantity, "")))
                .isInstanceOf(InvalidEventException.class)
                .hasMessageContaining("malformed payload");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "not json", "{}", "[]", "{\"eventId\": \"x\"}"})
    void rejectsMalformedRecords(String value) {
        assertThatThrownBy(() -> read(value)).isInstanceOf(InvalidEventException.class);
    }

    @Test
    void rejectsANullRecordValue() {
        assertThatThrownBy(() -> read(null)).isInstanceOf(InvalidEventException.class);
    }

    /** Valid JSON, but no envelope: a contract error (straight to the DLT), not a technical one to retry. */
    @Test
    void rejectsTheJsonLiteralNull() {
        assertThatThrownBy(() -> read("null")).isInstanceOf(InvalidEventException.class);
    }

    @Test
    void rejectsAMissingRequiredEnvelopeField() {
        String noCorrelation = json("\"quantity\": 2", "").replaceFirst("\"correlationId\": \"[^\"]+\",", "");

        assertThatThrownBy(() -> read(noCorrelation))
                .isInstanceOf(InvalidEventException.class)
                .hasMessageContaining("malformed envelope");
    }

    @Test
    void rejectsAPayloadThatIsNotAnObject() {
        String scalar = json("\"quantity\": 2", "").replaceFirst("\"payload\": \\{[^}]*}", "\"payload\": 42");

        assertThatThrownBy(() -> read(scalar))
                .isInstanceOf(InvalidEventException.class)
                .hasMessageContaining("not a JSON object");
    }

    private EventEnvelope<Payload> read(String json) {
        return reader.read(json, "orders.created", Set.of(1), Payload.class);
    }

    private static String json(String payloadExtra, String envelopeExtra) {
        return """
                {
                  "eventId": "%s",
                  "eventType": "orders.created",
                  "schemaVersion": 1,
                  "producer": "orders-service",
                  "aggregateType": "Order",
                  "aggregateId": "%s",
                  "correlationId": "%s",
                  "causationId": null,
                  "occurredAt": "2026-12-14T18:00:00.123Z",
                  "payload": {"orderId": "%s", "paymentType": "PIX", %s}%s
                }
                """.formatted(
                        EVENT, ORDER, ORDER, ORDER, payloadExtra, envelopeExtra.isEmpty() ? "" : ", " + envelopeExtra);
    }
}
