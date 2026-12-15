package io.github.guilhermedosantoss.sagacommerce.ops;

import io.github.guilhermedosantoss.sagacommerce.ops.ReplayDecision.Verdict;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Which parked records may go back to their topic (ADR-017).
 *
 * <ul>
 *   <li>Only {@code TECHNICAL} failures: the cause (database down, lock timeout, broker hiccup) can disappear, so
 *       the same event can succeed later. {@code CONTRACT} and {@code SEMANTIC} failures fail the same way every
 *       time; replaying them would only loop, so they stay parked for investigation.
 *   <li>The origin must be known (the {@code kafka_dlt-original-topic} header) and must be the topic the
 *       dead-letter topic is named after ({@code <origin>.<service>.dlt}, see {@code DeadLetterErrorHandlers}). A
 *       header is data anyone with write access to the topic can set; the topic name is not, so a forged origin
 *       cannot send the event to another topic.
 *   <li>At most {@link #maxReplays} replays of the same event: a record that keeps coming back is not transient.
 *   <li>A record already replayed (per the audit log) is not replayed again.
 * </ul>
 */
public final class ReplayPolicy {

    /** {@code <origin>.<service>.dlt}: the service part is a single name without dots. */
    private static final Pattern DEAD_LETTER_NAME = Pattern.compile("(.+)\\.[a-z0-9-]+\\.dlt");

    private final int maxReplays;

    public ReplayPolicy(int maxReplays) {
        if (maxReplays < 1) {
            throw new IllegalArgumentException("maxReplays must be >= 1");
        }
        this.maxReplays = maxReplays;
    }

    public ReplayDecision decide(DltRecord record, Set<String> replayedCoordinates) {
        if (replayedCoordinates.contains(record.coordinates())) {
            return new ReplayDecision(record, Verdict.ALREADY_REPLAYED, "already replayed (audit log)");
        }
        String category = record.errorCategory().orElse("UNKNOWN");
        if (!"TECHNICAL".equals(category)) {
            return new ReplayDecision(
                    record,
                    Verdict.MANUAL,
                    category + " failure: the same event would fail again; investigate (never replayed)");
        }
        if (record.originalTopic().isEmpty()) {
            return new ReplayDecision(record, Verdict.MANUAL, "origin topic header missing; cannot replay safely");
        }
        String origin = record.originalTopic().get();
        if (!origin.equals(originNamedBy(record.dltTopic()))) {
            return new ReplayDecision(
                    record,
                    Verdict.MANUAL,
                    "origin header " + origin + " does not match the dead-letter topic " + record.dltTopic()
                            + "; never replayed");
        }
        if (record.replayCount() >= maxReplays) {
            return new ReplayDecision(
                    record,
                    Verdict.MANUAL,
                    "already replayed " + record.replayCount() + " time(s) and still failing; investigate");
        }
        return new ReplayDecision(record, Verdict.ELIGIBLE, "transient failure; origin " + origin);
    }

    private static String originNamedBy(String deadLetterTopic) {
        var matcher = DEAD_LETTER_NAME.matcher(deadLetterTopic);
        return matcher.matches() ? matcher.group(1) : null;
    }
}
