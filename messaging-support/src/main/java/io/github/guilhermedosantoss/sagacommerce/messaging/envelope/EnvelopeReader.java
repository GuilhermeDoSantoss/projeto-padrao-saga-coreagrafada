package io.github.guilhermedosantoss.sagacommerce.messaging.envelope;

import java.util.Objects;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

/**
 * Parses and validates the envelope of an incoming event (event-catalog §2, ADR-013). Every contract
 * violation becomes an {@link InvalidEventException}, so the consumer sends the record to its dead-letter
 * topic without retrying.
 *
 * <ul>
 *   <li>Unknown fields are ignored (forward compatibility); missing envelope fields are rejected.
 *   <li>{@code eventType} must equal the expected topic, {@code schemaVersion} must be supported.
 *   <li>Integer fields accept only JSON integers: {@code 2.7} or {@code "2"} are contract errors, never
 *       silently truncated or coerced.
 * </ul>
 *
 * <p>Payload field rules (required fields, ranges, enums) belong to the consumer, which knows the contract.
 */
public final class EnvelopeReader {

    private static final TypeReference<EventEnvelope<JsonNode>> RAW = new TypeReference<>() {};

    private final JsonMapper mapper;

    public EnvelopeReader() {
        this.mapper = JsonMapper.builder()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .withCoercionConfig(
                        LogicalType.Integer, config -> config.setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                                .setCoercion(CoercionInputShape.String, CoercionAction.Fail))
                .build();
    }

    /**
     * @param json record value
     * @param expectedEventType topic the record was read from
     * @param supportedVersions payload versions this consumer understands
     * @param payloadType record type of the payload
     */
    public <T> EventEnvelope<T> read(
            String json, String expectedEventType, Set<Integer> supportedVersions, Class<T> payloadType) {
        Objects.requireNonNull(expectedEventType, "expectedEventType");
        if (json == null || json.isBlank()) {
            throw new InvalidEventException("empty record value (tombstones are not part of any contract)");
        }
        EventEnvelope<JsonNode> raw;
        try {
            raw = mapper.readValue(json, RAW);
        } catch (JacksonException | IllegalArgumentException ex) {
            throw new InvalidEventException("malformed envelope: " + reason(ex), ex);
        }
        if (raw == null) { // the JSON literal null parses, to nothing
            throw new InvalidEventException("the record value is the JSON literal null, not an envelope");
        }
        if (!expectedEventType.equals(raw.eventType())) {
            throw new InvalidEventException(
                    "eventType " + raw.eventType() + " does not match topic " + expectedEventType);
        }
        if (!supportedVersions.contains(raw.schemaVersion())) {
            throw new InvalidEventException(
                    "unsupported schemaVersion " + raw.schemaVersion() + " of " + expectedEventType);
        }
        if (!raw.payload().isObject()) {
            throw new InvalidEventException("payload of " + raw.eventId() + " is not a JSON object");
        }
        T payload;
        try {
            payload = mapper.treeToValue(raw.payload(), payloadType);
        } catch (JacksonException | IllegalArgumentException ex) {
            throw new InvalidEventException("malformed payload of event " + raw.eventId() + ": " + reason(ex), ex);
        }
        return new EventEnvelope<>(
                raw.eventId(),
                raw.eventType(),
                raw.schemaVersion(),
                raw.producer(),
                raw.aggregateType(),
                raw.aggregateId(),
                raw.correlationId(),
                raw.causationId(),
                raw.occurredAt(),
                payload);
    }

    /** Parser message without the source excerpt Jackson appends (it may be long). */
    private static String reason(RuntimeException ex) {
        return ex instanceof JacksonException jackson ? jackson.getOriginalMessage() : ex.getMessage();
    }
}
