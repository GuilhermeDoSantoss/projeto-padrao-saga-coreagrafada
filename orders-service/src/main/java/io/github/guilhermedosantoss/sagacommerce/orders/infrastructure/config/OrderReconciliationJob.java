package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.config;

import io.github.guilhermedosantoss.sagacommerce.messaging.observability.SagaStepObserver;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.StalledOrders;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.ReconcileStalledOrdersUseCase;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.StalledOrder;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderStatus;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the local reconciliation of Orders on a schedule and reports it: one WARN per order that became stalled,
 * with what it is waiting for, and the gauge {@code saga.orders.stalled{status}}. A failure is logged and retried
 * on the next run. It never changes an order's status (ADR-014 §6).
 */
@Component
final class OrderReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(OrderReconciliationJob.class);

    private final SagaStepObserver steps;

    private final ReconcileStalledOrdersUseCase reconcile;
    private final StalledOrders stalledOrders;
    private final Map<OrderStatus, Long> stalled = new ConcurrentHashMap<>();

    OrderReconciliationJob(
            ReconcileStalledOrdersUseCase reconcile,
            StalledOrders stalledOrders,
            MeterRegistry meters,
            ObjectProvider<SagaStepObserver> steps) {
        this.steps = steps.getIfAvailable(SagaStepObserver::noop);
        this.reconcile = reconcile;
        this.stalledOrders = stalledOrders;
        for (OrderStatus status : List.of(OrderStatus.PENDING, OrderStatus.CANCELLATION_PENDING)) {
            stalled.put(status, 0L);
            Gauge.builder("saga.orders.stalled", () -> stalled.get(status))
                    .tag("status", status.name())
                    .description("Non-terminal orders that stopped progressing (marked stalled_since)")
                    .register(meters);
        }
    }

    @Scheduled(
            initialDelayString = "${saga.orders.reconciliation.interval:1m}",
            fixedDelayString = "${saga.orders.reconciliation.interval:1m}")
    void run() {
        try {
            List<StalledOrder> marked = steps.reconciliation("orders", this::runNow);
            if (!marked.isEmpty()) {
                log.info("Reconciliation marked {} stalled order(s); status unchanged", marked.size());
            }
        } catch (RuntimeException ex) {
            log.warn("Order reconciliation failed; will retry on the next run: {}", ex.toString());
        }
    }

    /** One synchronous run: marks, logs each newly stalled order and refreshes the gauges. */
    List<StalledOrder> runNow() {
        List<StalledOrder> marked = reconcile.run();
        marked.forEach(order -> log.warn(
                "Order {} stalled in {} since {}: waiting for {}. Check the dead-letter topics (ops-cli inventory)",
                order.orderId(),
                order.status(),
                order.updatedAt(),
                order.waitingFor()));
        stalled.putAll(stalledOrders.countStalled());
        return marked;
    }
}
