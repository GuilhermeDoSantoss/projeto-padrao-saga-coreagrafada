package io.github.guilhermedosantoss.sagacommerce.messaging.inbox;

/** Result recorded for a processed delivery (ADR-006); matches {@code ck_processed_messages_outcome}. */
public enum InboxOutcome {
    /** The event changed local state. */
    APPLIED,
    /** The event was valid but had nothing left to do (e.g. the transition already happened). */
    NO_OP,
    /** The event contradicts the local state (e.g. release of a confirmed reservation); state is unchanged. */
    ANOMALY
}
