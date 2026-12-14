package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.health;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.DescribeClusterOptions;
import org.springframework.boot.health.contributor.AbstractHealthIndicator;
import org.springframework.boot.health.contributor.Health;

/**
 * Reports whether the Kafka cluster answers a metadata request within the configured timeout.
 *
 * <p>It is deliberately <em>not</em> part of the readiness group: a service must keep accepting
 * requests while Kafka is down, because the outbox buffers the events (ADR-005).
 */
public final class KafkaBrokerHealthIndicator extends AbstractHealthIndicator {

    private final Admin admin;
    private final Duration timeout;

    public KafkaBrokerHealthIndicator(Admin admin, Duration timeout) {
        super("Kafka cluster is not reachable");
        this.admin = Objects.requireNonNull(admin, "admin");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
    }

    @Override
    protected void doHealthCheck(Health.Builder builder) throws Exception {
        int timeoutMs = Math.toIntExact(timeout.toMillis());
        var cluster = admin.describeCluster(new DescribeClusterOptions().timeoutMs(timeoutMs));
        int nodes = cluster.nodes().get(timeoutMs, TimeUnit.MILLISECONDS).size();
        builder.up().withDetail("nodes", nodes);
    }
}
