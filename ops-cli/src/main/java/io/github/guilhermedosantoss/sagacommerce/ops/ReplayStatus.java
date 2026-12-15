package io.github.guilhermedosantoss.sagacommerce.ops;

/** Outcome of an audited replay, as observed now. */
public record ReplayStatus(ReplayAuditLog.Entry audit, State state, String detail) {

    public enum State {
        /** The original consumer group committed past the replayed record and it did not come back. */
        CONSUMED,
        /** Published, not consumed yet. */
        WAITING,
        /** Consumed and failed again: a new dead letter carries {@code x-replay-of} = this record. */
        PARKED_AGAIN,
        /** {@code STARTED} without an outcome: check whether the publication happened before retrying. */
        IN_DOUBT,
        /** The publication failed; the record may be replayed again. */
        FAILED
    }
}
