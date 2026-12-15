package io.github.guilhermedosantoss.sagacommerce.ops;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.guilhermedosantoss.sagacommerce.ops.ReplayDecision.Verdict;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Which parked records may go back to their topic, and the metadata read from a dead letter. */
class ReplayPolicyTest {

    private final ReplayPolicy policy = new ReplayPolicy(3);

    @Test
    void onlyTransientFailuresWithAKnownOriginAreEligible() {
        assertThat(policy.decide(parked("TECHNICAL", "orders.created", 0), Set.of())
                        .verdict())
                .isEqualTo(Verdict.ELIGIBLE);
        assertThat(policy.decide(parked("CONTRACT", "orders.created", 0), Set.of())
                        .verdict())
                .isEqualTo(Verdict.MANUAL);
        assertThat(policy.decide(parked("SEMANTIC", "orders.created", 0), Set.of())
                        .verdict())
                .isEqualTo(Verdict.MANUAL);
        assertThat(policy.decide(parked(null, "orders.created", 0), Set.of()).verdict())
                .as("a record not routed by the saga handler is never replayed blindly")
                .isEqualTo(Verdict.MANUAL);
        assertThat(policy.decide(parked("TECHNICAL", null, 0), Set.of()).verdict())
                .isEqualTo(Verdict.MANUAL);
    }

    /** A-F5: the origin header must match the dead-letter topic the record was read from. */
    @Test
    void aForgedOriginHeaderCannotRedirectTheReplayToAnotherTopic() {
        DltRecord honest = parked("TECHNICAL", "orders.created", 0);
        DltRecord forged = new DltRecord(
                "orders.created.inventory-service.dlt",
                honest.partition(),
                honest.offset(),
                honest.timestamp(),
                honest.key(),
                honest.value(),
                withHeader(honest, "kafka_dlt-original-topic", "payments.authorized"));
        DltRecord notADeadLetter = new DltRecord(
                "orders.created",
                honest.partition(),
                honest.offset(),
                honest.timestamp(),
                honest.key(),
                honest.value(),
                honest.headers());

        ReplayDecision decision = policy.decide(forged, Set.of());
        assertThat(decision.verdict()).isEqualTo(Verdict.MANUAL);
        assertThat(decision.reason()).contains("does not match");
        assertThat(policy.decide(notADeadLetter, Set.of()).verdict()).isEqualTo(Verdict.MANUAL);
    }

    private static Map<String, byte[]> withHeader(DltRecord record, String name, String value) {
        Map<String, byte[]> headers = new LinkedHashMap<>(record.headers());
        headers.put(name, utf8(value));
        return headers;
    }

    @Test
    void aRecordThatKeepsComingBackStopsBeingReplayed() {
        assertThat(policy.decide(parked("TECHNICAL", "orders.created", 2), Set.of())
                        .verdict())
                .isEqualTo(Verdict.ELIGIBLE);
        ReplayDecision third = policy.decide(parked("TECHNICAL", "orders.created", 3), Set.of());
        assertThat(third.verdict()).isEqualTo(Verdict.MANUAL);
        assertThat(third.reason()).contains("3 time(s)");
    }

    @Test
    void anUnreadableReplayCountGoesToManualHandlingInsteadOfBreakingTheListing() {
        DltRecord record = parked("TECHNICAL", "orders.created", 0);
        Map<String, byte[]> headers = new LinkedHashMap<>(record.headers());
        headers.put("x-replay-count", utf8("two"));
        DltRecord corrupted = new DltRecord(
                record.dltTopic(),
                record.partition(),
                record.offset(),
                record.timestamp(),
                record.key(),
                record.value(),
                headers);

        assertThat(corrupted.replayCount()).isEqualTo(Integer.MAX_VALUE);
        assertThat(policy.decide(corrupted, Set.of()).verdict()).isEqualTo(Verdict.MANUAL);
    }

    @Test
    void aRecordAlreadyReplayedIsNotReplayedAgain() {
        DltRecord record = parked("TECHNICAL", "orders.created", 0);

        assertThat(policy.decide(record, Set.of(record.coordinates())).verdict())
                .isEqualTo(Verdict.ALREADY_REPLAYED);
    }

    @Test
    void readsTheBinaryOriginAndTheEnvelope() {
        DltRecord record = parked("TECHNICAL", "payments.denied", 1);

        assertThat(record.originalPartition()).contains(2);
        assertThat(record.originalOffset()).contains(41L);
        assertThat(record.eventId()).contains("0194b9a6-0000-7000-8000-000000000001");
        assertThat(record.correlationId()).contains("0194b9a6-0000-7000-8000-000000000002");
        assertThat(record.exceptionClass()).contains("org.springframework.dao.DataAccessResourceFailureException");
        assertThat(record.replayCount()).isEqualTo(1);
        assertThat(record.coordinates()).isEqualTo("payments.denied.orders-service.dlt:0:7");
    }

    @Test
    void anUnreadableValueStillProducesADecision() {
        DltRecord broken = new DltRecord(
                "x.dlt", 0, 0, Instant.EPOCH, "k", "{not json", Map.of("x-error-category", utf8("CONTRACT")));

        assertThat(broken.eventId()).isEmpty();
        assertThat(policy.decide(broken, Set.of()).verdict()).isEqualTo(Verdict.MANUAL);
    }

    static DltRecord parked(String category, String originalTopic, int replays) {
        Map<String, byte[]> headers = new LinkedHashMap<>();
        if (category != null) {
            headers.put("x-error-category", utf8(category));
        }
        if (originalTopic != null) {
            headers.put("kafka_dlt-original-topic", utf8(originalTopic));
        }
        headers.put(
                "kafka_dlt-original-partition", ByteBuffer.allocate(4).putInt(2).array());
        headers.put(
                "kafka_dlt-original-offset", ByteBuffer.allocate(8).putLong(41).array());
        headers.put(
                "kafka_dlt-exception-fqcn",
                utf8("org.springframework.kafka.listener.ListenerExecutionFailedException"));
        headers.put(
                "kafka_dlt-exception-cause-fqcn", utf8("org.springframework.dao.DataAccessResourceFailureException"));
        if (replays > 0) {
            headers.put("x-replay-count", utf8(Integer.toString(replays)));
        }
        String dlt = (originalTopic == null ? "unknown" : originalTopic) + ".orders-service.dlt";
        return new DltRecord(
                dlt,
                0,
                7,
                Instant.EPOCH,
                "0194b9a6-0000-7000-8000-000000000002",
                "{\"eventId\":\"0194b9a6-0000-7000-8000-000000000001\",\"eventType\":\"payments.denied\","
                        + "\"correlationId\":\"0194b9a6-0000-7000-8000-000000000002\"}",
                headers);
    }

    static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
