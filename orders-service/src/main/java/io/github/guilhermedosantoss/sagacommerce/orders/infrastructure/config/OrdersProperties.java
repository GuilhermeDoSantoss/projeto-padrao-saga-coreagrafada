package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Orders Service settings ({@code saga.orders.*}).
 *
 * @param idempotency retention and purge of {@code Idempotency-Key} records (blueprint §13)
 */
@ConfigurationProperties("saga.orders")
public record OrdersProperties(@DefaultValue Idempotency idempotency) {

    /**
     * @param retention how long a key protects against duplicates; a repeat after this creates a new order
     * @param purgeInterval delay between purge runs
     * @param purgeBatchSize rows deleted per statement (keeps each delete transaction short)
     */
    public record Idempotency(
            @DefaultValue("7d") Duration retention,
            @DefaultValue("1h") Duration purgeInterval,
            @DefaultValue("500") int purgeBatchSize) {

        public Idempotency {
            if (retention.isNegative() || retention.isZero()) {
                throw new IllegalArgumentException("saga.orders.idempotency.retention must be positive");
            }
            if (purgeBatchSize < 1) {
                throw new IllegalArgumentException("saga.orders.idempotency.purge-batch-size must be >= 1");
            }
        }
    }
}
