package io.github.guilhermedosantoss.sagacommerce.ops;

import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.TopicExistsException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Durable audit trail of every replay, on its own topic ({@value #TOPIC}, one partition, 365 days). Each replay
 * writes {@code STARTED} before publishing and {@code REPLAYED} (or {@code FAILED}) after the broker acknowledged:
 * a crash in between leaves the record "in doubt" instead of silently replayable again.
 */
public final class ReplayAuditLog {

    static final String TOPIC = "saga.ops.dlt-replays";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** One line of the audit trail. */
    public record Entry(
            String action,
            String dltRecord,
            String eventId,
            String eventType,
            String originalTopic,
            String consumerGroup,
            String replayedTo,
            String operator,
            String reason,
            String detail,
            Instant at) {}

    private final String bootstrapServers;
    private final KafkaProducer<String, String> producer;

    ReplayAuditLog(String bootstrapServers, KafkaProducer<String, String> producer) {
        this.bootstrapServers = bootstrapServers;
        this.producer = producer;
    }

    /** Creates the audit topic when it does not exist yet (the broker never auto-creates topics, ADR-004). */
    void ensureTopic(Admin admin) {
        try {
            admin.createTopics(List.of(new NewTopic(TOPIC, 1, (short) 1)
                            .configs(Map.of("retention.ms", Long.toString(TimeUnit.DAYS.toMillis(365))))))
                    .all()
                    .get(30, TimeUnit.SECONDS);
        } catch (ExecutionException ex) {
            if (!(ex.getCause() instanceof TopicExistsException)) {
                throw new IllegalStateException("cannot create " + TOPIC, ex);
            }
        } catch (Exception ex) {
            throw new IllegalStateException("cannot create " + TOPIC, ex);
        }
    }

    /** Appends and waits for the acknowledgement: an unacknowledged audit line is a failed step. */
    void append(Entry entry) {
        try {
            producer.send(new ProducerRecord<>(TOPIC, entry.dltRecord(), JSON.writeValueAsString(entry)))
                    .get(30, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while writing the audit log", ex);
        } catch (Exception ex) {
            throw new IllegalStateException("cannot write the audit log", ex);
        }
    }

    List<Entry> readAll() {
        return new TopicReader(bootstrapServers)
                .readAll(TOPIC).stream()
                        .map(r -> JSON.readValue(r.value(), Entry.class))
                        .toList();
    }

    /** Last audit action per parked record. */
    Map<String, Entry> lastActions() {
        Map<String, Entry> last = new LinkedHashMap<>();
        for (Entry entry : readAll()) {
            last.put(entry.dltRecord(), entry);
        }
        return last;
    }

    /**
     * Parked records that must not be replayed again: {@code REPLAYED}, and {@code STARTED} without an outcome (in
     * doubt: the publication may have happened). A {@code FAILED} replay may be tried again.
     */
    static Set<String> handled(Map<String, Entry> lastActions) {
        Set<String> handled = new HashSet<>();
        lastActions.forEach((coordinates, entry) -> {
            if (!"FAILED".equals(entry.action())) {
                handled.add(coordinates);
            }
        });
        return handled;
    }
}
