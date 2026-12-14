package io.github.guilhermedosantoss.sagacommerce.messaging.envelope;

import java.util.Objects;
import tools.jackson.databind.json.JsonMapper;

/**
 * Serializes {@link EventEnvelope}s to the JSON wire format. Instants are written as ISO-8601 UTC
 * strings and UUIDs in canonical form (Jackson 3 defaults).
 */
public final class EnvelopeSerializer {

    private final JsonMapper jsonMapper;

    public EnvelopeSerializer(JsonMapper jsonMapper) {
        this.jsonMapper = Objects.requireNonNull(jsonMapper, "jsonMapper");
    }

    public String toJson(EventEnvelope<?> envelope) {
        return jsonMapper.writeValueAsString(envelope);
    }
}
