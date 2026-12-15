package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.config;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReservationMismatchException;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ReservationNotFoundException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationNotEligibleException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.DomainValidationException;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.stock.StockInvariantViolationException;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeReader;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.InvalidEventException;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer.ConsumerRetryProperties;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer.DeadLetterErrorHandlers;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer.ErrorCategory;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;

/**
 * Consumer error policy of blueprint §15.1. Spring Boot applies the {@link CommonErrorHandler} bean to the
 * listener containers. Everything not listed here is technical (database down, lock timeout, the retry of a
 * concurrent duplicate decision) and is retried in place before going to {@code <topic>.inventory-service.dlt}.
 */
@Configuration(proxyBeanMethods = false)
class KafkaConsumerConfiguration {

    @Bean
    EnvelopeReader envelopeReader() {
        return new EnvelopeReader();
    }

    @Bean
    CommonErrorHandler inventoryConsumerErrorHandler(
            KafkaTemplate<String, String> template,
            ConsumerRetryProperties retry,
            @Value("${spring.application.name}") String serviceName,
            MeterRegistry meters) {
        Map<Class<? extends Exception>, ErrorCategory> classified = new LinkedHashMap<>();
        classified.put(InvalidEventException.class, ErrorCategory.CONTRACT);
        classified.put(DomainValidationException.class, ErrorCategory.CONTRACT);
        classified.put(ReservationNotFoundException.class, ErrorCategory.SEMANTIC);
        classified.put(ReservationMismatchException.class, ErrorCategory.SEMANTIC);
        classified.put(ReservationNotEligibleException.class, ErrorCategory.SEMANTIC);
        // corrupted balances cannot heal by retrying; dead-letter at once and keep the partition moving
        classified.put(StockInvariantViolationException.class, ErrorCategory.SEMANTIC);
        return DeadLetterErrorHandlers.create(template, serviceName, retry, classified, meters);
    }
}
