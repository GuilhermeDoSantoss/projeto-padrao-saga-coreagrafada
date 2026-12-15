package io.github.guilhermedosantoss.sagacommerce.messaging.observability;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class KafkaMessageContextInterceptorTest {

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final KafkaMessageContextInterceptor interceptor = new KafkaMessageContextInterceptor(meters);

    @AfterEach
    void clear() {
        MDC.clear();
    }

    @Test
    void putsTheRecordIdentityInTheMdcFromKeyAndHeadersOnly() {
        interceptor.intercept(record("order-1", "event-1", "orders.created", null), null);

        assertThat(MDC.get("orderId")).isEqualTo("order-1");
        assertThat(MDC.get("correlationId")).isEqualTo("order-1");
        assertThat(MDC.get("eventId")).isEqualTo("event-1");
        assertThat(MDC.get("eventType")).isEqualTo("orders.created");
        assertThat(MDC.get("topic")).isEqualTo("orders.created");
        assertThat(MDC.get("replayOf")).isNull();
    }

    @Test
    void neverInventsAValueForAMissingHeader() {
        ConsumerRecord<Object, Object> bare = new ConsumerRecord<>("orders.created", 0, 0L, null, "{}");
        interceptor.intercept(bare, null);

        assertThat(MDC.get("orderId")).isNull();
        assertThat(MDC.get("eventId")).isNull();
        assertThat(MDC.get("topic")).isEqualTo("orders.created");
    }

    @Test
    void removesTheValuesAfterTheRecordSoTheNextOneStartsClean() {
        interceptor.intercept(record("order-1", "event-1", "orders.created", null), null);
        interceptor.afterRecord(record("order-1", "event-1", "orders.created", null), null);
        assertThat(MDC.getCopyOfContextMap()).isNullOrEmpty();

        // a record without headers right after must not inherit the previous event id
        interceptor.intercept(new ConsumerRecord<>("payments.denied", 0, 1L, "order-2", "{}"), null);
        assertThat(MDC.get("orderId")).isEqualTo("order-2");
        assertThat(MDC.get("eventId")).isNull();
    }

    @Test
    void keepsUnrelatedMdcEntries() {
        MDC.put("traceId", "abc");
        interceptor.intercept(record("order-1", "event-1", "orders.created", null), null);
        interceptor.afterRecord(record("order-1", "event-1", "orders.created", null), null);
        assertThat(MDC.get("traceId")).isEqualTo("abc");
    }

    @Test
    void threadsDoNotSeeEachOthersRecord() {
        CompletableFuture<String> a = CompletableFuture.supplyAsync(() -> orderIdSeenBy("order-a"));
        CompletableFuture<String> b = CompletableFuture.supplyAsync(() -> orderIdSeenBy("order-b"));
        assertThat(a.join()).isEqualTo("order-a");
        assertThat(b.join()).isEqualTo("order-b");
    }

    private String orderIdSeenBy(String order) {
        interceptor.intercept(record(order, "e", "orders.created", null), null);
        try {
            Thread.sleep(50);
            return MDC.get("orderId");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            interceptor.afterRecord(record(order, "e", "orders.created", null), null);
        }
    }

    @Test
    void countsAndLabelsAReplayedRecord() {
        interceptor.intercept(
                record("order-1", "event-1", "payments.denied", "payments.denied.orders-service.dlt-0@4"), null);

        assertThat(MDC.get("replayOf")).isEqualTo("payments.denied.orders-service.dlt-0@4");
        assertThat(meters.get("saga.replays.received")
                        .tag("topic", "payments.denied")
                        .counter()
                        .count())
                .isEqualTo(1.0);
    }

    private static ConsumerRecord<Object, Object> record(String key, String eventId, String type, String replayOf) {
        ConsumerRecord<Object, Object> record = new ConsumerRecord<>(type, 0, 0L, key, "{}");
        record.headers().add("event-id", eventId.getBytes(StandardCharsets.UTF_8));
        record.headers().add("event-type", type.getBytes(StandardCharsets.UTF_8));
        if (replayOf != null) {
            record.headers().add("x-replay-of", replayOf.getBytes(StandardCharsets.UTF_8));
        }
        return record;
    }
}
