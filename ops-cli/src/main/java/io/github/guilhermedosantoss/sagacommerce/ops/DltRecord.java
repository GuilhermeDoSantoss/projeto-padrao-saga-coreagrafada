package io.github.guilhermedosantoss.sagacommerce.ops;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * One record parked in a dead-letter topic, with the metadata the consumer's error handler attached to it: the
 * origin written by Spring Kafka ({@code kafka_dlt-*}), the error category written by {@code DeadLetterErrorHandlers}
 * ({@code x-error-category}) and the replay history written by this tool ({@code x-replay-*}).
 *
 * @param headers every header of the record, values as raw bytes (the origin partition and offset are binary)
 */
public record DltRecord(
        String dltTopic,
        int partition,
        long offset,
        Instant timestamp,
        String key,
        String value,
        Map<String, byte[]> headers) {

    static final String ORIGINAL_TOPIC = "kafka_dlt-original-topic";
    static final String ORIGINAL_PARTITION = "kafka_dlt-original-partition";
    static final String ORIGINAL_OFFSET = "kafka_dlt-original-offset";
    static final String ORIGINAL_GROUP = "kafka_dlt-original-consumer-group";
    static final String EXCEPTION_FQCN = "kafka_dlt-exception-fqcn";
    static final String EXCEPTION_CAUSE_FQCN = "kafka_dlt-exception-cause-fqcn";
    static final String EXCEPTION_MESSAGE = "kafka_dlt-exception-message";
    static final String ERROR_CATEGORY = "x-error-category";
    static final String REPLAY_OF = "x-replay-of";
    static final String REPLAY_COUNT = "x-replay-count";
    static final String REPLAYED_BY = "x-replayed-by";
    static final String REPLAYED_AT = "x-replayed-at";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public DltRecord {
        headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
    }

    static DltRecord from(ConsumerRecord<String, String> record) {
        Map<String, byte[]> headers = new LinkedHashMap<>();
        for (Header header : record.headers()) {
            headers.put(header.key(), header.value()); // the last value of a repeated header wins
        }
        return new DltRecord(
                record.topic(),
                record.partition(),
                record.offset(),
                Instant.ofEpochMilli(record.timestamp()),
                record.key(),
                record.value(),
                headers);
    }

    /** {@code <dlt>:<partition>:<offset>}: the stable identity of this parked record. */
    public String coordinates() {
        return dltTopic + ":" + partition + ":" + offset;
    }

    public Optional<String> originalTopic() {
        return text(ORIGINAL_TOPIC);
    }

    public Optional<Integer> originalPartition() {
        return number(ORIGINAL_PARTITION).map(Long::intValue);
    }

    public Optional<Long> originalOffset() {
        return number(ORIGINAL_OFFSET);
    }

    public Optional<String> consumerGroup() {
        return text(ORIGINAL_GROUP);
    }

    /** The innermost cause the handler recorded, else the exception itself. */
    public Optional<String> exceptionClass() {
        return text(EXCEPTION_CAUSE_FQCN).or(() -> text(EXCEPTION_FQCN));
    }

    public Optional<String> exceptionMessage() {
        return text(EXCEPTION_MESSAGE);
    }

    /** {@code TECHNICAL}, {@code CONTRACT} or {@code SEMANTIC}; absent for records not routed by the saga handler. */
    public Optional<String> errorCategory() {
        return text(ERROR_CATEGORY);
    }

    /** How many times this event was already replayed before it came back to a dead-letter topic. */
    public int replayCount() {
        // an unreadable count is treated as exhausted, so the record goes to manual handling instead of breaking the
        // whole listing or being replayed without a limit
        return text(REPLAY_COUNT).map(DltRecord::parseCount).orElse(0);
    }

    private static int parseCount(String value) {
        try {
            return Math.max(0, Integer.parseInt(value.trim()));
        } catch (NumberFormatException ex) {
            return Integer.MAX_VALUE;
        }
    }

    /** {@code event-id} header set by the outbox relay, else the {@code eventId} of the envelope. */
    public Optional<String> eventId() {
        return text("event-id").or(() -> envelopeField("eventId"));
    }

    public Optional<String> eventType() {
        return text("event-type").or(() -> envelopeField("eventType"));
    }

    public Optional<String> correlationId() {
        return envelopeField("correlationId");
    }

    Optional<String> text(String name) {
        byte[] bytes = headers.get(name);
        return bytes == null ? Optional.empty() : Optional.of(new String(bytes, StandardCharsets.UTF_8));
    }

    /** Spring Kafka writes the origin partition as a 4-byte int and the offset as an 8-byte long. */
    private Optional<Long> number(String name) {
        byte[] bytes = headers.get(name);
        if (bytes == null) {
            return Optional.empty();
        }
        return switch (bytes.length) {
            case Integer.BYTES -> Optional.of((long) ByteBuffer.wrap(bytes).getInt());
            case Long.BYTES -> Optional.of(ByteBuffer.wrap(bytes).getLong());
            default -> Optional.empty();
        };
    }

    private Optional<String> envelopeField(String field) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            JsonNode node = JSON.readTree(value).get(field);
            return node == null || node.isNull() ? Optional.empty() : Optional.of(node.asString());
        } catch (RuntimeException unreadable) {
            return Optional.empty(); // an unreadable value is exactly what some dead letters are
        }
    }
}
