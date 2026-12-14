package io.github.guilhermedosantoss.sagacommerce.messaging.autoconfigure;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the administrative Kafka client used for provisioning and health checks.
 *
 * @param operationTimeout upper bound for any admin operation (health check, topic creation)
 */
@ConfigurationProperties(prefix = "saga.messaging.kafka")
public record KafkaClientProperties(@DefaultValue("3s") Duration operationTimeout) {}
