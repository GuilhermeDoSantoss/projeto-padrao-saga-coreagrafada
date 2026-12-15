package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.config;

import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.InvalidEventException;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer.ConsumerRetryProperties;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer.DeadLetterErrorHandlers;
import io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer.ErrorCategory;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.DomainValidationException;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;

/**
 * Consumer error policy (blueprint §15.1): contract errors go straight to {@code inventory.reserved.payments-service.dlt};
 * everything else (database down, the retry of a concurrent duplicate request) is retried in place first.
 */
@Configuration(proxyBeanMethods = false)
class KafkaConsumerConfiguration {

    @Bean
    CommonErrorHandler paymentsConsumerErrorHandler(
            KafkaTemplate<String, String> template,
            ConsumerRetryProperties retry,
            @Value("${spring.application.name}") String serviceName,
            MeterRegistry meters) {
        Map<Class<? extends Exception>, ErrorCategory> classified = new LinkedHashMap<>();
        classified.put(InvalidEventException.class, ErrorCategory.CONTRACT);
        classified.put(DomainValidationException.class, ErrorCategory.CONTRACT);
        return DeadLetterErrorHandlers.create(template, serviceName, retry, classified, meters);
    }
}
