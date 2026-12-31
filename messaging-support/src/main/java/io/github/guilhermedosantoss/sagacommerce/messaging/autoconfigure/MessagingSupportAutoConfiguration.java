package io.github.guilhermedosantoss.sagacommerce.messaging.autoconfigure;

import io.github.guilhermedosantoss.sagacommerce.messaging.jdbc.DatabaseCredentialsGuard;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer.ConsumerRetryProperties;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.health.KafkaBrokerHealthIndicator;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.health.KafkaListenersHealthIndicator;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.health.KafkaTopicsHealthIndicator;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.ConsumerLagMetrics;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.DeadLetterTopicMetrics;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioner;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicProvisioningScheduler;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.topic.TopicsProperties;
import io.github.guilhermedosantoss.sagacommerce.messaging.support.ExponentialBackoff;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.listener.MessageListenerContainer;

/**
 * Registers topic provisioning and Kafka health indicators for every service that uses Spring
 * Kafka. All beans are generic infrastructure; nothing here knows about orders, stock or payments.
 */
@AutoConfiguration(after = KafkaAutoConfiguration.class)
@ConditionalOnClass(Admin.class)
@ConditionalOnBean(KafkaAdmin.class)
@EnableConfigurationProperties({TopicsProperties.class, KafkaClientProperties.class, ConsumerRetryProperties.class})
public class MessagingSupportAutoConfiguration {

    /** PEND-F1-03: a missing database password stops the service before the pool connects. */
    @Bean
    @ConditionalOnClass(name = "com.zaxxer.hikari.HikariDataSource")
    static DatabaseCredentialsGuard databaseCredentialsGuard() {
        return new DatabaseCredentialsGuard();
    }

    @Bean(destroyMethod = "close")
    Admin sagaKafkaAdminClient(KafkaAdmin kafkaAdmin, KafkaClientProperties properties) {
        return Admin.create(adminClientConfig(kafkaAdmin.getConfigurationProperties(), properties.operationTimeout()));
    }

    /**
     * Admin client settings derived from Spring Boot's Kafka admin properties. The client id gets a
     * dedicated suffix so it never collides with the service's producers and consumers (JMX AppInfo
     * registration, per-client metrics and quotas).
     */
    static Map<String, Object> adminClientConfig(Map<String, Object> base, Duration operationTimeout) {
        Map<String, Object> config = new HashMap<>(base);
        int timeoutMs = Math.toIntExact(operationTimeout.toMillis());
        config.put(AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, timeoutMs);
        config.put(AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, timeoutMs);
        Object clientId = config.get(AdminClientConfig.CLIENT_ID_CONFIG);
        config.put(AdminClientConfig.CLIENT_ID_CONFIG, (clientId == null ? "saga" : clientId) + "-saga-admin");
        return config;
    }

    @Bean
    TopicProvisioner sagaTopicProvisioner(Admin sagaKafkaAdminClient, KafkaClientProperties properties) {
        return new TopicProvisioner(sagaKafkaAdminClient, properties.operationTimeout());
    }

    @Bean
    TopicProvisioningScheduler sagaTopicProvisioningScheduler(
            TopicProvisioner sagaTopicProvisioner, TopicsProperties topics) {
        var backoff = new ExponentialBackoff(
                topics.provisioning().initialBackoff(), topics.provisioning().maxBackoff());
        return new TopicProvisioningScheduler(sagaTopicProvisioner, topics.resolve(), backoff);
    }

    @Bean
    KafkaBrokerHealthIndicator kafkaBrokerHealthIndicator(
            Admin sagaKafkaAdminClient, KafkaClientProperties properties) {
        return new KafkaBrokerHealthIndicator(sagaKafkaAdminClient, properties.operationTimeout());
    }

    @Bean
    KafkaTopicsHealthIndicator kafkaTopicsHealthIndicator(TopicProvisioningScheduler sagaTopicProvisioningScheduler) {
        return new KafkaTopicsHealthIndicator(sagaTopicProvisioningScheduler);
    }

    @Bean
    KafkaListenersHealthIndicator kafkaListenersHealthIndicator() {
        return new KafkaListenersHealthIndicator();
    }

    /** Gauges per owned dead-letter topic; refreshed only when the service enables scheduling. */
    @Bean
    DeadLetterTopicMetrics deadLetterTopicMetrics(
            Admin sagaKafkaAdminClient, TopicsProperties topics, ObjectProvider<MeterRegistry> meters) {
        return new DeadLetterTopicMetrics(sagaKafkaAdminClient, topics, meters.getIfAvailable());
    }

    /** Lag gauges of every {@code @KafkaListener} subscription; refreshed only when the service enables scheduling. */
    @Bean
    ConsumerLagMetrics consumerLagMetrics(
            Admin sagaKafkaAdminClient,
            ObjectProvider<KafkaListenerEndpointRegistry> listeners,
            ObjectProvider<MeterRegistry> meters) {
        return new ConsumerLagMetrics(
                sagaKafkaAdminClient, () -> subscriptions(listeners.getIfAvailable()), meters.getIfAvailable());
    }

    static Map<String, Set<String>> subscriptions(KafkaListenerEndpointRegistry registry) {
        Map<String, Set<String>> subscriptions = new TreeMap<>();
        if (registry == null) {
            return subscriptions;
        }
        for (MessageListenerContainer container : registry.getListenerContainers()) {
            String[] topics = container.getContainerProperties().getTopics();
            if (container.getGroupId() != null && topics != null) {
                subscriptions
                        .computeIfAbsent(container.getGroupId(), group -> new LinkedHashSet<>())
                        .addAll(List.of(topics));
            }
        }
        return subscriptions;
    }
}
