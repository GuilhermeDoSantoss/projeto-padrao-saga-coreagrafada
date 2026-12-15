package io.github.guilhermedosantoss.sagacommerce.messaging.autoconfigure;

import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxMaintenance;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxMaintenanceJob;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxMaintenanceProperties;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxProperties;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxRelay;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxRelayHealthIndicator;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxRelayMetrics;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxRelayScheduler;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxSqlDialect;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxWriter;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.PublishFailureClassifier;
import io.github.guilhermedosantoss.sagacommerce.messaging.tracing.MessageTracing;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.DatabaseMetaData;
import java.time.Clock;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcUtils;
import org.springframework.jdbc.support.MetaDataAccessException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Transactional outbox infrastructure (ADR-005): the writer is available to every service with a
 * {@link JdbcTemplate}; the relay is opt-in through {@code saga.messaging.outbox.relay.enabled}.
 */
@AutoConfiguration(
        afterName = {
            "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration",
            "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration",
            "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
            "org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration",
            "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration",
            "io.github.guilhermedosantoss.sagacommerce.messaging.autoconfigure.ObservabilityAutoConfiguration"
        })
@ConditionalOnClass(JdbcTemplate.class)
@ConditionalOnBean({JdbcTemplate.class, DataSource.class})
@EnableConfigurationProperties({OutboxProperties.class, OutboxMaintenanceProperties.class})
public class OutboxAutoConfiguration {

    @Bean
    OutboxSqlDialect outboxSqlDialect(DataSource dataSource) throws MetaDataAccessException {
        String product = JdbcUtils.extractDatabaseMetaData(dataSource, DatabaseMetaData::getDatabaseProductName);
        return OutboxSqlDialect.fromProductName(product);
    }

    @Bean
    OutboxWriter outboxWriter(
            JdbcTemplate jdbcTemplate,
            OutboxSqlDialect dialect,
            ObjectProvider<Clock> clock,
            ObjectProvider<MessageTracing> tracing) {
        return new OutboxWriter(
                jdbcTemplate,
                dialect,
                clock.getIfAvailable(Clock::systemUTC),
                tracing.getIfAvailable(() -> MessageTracing.NOOP));
    }

    @Bean
    @ConditionalOnProperty(prefix = "saga.messaging.outbox.relay", name = "enabled", havingValue = "true")
    @ConditionalOnBean({KafkaTemplate.class, PlatformTransactionManager.class})
    OutboxRelay outboxRelay(
            JdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager,
            OutboxSqlDialect dialect,
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectProvider<Clock> clock,
            OutboxProperties properties,
            Environment environment,
            ObjectProvider<MessageTracing> tracing,
            ObjectProvider<MeterRegistry> meters) {
        OutboxProperties.Relay relay = properties.relay();
        MeterRegistry registry = meters.getIfAvailable();
        String instanceId = relay.instanceId() != null
                ? relay.instanceId()
                : environment.getProperty("spring.application.name", "service") + "-"
                        + UUID.randomUUID().toString().substring(0, 8);
        return new OutboxRelay(
                jdbcTemplate,
                new TransactionTemplate(transactionManager),
                dialect,
                kafkaTemplate,
                clock.getIfAvailable(Clock::systemUTC),
                relay,
                instanceId,
                new PublishFailureClassifier(),
                tracing.getIfAvailable(() -> MessageTracing.NOOP),
                registry == null ? OutboxRelayMetrics.NONE : new OutboxRelayMetrics(registry));
    }

    @Bean
    @ConditionalOnBean(OutboxRelay.class)
    OutboxRelayScheduler outboxRelayScheduler(OutboxRelay outboxRelay, OutboxProperties properties) {
        return new OutboxRelayScheduler(outboxRelay, properties.relay());
    }

    /** Always present with the outbox, so health groups can reference {@code outboxRelay} in every service. */
    @Bean
    @ConditionalOnClass(HealthIndicator.class)
    OutboxRelayHealthIndicator outboxRelayHealthIndicator(ObjectProvider<OutboxRelayScheduler> scheduler) {
        return new OutboxRelayHealthIndicator(scheduler.getIfAvailable());
    }

    @Bean
    OutboxMaintenance outboxMaintenance(JdbcTemplate jdbcTemplate, OutboxSqlDialect dialect) {
        return new OutboxMaintenance(jdbcTemplate, dialect);
    }

    /** Purge of old {@code SENT} rows and backlog gauges; scheduled only when the service enables scheduling. */
    @Bean
    @ConditionalOnProperty(
            prefix = "saga.messaging.outbox.maintenance",
            name = "enabled",
            havingValue = "true",
            matchIfMissing = true)
    OutboxMaintenanceJob outboxMaintenanceJob(
            OutboxMaintenance outboxMaintenance,
            OutboxMaintenanceProperties properties,
            ObjectProvider<Clock> clock,
            ObjectProvider<MeterRegistry> meters) {
        return new OutboxMaintenanceJob(
                outboxMaintenance, properties, clock.getIfAvailable(Clock::systemUTC), meters.getIfAvailable());
    }
}
