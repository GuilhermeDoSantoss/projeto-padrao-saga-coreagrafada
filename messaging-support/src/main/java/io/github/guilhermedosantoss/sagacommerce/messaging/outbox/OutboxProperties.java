package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Outbox relay settings ({@code saga.messaging.outbox.*}, ADR-005).
 *
 * @param relay relay settings
 */
@ConfigurationProperties(prefix = "saga.messaging.outbox")
public record OutboxProperties(@DefaultValue Relay relay) {

    /**
     * Polling publisher settings.
     *
     * @param enabled whether this service runs the relay (opt-in per service)
     * @param pollInterval delay between polling cycles when the outbox is drained
     * @param batchSize maximum rows claimed per cycle
     * @param leaseDuration claim lease; must exceed {@code sendTimeout} so a live relay never loses
     *     its lease while waiting for the broker
     * @param sendTimeout maximum wait for the broker acknowledgement of a claimed batch
     * @param initialBackoff first retry delay after a failed publication
     * @param maxBackoff retry delay cap
     * @param jitterRatio random extra delay as a fraction of the backoff (0 disables jitter)
     * @param maxUnclassifiedAttempts unclassified publish failures after which the event is parked (counted apart
     *     from {@code attempts}, which also counts retriable failures and lease reclaims)
     * @param instanceId lease owner name; defaults to the application name plus a random suffix
     */
    public record Relay(
            @DefaultValue("false") boolean enabled,
            @DefaultValue("500ms") Duration pollInterval,
            @DefaultValue("50") int batchSize,
            @DefaultValue("60s") Duration leaseDuration,
            @DefaultValue("30s") Duration sendTimeout,
            @DefaultValue("1s") Duration initialBackoff,
            @DefaultValue("60s") Duration maxBackoff,
            @DefaultValue("0.2") double jitterRatio,
            @DefaultValue("10") int maxUnclassifiedAttempts,
            String instanceId) {

        public Relay {
            if (batchSize < 1) {
                throw new IllegalArgumentException("saga.messaging.outbox.relay.batch-size must be >= 1");
            }
            if (leaseDuration.compareTo(sendTimeout) <= 0) {
                throw new IllegalArgumentException(
                        "saga.messaging.outbox.relay.lease-duration must exceed send-timeout");
            }
            if (jitterRatio < 0 || jitterRatio > 1) {
                throw new IllegalArgumentException("saga.messaging.outbox.relay.jitter-ratio must be in [0, 1]");
            }
            if (maxUnclassifiedAttempts < 1) {
                throw new IllegalArgumentException(
                        "saga.messaging.outbox.relay.max-unclassified-attempts must be >= 1");
            }
        }
    }
}
