package io.github.guilhermedosantoss.sagacommerce.ops;

import java.util.Objects;

/**
 * What the replay policy decided for one parked record, and why.
 *
 * @param record the parked record
 * @param verdict the decision
 * @param reason human-readable justification, shown to the operator and written to the audit log
 */
public record ReplayDecision(DltRecord record, Verdict verdict, String reason) {

    public enum Verdict {
        /** Transient failure, origin known, not replayed yet: may go back to its topic. */
        ELIGIBLE,
        /** Already replayed (audit log): replaying again would only be absorbed by the consumer's inbox. */
        ALREADY_REPLAYED,
        /** Needs a person: invalid contract, impossible business fact, or a replay that kept failing. */
        MANUAL
    }

    public ReplayDecision {
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(verdict, "verdict");
        Objects.requireNonNull(reason, "reason");
    }
}
