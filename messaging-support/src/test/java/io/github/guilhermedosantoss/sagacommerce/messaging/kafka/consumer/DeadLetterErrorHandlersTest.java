package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.util.backoff.BackOffExecution;

class DeadLetterErrorHandlersTest {

    static class ContractViolation extends RuntimeException {}

    static class SpecificContractViolation extends ContractViolation {}

    static class UnknownReservation extends RuntimeException {}

    private static final ConsumerRetryProperties RETRY =
            new ConsumerRetryProperties(Duration.ofSeconds(1), 2.0, Duration.ofSeconds(30), Duration.ZERO, 8);

    @Test
    void deadLetterTopicFollowsTheCatalogConvention() {
        assertThat(DeadLetterErrorHandlers.deadLetterTopic("payments.denied", "inventory-service"))
                .isEqualTo("payments.denied.inventory-service.dlt");
    }

    @Test
    void deadLetterTopicRejectsNamesOutsideTheConvention() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> DeadLetterErrorHandlers.deadLetterTopic("orders.created", "Inventory Service"));
    }

    @Test
    void backoffAllowsSevenRetriesFromOneToThirtySecondsForEightDeliveries() {
        BackOffExecution execution = DeadLetterErrorHandlers.backOff(RETRY).start();
        List<Long> waits = new ArrayList<>();
        for (long wait = execution.nextBackOff(); wait != BackOffExecution.STOP; wait = execution.nextBackOff()) {
            waits.add(wait);
        }

        assertThat(waits).containsExactly(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L);
    }

    @Test
    void jitterKeepsEachWaitWithinItsBand() {
        var jittered = new ConsumerRetryProperties(
                Duration.ofSeconds(1), 2.0, Duration.ofSeconds(30), Duration.ofMillis(500), 8);
        BackOffExecution execution = DeadLetterErrorHandlers.backOff(jittered).start();

        long first = execution.nextBackOff();
        assertThat(first).isBetween(500L, 1_500L);
    }

    @Test
    void categorizesThroughTheCauseChainAndDefaultsToTechnical() {
        Map<Class<? extends Exception>, ErrorCategory> categories = new LinkedHashMap<>();
        categories.put(ContractViolation.class, ErrorCategory.CONTRACT);
        categories.put(UnknownReservation.class, ErrorCategory.SEMANTIC);

        var wrapped = new ListenerExecutionFailedException("listener failed", new SpecificContractViolation());

        assertThat(DeadLetterErrorHandlers.categorize(wrapped, categories)).isEqualTo(ErrorCategory.CONTRACT);
        assertThat(DeadLetterErrorHandlers.categorize(new UnknownReservation(), categories))
                .isEqualTo(ErrorCategory.SEMANTIC);
        assertThat(DeadLetterErrorHandlers.categorize(new IllegalStateException("db down"), categories))
                .isEqualTo(ErrorCategory.TECHNICAL);
    }

    @Test
    void springKafkaFatalExceptionsAreLabelledAsContractErrors() {
        var notConvertible = new ListenerExecutionFailedException(
                "listener failed", new org.springframework.messaging.converter.MessageConversionException("bad"));

        assertThat(DeadLetterErrorHandlers.categorize(notConvertible, DeadLetterErrorHandlers.categories(Map.of())))
                .isEqualTo(ErrorCategory.CONTRACT);
        assertThat(DeadLetterErrorHandlers.categorize(
                        new ClassCastException(), DeadLetterErrorHandlers.categories(Map.of())))
                .isEqualTo(ErrorCategory.CONTRACT);
    }

    @Test
    void aFailedDeadLetterPublicationIsRethrownAfterAPause() {
        var failure = new IllegalStateException("DLT unavailable");
        var recoverer = DeadLetterErrorHandlers.pausingOnFailure(
                (record, consumer, exception) -> {
                    throw failure;
                },
                Duration.ofMillis(200));

        long start = System.nanoTime();
        assertThatIllegalStateException().isThrownBy(() -> recoverer.accept(null, null, new RuntimeException()));
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(200));
    }

    @Test
    void refusesToClassifyAnErrorAsTechnical() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> DeadLetterErrorHandlers.create(
                        mock(KafkaOperations.class),
                        "inventory-service",
                        RETRY,
                        Map.of(IllegalStateException.class, ErrorCategory.TECHNICAL)))
                .withMessageContaining("retried by default");
    }

    @Test
    void retryPropertiesRejectInconsistentSettings() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ConsumerRetryProperties(
                        Duration.ofSeconds(1), 2.0, Duration.ofMillis(500), Duration.ZERO, 8));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ConsumerRetryProperties(
                        Duration.ofSeconds(1), 2.0, Duration.ofSeconds(30), Duration.ofSeconds(1), 8));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ConsumerRetryProperties(
                        Duration.ofSeconds(1), 2.0, Duration.ofSeconds(30), Duration.ZERO, 0));
    }

    @Test
    void aDeadLetteredRecordIsCountedByTopicAndCategoryAndTheMdcIsRestored() {
        var meters = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        Map<Class<? extends Exception>, ErrorCategory> categories =
                DeadLetterErrorHandlers.categories(Map.of(ContractViolation.class, ErrorCategory.CONTRACT));
        List<String> categoryWhilePublishing = new ArrayList<>();
        var recorder = DeadLetterErrorHandlers.recorded(
                (record, consumer, ex) -> categoryWhilePublishing.add(org.slf4j.MDC.get("errorCategory")),
                "orders-service",
                categories,
                meters);

        var record = new org.apache.kafka.clients.consumer.ConsumerRecord<Object, Object>(
                "payments.denied", 0, 7L, "order-1", "{}");
        recorder.accept(record, null, new ListenerExecutionFailedException("x", new ContractViolation()));
        recorder.accept(record, null, new IllegalStateException("database down"));

        assertThat(categoryWhilePublishing).containsExactly("CONTRACT", "TECHNICAL");
        assertThat(org.slf4j.MDC.get("errorCategory")).isNull();
        assertThat(meters.get("saga.dlt.published")
                        .tag("topic", "payments.denied.orders-service.dlt")
                        .tag("category", "CONTRACT")
                        .counter()
                        .count())
                .isEqualTo(1.0);
        assertThat(meters.get("saga.dlt.published")
                        .tag("category", "TECHNICAL")
                        .counter()
                        .count())
                .isEqualTo(1.0);
    }

    @Test
    void aFailedDeadLetterPublicationIsNotCounted() {
        var meters = new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
        var recorder = DeadLetterErrorHandlers.recorded(
                (record, consumer, ex) -> {
                    throw new IllegalStateException("broker rejected the DLT write");
                },
                "orders-service",
                DeadLetterErrorHandlers.categories(Map.of()),
                meters);
        var record = new org.apache.kafka.clients.consumer.ConsumerRecord<Object, Object>(
                "payments.denied", 0, 7L, "order-1", "{}");

        assertThatIllegalStateException().isThrownBy(() -> recorder.accept(record, null, new RuntimeException()));
        assertThat(meters.find("saga.dlt.published").counter()).isNull();
    }
}
