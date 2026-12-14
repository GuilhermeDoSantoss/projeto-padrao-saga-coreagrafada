package io.github.guilhermedosantoss.sagacommerce.inventory;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/** Reads the Inventory counters registered by the listeners. */
final class InventoryMetrics {

    private InventoryMetrics() {}

    static double counter(MeterRegistry meters, String name, String consumer) {
        Counter counter = meters.find(name).tag("consumer", consumer).counter();
        return counter == null ? 0 : counter.count();
    }
}
