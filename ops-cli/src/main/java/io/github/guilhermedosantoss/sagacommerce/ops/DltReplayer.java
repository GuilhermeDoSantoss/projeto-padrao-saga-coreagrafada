package io.github.guilhermedosantoss.sagacommerce.ops;

import io.github.guilhermedosantoss.sagacommerce.ops.ReplayDecision.Verdict;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.AuthenticationException;
import org.apache.kafka.common.errors.AuthorizationException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordBatchTooLargeException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.apache.kafka.common.serialization.StringSerializer;

/**
 * Inspection and audited replay of the saga's dead-letter topics (ADR-017).
 *
 * <p>A replay republishes the parked record to its original topic with the <strong>same key and value</strong>
 * (same {@code eventId}, {@code correlationId}, {@code causationId} and {@code schemaVersion}) and the original
 * headers. Only the dead-letter diagnostics are dropped, and replay metadata is added under {@code x-replay-*}. The
 * key keeps the order id, so the event lands on the same partition as before. The consumer's transactional inbox
 * deduplicates by {@code eventId}, so a replay never produces a second business effect, even if repeated or if
 * another consumer group of the same topic already processed the event.
 */
public final class DltReplayer implements AutoCloseable {

    private static final Predicate<String> DROPPED_ON_REPLAY = name -> name.startsWith("kafka_dlt-")
            || name.equals(DltRecord.ERROR_CATEGORY)
            || name.startsWith("x-replay")
            || name.equals(DltRecord.REPLAYED_BY)
            || name.equals(DltRecord.REPLAYED_AT);

    /** The producer gives up after this; the wait below is longer, so the future always completes first. */
    private static final int DELIVERY_TIMEOUT_MS = 20_000;

    private static final long SEND_WAIT_SECONDS = 30;

    private final String bootstrapServers;
    private final Admin admin;
    private final KafkaProducer<String, String> producer;
    private final ReplayAuditLog audit;
    private final ReplayPolicy policy;
    private final Clock clock;

    public DltReplayer(String bootstrapServers, ReplayPolicy policy, Clock clock) {
        this.bootstrapServers = Objects.requireNonNull(bootstrapServers, "bootstrapServers");
        this.policy = Objects.requireNonNull(policy, "policy");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers));
        Properties properties = new Properties();
        properties.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        properties.put(ProducerConfig.CLIENT_ID_CONFIG, "saga-ops-replayer");
        properties.put(ProducerConfig.ACKS_CONFIG, "all");
        properties.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
        properties.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 10_000);
        properties.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, DELIVERY_TIMEOUT_MS);
        properties.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, 15_000);
        properties.put(ProducerConfig.LINGER_MS_CONFIG, 0);
        properties.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        properties.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class.getName());
        this.producer = new KafkaProducer<>(properties);
        this.audit = new ReplayAuditLog(bootstrapServers, producer);
        audit.ensureTopic(admin);
    }

    /** Dead-letter topics of the cluster ({@code *.dlt}) with the number of records each one retains. */
    public Map<String, Long> inventory() {
        try {
            List<String> topics = deadLetterTopics();
            Map<String, Long> counts = new TreeMap<>();
            for (String topic : topics) {
                counts.put(topic, retained(topic));
            }
            return counts;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        } catch (Exception ex) {
            throw new IllegalStateException("cannot list the dead-letter topics", ex);
        }
    }

    private List<String> deadLetterTopics() throws Exception {
        return admin.listTopics().names().get(30, TimeUnit.SECONDS).stream()
                .filter(name -> name.endsWith(".dlt"))
                .sorted()
                .toList();
    }

    /**
     * A misspelt topic reads as empty, and "0 records" would tell the operator that nothing is parked.
     *
     * @throws IllegalArgumentException if the cluster has no such dead-letter topic
     */
    private void requireDeadLetterTopic(String dltTopic) {
        List<String> topics;
        try {
            topics = deadLetterTopics();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        } catch (Exception ex) {
            throw new IllegalStateException("cannot list the dead-letter topics", ex);
        }
        if (!topics.contains(dltTopic)) {
            throw new IllegalArgumentException(
                    dltTopic + " is not a dead-letter topic of this cluster (list them with: ops-cli inventory)");
        }
    }

    /**
     * Every parked record of a dead-letter topic with the decision the policy would take now.
     *
     * @throws IllegalArgumentException if the cluster has no such dead-letter topic
     */
    public List<ReplayDecision> plan(String dltTopic) {
        requireDeadLetterTopic(dltTopic);
        Set<String> handled = ReplayAuditLog.handled(audit.lastActions());
        return new TopicReader(bootstrapServers)
                .readAll(dltTopic).stream()
                        .map(DltRecord::from)
                        .map(record -> policy.decide(record, handled))
                        .toList();
    }

    /**
     * Replays the eligible records of {@code dltTopic} (optionally only the given {@code coordinates}). With
     * {@code dryRun}, nothing is published or audited: the result shows what would happen.
     *
     * @param readiness called once before publishing; a failed check stops the replay before any effect
     * @throws IllegalArgumentException if the topic or one of the {@code coordinates} does not exist: a replay of
     *     nothing must not look like a success
     */
    public List<ReplayResult> replay(
            String dltTopic,
            Collection<String> coordinates,
            String operator,
            String reason,
            boolean dryRun,
            ReadinessCheck readiness) {
        requireText(operator, "operator");
        requireText(reason, "reason");
        List<ReplayDecision> parked = plan(dltTopic);
        List<String> found = parked.stream().map(d -> d.record().coordinates()).toList();
        List<String> missing =
                coordinates.stream().filter(c -> !found.contains(c)).toList();
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("no record parked at " + missing + " in " + dltTopic);
        }
        List<ReplayDecision> selected = parked.stream()
                .filter(d ->
                        coordinates.isEmpty() || coordinates.contains(d.record().coordinates()))
                .toList();
        List<ReplayResult> results = new ArrayList<>();
        boolean anyEligible = selected.stream().anyMatch(d -> d.verdict() == Verdict.ELIGIBLE);
        if (anyEligible && !dryRun) {
            readiness.verify(); // the cause must be gone before anything is republished
        }
        for (ReplayDecision decision : selected) {
            if (decision.verdict() != Verdict.ELIGIBLE) {
                results.add(ReplayResult.skipped(decision));
            } else if (dryRun) {
                results.add(ReplayResult.wouldReplay(decision));
            } else {
                results.add(replayOne(decision.record(), operator, reason));
            }
        }
        return results;
    }

    private ReplayResult replayOne(DltRecord record, String operator, String reason) {
        // re-read the audit right before STARTED: another operator may have replayed this record since plan()
        if (ReplayAuditLog.handled(audit.lastActions()).contains(record.coordinates())) {
            return ReplayResult.skipped(
                    new ReplayDecision(record, Verdict.ALREADY_REPLAYED, "replayed by another run in the meantime"));
        }
        Instant now = clock.instant();
        String original = record.originalTopic().orElseThrow();
        audit.append(entry("STARTED", record, null, operator, reason, null, now));
        ProducerRecord<String, String> replay = new ProducerRecord<>(original, record.key(), record.value());
        RecordHeaders headers = new RecordHeaders();
        record.headers().forEach((name, value) -> {
            if (!DROPPED_ON_REPLAY.test(name)) {
                headers.add(name, value);
            }
        });
        headers.add(DltRecord.REPLAY_OF, utf8(record.coordinates()));
        headers.add(DltRecord.REPLAY_COUNT, utf8(Integer.toString(record.replayCount() + 1)));
        headers.add(DltRecord.REPLAYED_BY, utf8(operator));
        headers.add(DltRecord.REPLAYED_AT, utf8(now.toString()));
        headers.forEach(h -> replay.headers().add(h));
        RecordMetadata sent;
        try {
            sent = producer.send(replay).get(SEND_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt(); // STARTED stays: in doubt, resolved with "resolve"
            throw new IllegalStateException("interrupted while replaying " + record.coordinates(), ex);
        } catch (ExecutionException ex) {
            if (rejectedByTheBroker(ex.getCause())) {
                audit.append(entry(
                        "FAILED", record, null, operator, reason, ex.getCause().toString(), clock.instant()));
                return ReplayResult.failed(record, ex.getCause().toString());
            }
            return ReplayResult.inDoubt(record, String.valueOf(ex.getCause())); // may have been written
        } catch (java.util.concurrent.TimeoutException ex) {
            return ReplayResult.inDoubt(record, ex.toString());
        } catch (RuntimeException ex) {
            // send() threw before handing the record to the network (serialization, metadata): nothing was written
            audit.append(entry("FAILED", record, null, operator, reason, ex.toString(), clock.instant()));
            return ReplayResult.failed(record, ex.toString());
        }
        String target = sent.topic() + ":" + sent.partition() + ":" + sent.offset();
        // outside the try: if this audit line cannot be written, STARTED stays and the record is in doubt, never
        // silently replayable again
        audit.append(entry("REPLAYED", record, target, operator, reason, null, clock.instant()));
        return ReplayResult.replayed(record, target);
    }

    /**
     * Errors with which the broker or the client refused the record outright, so it was certainly not written. Any
     * other error (timeouts, retriable errors, unknown server errors) leaves the publication in doubt.
     */
    private static boolean rejectedByTheBroker(Throwable cause) {
        return cause instanceof RecordTooLargeException
                || cause instanceof RecordBatchTooLargeException
                || cause instanceof InvalidTopicException
                || cause instanceof AuthorizationException
                || cause instanceof AuthenticationException
                || cause instanceof SerializationException;
    }

    /**
     * Settles the replays of {@code dltTopic} left in doubt ({@code STARTED} without an outcome) by looking for the
     * republished record in the original topic ({@code x-replay-of} = the parked record). Found: audited as
     * {@code REPLAYED}. Not found: audited as {@code FAILED}, so the record can be replayed again (the consumer's
     * inbox still absorbs a duplicate). Run it only when no other replay of this topic is in progress.
     */
    public List<ReplayStatus> resolveInDoubt(String dltTopic, String operator, String reason) {
        requireText(operator, "operator");
        requireText(reason, "reason");
        requireDeadLetterTopic(dltTopic);
        List<ReplayStatus> resolved = new ArrayList<>();
        for (ReplayAuditLog.Entry entry : audit.lastActions().values()) {
            if (!entry.dltRecord().startsWith(dltTopic + ":") || !"STARTED".equals(entry.action())) {
                continue;
            }
            Optional<String> published = new TopicReader(bootstrapServers)
                    .readAll(entry.originalTopic()).stream()
                            .filter(r -> replayOf(r.headers().lastHeader(DltRecord.REPLAY_OF), entry.dltRecord()))
                            .map(r -> r.topic() + ":" + r.partition() + ":" + r.offset())
                            .findFirst();
            ReplayAuditLog.Entry outcome = published.isPresent()
                    ? copy(
                            entry,
                            "REPLAYED",
                            published.get(),
                            operator,
                            reason,
                            "resolved: found in the original topic")
                    : copy(entry, "FAILED", null, operator, reason, "resolved: not found in " + entry.originalTopic());
            audit.append(outcome);
            resolved.add(new ReplayStatus(
                    outcome,
                    published.isPresent() ? ReplayStatus.State.WAITING : ReplayStatus.State.FAILED,
                    outcome.detail()));
        }
        return resolved;
    }

    private static boolean replayOf(org.apache.kafka.common.header.Header header, String coordinates) {
        return header != null && coordinates.equals(new String(header.value(), StandardCharsets.UTF_8));
    }

    private ReplayAuditLog.Entry copy(
            ReplayAuditLog.Entry entry,
            String action,
            String replayedTo,
            String operator,
            String reason,
            String detail) {
        return new ReplayAuditLog.Entry(
                action,
                entry.dltRecord(),
                entry.eventId(),
                entry.eventType(),
                entry.originalTopic(),
                entry.consumerGroup(),
                replayedTo,
                operator,
                reason,
                detail,
                clock.instant());
    }

    /**
     * Outcome of every audited replay of {@code dltTopic}: consumed by the original consumer group, parked again in
     * a dead-letter topic (the cause is still there), or still waiting.
     */
    public List<ReplayStatus> status(String dltTopic) {
        requireDeadLetterTopic(dltTopic);
        Map<String, ReplayAuditLog.Entry> last = audit.lastActions();
        List<DltRecord> parked = new TopicReader(bootstrapServers)
                .readAll(dltTopic).stream().map(DltRecord::from).toList();
        List<ReplayStatus> statuses = new ArrayList<>();
        for (ReplayAuditLog.Entry entry : last.values()) {
            if (!entry.dltRecord().startsWith(dltTopic + ":")) {
                continue;
            }
            statuses.add(statusOf(entry, parked));
        }
        return statuses;
    }

    private ReplayStatus statusOf(ReplayAuditLog.Entry entry, List<DltRecord> parked) {
        Optional<DltRecord> parkedAgain = parked.stream()
                .filter(r -> r.text(DltRecord.REPLAY_OF)
                        .filter(entry.dltRecord()::equals)
                        .isPresent())
                .findFirst();
        if (parkedAgain.isPresent()) {
            return new ReplayStatus(
                    entry, ReplayStatus.State.PARKED_AGAIN, parkedAgain.get().coordinates());
        }
        return switch (entry.action()) {
            case "STARTED" -> new ReplayStatus(entry, ReplayStatus.State.IN_DOUBT, "publication not confirmed");
            case "FAILED" -> new ReplayStatus(entry, ReplayStatus.State.FAILED, entry.detail());
            default ->
                consumed(entry)
                        ? new ReplayStatus(entry, ReplayStatus.State.CONSUMED, entry.consumerGroup())
                        : new ReplayStatus(entry, ReplayStatus.State.WAITING, entry.consumerGroup());
        };
    }

    /** The original consumer group committed past the replayed record. */
    private boolean consumed(ReplayAuditLog.Entry entry) {
        if (entry.replayedTo() == null || entry.consumerGroup() == null) {
            return false;
        }
        String[] target = entry.replayedTo().split(":");
        TopicPartition partition = new TopicPartition(target[0], Integer.parseInt(target[1]));
        long offset = Long.parseLong(target[2]);
        try {
            OffsetAndMetadata committed = admin.listConsumerGroupOffsets(entry.consumerGroup())
                    .partitionsToOffsetAndMetadata()
                    .get(30, TimeUnit.SECONDS)
                    .get(partition);
            return committed != null && committed.offset() > offset;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        } catch (Exception ex) {
            throw new IllegalStateException("cannot read the offsets of " + entry.consumerGroup(), ex);
        }
    }

    List<ReplayAuditLog.Entry> auditTrail() {
        return audit.readAll();
    }

    private long retained(String topic) throws Exception {
        var partitions = admin
                .describeTopics(List.of(topic))
                .allTopicNames()
                .get(30, TimeUnit.SECONDS)
                .get(topic)
                .partitions()
                .stream()
                .map(p -> new TopicPartition(topic, p.partition()))
                .toList();
        var earliest = admin.listOffsets(partitions.stream()
                        .collect(java.util.stream.Collectors.toMap(p -> p, p -> OffsetSpec.earliest())))
                .all()
                .get(30, TimeUnit.SECONDS);
        var latest = admin.listOffsets(partitions.stream()
                        .collect(java.util.stream.Collectors.toMap(p -> p, p -> OffsetSpec.latest())))
                .all()
                .get(30, TimeUnit.SECONDS);
        long total = 0;
        for (TopicPartition partition : partitions) {
            total += latest.get(partition).offset() - earliest.get(partition).offset();
        }
        return total;
    }

    private static ReplayAuditLog.Entry entry(
            String action,
            DltRecord record,
            String replayedTo,
            String operator,
            String reason,
            String detail,
            Instant at) {
        return new ReplayAuditLog.Entry(
                action,
                record.coordinates(),
                record.eventId().orElse(null),
                record.eventType().orElse(null),
                record.originalTopic().orElse(null),
                record.consumerGroup().orElse(null),
                replayedTo,
                operator,
                reason,
                detail,
                at);
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required: every replay is attributed and justified");
        }
    }

    @Override
    public void close() {
        producer.close();
        admin.close();
    }
}
