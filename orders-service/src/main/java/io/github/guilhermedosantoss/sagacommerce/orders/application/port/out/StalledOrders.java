package io.github.guilhermedosantoss.sagacommerce.orders.application.port.out;

import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.StalledOrder;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Local reconciliation queries on the orders table (ADR-014 §5). They never change an order's business state. */
public interface StalledOrders {

    /**
     * Sets {@code stalled_since = now} on non-terminal orders not updated since {@code updatedBefore} and not marked
     * yet, and returns them (at most {@code limit}). Runs in its own short transaction.
     */
    List<StalledOrder> markStalled(Instant updatedBefore, Instant now, int limit);

    /** Non-terminal orders currently marked as stalled, by status. */
    Map<OrderStatus, Long> countStalled();
}
