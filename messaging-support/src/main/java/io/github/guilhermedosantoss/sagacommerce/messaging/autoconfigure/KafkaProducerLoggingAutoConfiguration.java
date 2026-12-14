package io.github.guilhermedosantoss.sagacommerce.messaging.autoconfigure;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.support.LoggingProducerListener;
import org.springframework.kafka.support.ProducerListener;

/**
 * Replaces Spring Kafka's default producer listener, which logs the whole record (key and payload)
 * at ERROR on a failed send. Event payloads carry customer identifiers, so failures are logged
 * without contents; the outbox relay logs the event id, attempt and cause (security plan, §19).
 */
@AutoConfiguration(before = KafkaAutoConfiguration.class)
@ConditionalOnClass(ProducerListener.class)
public class KafkaProducerLoggingAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ProducerListener.class)
    LoggingProducerListener<Object, Object> kafkaProducerListener() {
        LoggingProducerListener<Object, Object> listener = new LoggingProducerListener<>();
        listener.setIncludeContents(false);
        return listener;
    }
}
