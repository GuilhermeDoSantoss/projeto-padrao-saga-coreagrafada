package io.github.guilhermedosantoss.sagacommerce.messaging.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.MDC;
import org.springframework.kafka.listener.RecordInterceptor;

/**
 * Puts the identity of the record being processed in the logging MDC (ADR-010), so every log line of a consumer
 * carries {@code orderId}, {@code correlationId}, {@code eventId}, {@code eventType} and {@code topic} next to the
 * {@code traceId}/{@code spanId} added by Micrometer Tracing.
 *
 * <p>The values come from the record itself (key and the relay's headers), never from the payload, and nothing is
 * invented when a header is missing. The keys are removed after every record, success or failure, so a value can
 * never leak into the next record handled by the same container thread.
 *
 * <p>A record replayed from a dead-letter topic (header {@value #REPLAY_OF_HEADER}, ADR-017) is counted in {@code
 * saga.replays.received{topic}} and logged with {@code replayOf}.
 */
public final class KafkaMessageContextInterceptor implements RecordInterceptor<Object, Object> {

    public static final String ORDER_ID = "orderId";
    public static final String CORRELATION_ID = "correlationId";
    public static final String EVENT_ID = "eventId";
    public static final String EVENT_TYPE = "eventType";
    public static final String TOPIC = "topic";
    public static final String REPLAY_OF = "replayOf";
    public static final String REPLAY_OF_HEADER = "x-replay-of";

    static final List<String> KEYS = List.of(ORDER_ID, CORRELATION_ID, EVENT_ID, EVENT_TYPE, TOPIC, REPLAY_OF);

    private final Function<String, Counter> replayCounter;
    private final Map<String, Counter> replays = new ConcurrentHashMap<>();

    /** @param meters registry of the replay counter, or {@code null} */
    public KafkaMessageContextInterceptor(MeterRegistry meters) {
        this.replayCounter = meters == null
                ? topic -> null
                : topic -> Counter.builder("saga.replays.received")
                        .description("Records replayed from a dead-letter topic and received again")
                        .tag("topic", topic)
                        .register(meters);
    }

    @Override
    public ConsumerRecord<Object, Object> intercept(
            ConsumerRecord<Object, Object> record, Consumer<Object, Object> consumer) {
        clear();
        // every saga event is keyed by its order id, which is also the saga correlation id in v1 (event-catalog §1)
        if (record.key() != null) {
            MDC.put(ORDER_ID, record.key().toString());
            MDC.put(CORRELATION_ID, record.key().toString());
        }
        putHeader(record, "event-id", EVENT_ID);
        putHeader(record, "event-type", EVENT_TYPE);
        MDC.put(TOPIC, record.topic());
        String replayOf = header(record, REPLAY_OF_HEADER);
        if (replayOf != null) {
            MDC.put(REPLAY_OF, replayOf);
            Counter counter = replays.computeIfAbsent(record.topic(), replayCounter);
            if (counter != null) {
                counter.increment();
            }
        }
        return record;
    }

    @Override
    public void afterRecord(ConsumerRecord<Object, Object> record, Consumer<Object, Object> consumer) {
        clear();
    }

    static void clear() {
        KEYS.forEach(MDC::remove);
    }

    private static void putHeader(ConsumerRecord<Object, Object> record, String header, String key) {
        String value = header(record, header);
        if (value != null) {
            MDC.put(key, value);
        }
    }

    private static String header(ConsumerRecord<Object, Object> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null || header.value() == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }
}
