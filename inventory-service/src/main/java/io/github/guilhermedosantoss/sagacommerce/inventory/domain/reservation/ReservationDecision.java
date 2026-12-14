package io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation;

import java.util.Objects;

/** Result of {@link ReservationPolicy}: reserve the stock, or record a rejection with its reason. */
public sealed interface ReservationDecision {

    /** Enough active stock: reserve it. */
    record Accept() implements ReservationDecision {}

    /** The reservation is refused; balances are not touched. */
    record Reject(RejectionReason reason) implements ReservationDecision {
        public Reject {
            Objects.requireNonNull(reason, "reason");
        }
    }
}
