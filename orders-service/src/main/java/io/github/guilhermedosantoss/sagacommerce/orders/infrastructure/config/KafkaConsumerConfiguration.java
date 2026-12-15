package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.config;

import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeReader;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.InvalidEventException;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer.ConsumerRetryProperties;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer.DeadLetterErrorHandlers;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer.ErrorCategory;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.OrderNotFoundException;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.DomainValidationException;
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
 * listener containers. Everything not listed here is technical (database down, lock timeout) and is retried in
 * place before going to {@code <topic>.orders-service.dlt}.
 */
@Configuration(proxyBeanMethods = false)
class KafkaConsumerConfiguration {

    @Bean
    EnvelopeReader envelopeReader() {
        return new EnvelopeReader();
    }

    @Bean
    CommonErrorHandler ordersConsumerErrorHandler(
            KafkaTemplate<String, String> template,
            ConsumerRetryProperties retry,
            @Value("${spring.application.name}") String serviceName,
            MeterRegistry meters) {
        Map<Class<? extends Exception>, ErrorCategory> classified = new LinkedHashMap<>();
        classified.put(InvalidEventException.class, ErrorCategory.CONTRACT);
        classified.put(DomainValidationException.class, ErrorCategory.CONTRACT);
        // a saga event always follows the order's creation: an unknown order cannot heal by retrying
        classified.put(OrderNotFoundException.class, ErrorCategory.SEMANTIC);
        return DeadLetterErrorHandlers.create(template, serviceName, retry, classified, meters);
    }
}
