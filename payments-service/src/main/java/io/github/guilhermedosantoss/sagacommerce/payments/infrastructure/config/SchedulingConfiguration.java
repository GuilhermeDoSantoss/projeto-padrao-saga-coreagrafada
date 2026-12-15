package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables {@code @Scheduled} jobs; tests can switch them off with {@code saga.payments.scheduling.enabled=false}. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(
        prefix = "saga.payments.scheduling",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
class SchedulingConfiguration {}
