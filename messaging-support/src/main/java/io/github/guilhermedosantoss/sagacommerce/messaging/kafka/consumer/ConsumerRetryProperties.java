package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Blocking retry of technical consumer errors ({@code saga.messaging.consumer.retry.*}, blueprint §15.1):
 * exponential backoff from 1s to 30s with jitter, 8 deliveries in total (waits of 1+2+4+8+16+30+30s, about
 * 91 seconds), then DLT.
 * Blocking retry keeps the per-key order that non-blocking retry topics would break.
 *
 * @param initialInterval wait before the first retry
 * @param multiplier growth factor between retries
 * @param maxInterval cap of a single wait; must stay well below {@code max.poll.interval.ms}
 * @param jitter random deviation applied to each wait, so consumers do not retry in lockstep
 * @param maxDeliveries total deliveries of a failing record, the first one included
 */
@ConfigurationProperties(prefix = "saga.messaging.consumer.retry")
public record ConsumerRetryProperties(
        @DefaultValue("1s") Duration initialInterval,
        @DefaultValue("2.0") double multiplier,
        @DefaultValue("30s") Duration maxInterval,
        @DefaultValue("500ms") Duration jitter,
        @DefaultValue("8") int maxDeliveries) {

    public ConsumerRetryProperties {
        if (initialInterval.isNegative() || initialInterval.isZero()) {
            throw new IllegalArgumentException("saga.messaging.consumer.retry.initial-interval must be positive");
        }
        if (maxInterval.compareTo(initialInterval) < 0) {
            throw new IllegalArgumentException(
                    "saga.messaging.consumer.retry.max-interval must be >= initial-interval");
        }
        if (multiplier < 1.0) {
            throw new IllegalArgumentException("saga.messaging.consumer.retry.multiplier must be >= 1");
        }
        if (jitter.isNegative() || jitter.compareTo(initialInterval) >= 0) {
            throw new IllegalArgumentException(
                    "saga.messaging.consumer.retry.jitter must be >= 0 and below initial-interval");
        }
        if (maxDeliveries < 1) {
            throw new IllegalArgumentException("saga.messaging.consumer.retry.max-deliveries must be >= 1");
        }
    }
}
