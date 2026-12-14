package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables {@code @Scheduled} jobs; tests can switch them off with {@code saga.inventory.scheduling.enabled=false}. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(
        prefix = "saga.inventory.scheduling",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
class SchedulingConfiguration {}
