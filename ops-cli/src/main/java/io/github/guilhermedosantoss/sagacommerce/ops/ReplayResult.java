package io.github.guilhermedosantoss.sagacommerce.ops;

/**
 * What happened to one parked record in a replay run.
 *
 * @param detail target {@code topic:partition:offset} when replayed, the reason when skipped, the error when failed
 */
public record ReplayResult(String dltRecord, String eventId, Outcome outcome, String detail) {

    public enum Outcome {
        REPLAYED,
        WOULD_REPLAY,
        SKIPPED_ALREADY_REPLAYED,
        SKIPPED_MANUAL,
        /** The publication may or may not have happened: STARTED stays in the audit; settle with resolve. */
        IN_DOUBT,
        FAILED
    }

    static ReplayResult replayed(DltRecord record, String target) {
        return new ReplayResult(record.coordinates(), record.eventId().orElse(null), Outcome.REPLAYED, target);
    }

    static ReplayResult wouldReplay(ReplayDecision decision) {
        return new ReplayResult(
                decision.record().coordinates(),
                decision.record().eventId().orElse(null),
                Outcome.WOULD_REPLAY,
                decision.reason());
    }

    static ReplayResult skipped(ReplayDecision decision) {
        Outcome outcome = decision.verdict() == ReplayDecision.Verdict.ALREADY_REPLAYED
                ? Outcome.SKIPPED_ALREADY_REPLAYED
                : Outcome.SKIPPED_MANUAL;
        return new ReplayResult(
                decision.record().coordinates(), decision.record().eventId().orElse(null), outcome, decision.reason());
    }

    static ReplayResult failed(DltRecord record, String error) {
        return new ReplayResult(record.coordinates(), record.eventId().orElse(null), Outcome.FAILED, error);
    }

    static ReplayResult inDoubt(DltRecord record, String error) {
        return new ReplayResult(record.coordinates(), record.eventId().orElse(null), Outcome.IN_DOUBT, error);
    }
}
