package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Enables {@code @Scheduled} jobs; tests can switch them off with {@code saga.orders.scheduling.enabled=false}. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "saga.orders.scheduling", name = "enabled", havingValue = "true", matchIfMissing = true)
class SchedulingConfiguration {}
