package io.github.guilhermedosantoss.sagacommerce.messaging.kafka.consumer;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Headers;
import org.apache.kafka.common.header.internals.RecordHeaders;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.ConsumerAwareRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ExceptionClassifier;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * Builds the consumer error handler of blueprint §15 for one service.
 *
 * <ul>
 *   <li>{@link ErrorCategory#TECHNICAL} errors (everything not classified otherwise) are retried in place
 *       with exponential backoff, keeping the order of the partition, and then dead-lettered.
 *   <li>Classified {@link ErrorCategory#CONTRACT} and {@link ErrorCategory#SEMANTIC} errors are dead-lettered
 *       on the first failure.
 *   <li>The dead-letter topic is {@code <topic>.<service>.dlt} (event-catalog §3). The record keeps its key,
 *       value and headers; Spring Kafka adds the origin headers and this handler adds
 *       {@value #ERROR_CATEGORY_HEADER}.
 *   <li>If publishing to the DLT fails, the recoverer throws, the offset is not committed and the record is
 *       delivered again (§15.2): a record is never dropped silently.
 *   <li>Each dead-lettered record is logged with {@code errorCategory} in the MDC and counted in {@code
 *       saga.dlt.published{topic,category}} (ADR-010), where {@code topic} is the dead-letter topic.
 * </ul>
 */
public final class DeadLetterErrorHandlers {

    /** Header carrying the {@link ErrorCategory} of a dead-lettered record. */
    public static final String ERROR_CATEGORY_HEADER = "x-error-category";

    /** MDC key of the error category while a record is dead-lettered. */
    public static final String ERROR_CATEGORY_MDC = "errorCategory";

    private static final Logger log = LoggerFactory.getLogger(DeadLetterErrorHandlers.class);
    private static final Pattern NAME = Pattern.compile("[a-z0-9]+(?:[.-][a-z0-9]+)*");

    private DeadLetterErrorHandlers() {}

    /** Dead-letter topic of the subscription of {@code serviceName} to {@code sourceTopic}. */
    public static String deadLetterTopic(String sourceTopic, String serviceName) {
        requireName(sourceTopic, "sourceTopic");
        requireName(serviceName, "serviceName");
        return sourceTopic + "." + serviceName + ".dlt";
    }

    /**
     * @param template producer used to publish dead letters (String key and value)
     * @param serviceName {@code spring.application.name} of the consuming service
     * @param retry backoff of technical errors
     * @param classified exceptions that must not be retried, with their category; causes are inspected too
     */
    public static DefaultErrorHandler create(
            KafkaOperations<?, ?> template,
            String serviceName,
            ConsumerRetryProperties retry,
            Map<Class<? extends Exception>, ErrorCategory> classified) {
        return create(template, serviceName, retry, classified, null);
    }

    /**
     * As {@link #create(KafkaOperations, String, ConsumerRetryProperties, Map)}, counting dead letters in {@code
     * meters} when it is not {@code null}.
     */
    public static DefaultErrorHandler create(
            KafkaOperations<?, ?> template,
            String serviceName,
            ConsumerRetryProperties retry,
            Map<Class<? extends Exception>, ErrorCategory> classified,
            MeterRegistry meters) {
        Objects.requireNonNull(template, "template");
        Objects.requireNonNull(retry, "retry");
        requireName(serviceName, "serviceName");
        Map<Class<? extends Exception>, ErrorCategory> categories = categories(classified);
        categories.forEach((type, category) -> {
            if (category == ErrorCategory.TECHNICAL) {
                throw new IllegalArgumentException(type.getName() + " is retried by default: do not classify it");
            }
        });

        var recoverer = new DeadLetterPublishingRecoverer(
                template,
                (ConsumerRecord<?, ?> record, Exception ex) ->
                        new TopicPartition(deadLetterTopic(record.topic(), serviceName), -1));
        recoverer.setFailIfSendResultIsError(true);
        recoverer.setHeadersFunction((record, ex) -> categoryHeader(categorize(ex, categories)));

        var handler = new DefaultErrorHandler(
                recorded(pausingOnFailure(recoverer, retry.maxInterval()), serviceName, categories, meters),
                backOff(retry));
        @SuppressWarnings("unchecked")
        Class<? extends Exception>[] notRetryable = categories.keySet().toArray(new Class[0]);
        handler.addNotRetryableExceptions(notRetryable);
        // the loser of a concurrent insert: the retry finds the winner's row (more specific than the integrity rule)
        handler.addRetryableExceptions(DuplicateKeyException.class);
        return handler;
    }

    /**
     * A failed dead-letter publication is rethrown (the offset stays uncommitted and the record comes back), but
     * only after a pause: a classified error skips the backoff, so without it a broker that rejects the DLT write
     * at once would make the consumer spin, opening a database transaction on every turn.
     */
    static ConsumerAwareRecordRecoverer pausingOnFailure(ConsumerAwareRecordRecoverer recoverer, Duration pause) {
        return (record, consumer, exception) -> {
            try {
                recoverer.accept(record, consumer, exception);
            } catch (RuntimeException failure) {
                try {
                    Thread.sleep(pause.toMillis());
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                throw failure;
            }
        };
    }

    /** Logs and counts each record once it has been published to its dead-letter topic. */
    static ConsumerAwareRecordRecoverer recorded(
            ConsumerAwareRecordRecoverer recoverer,
            String serviceName,
            Map<Class<? extends Exception>, ErrorCategory> categories,
            MeterRegistry meters) {
        return (record, consumer, exception) -> {
            ErrorCategory category = categorize(exception, categories);
            String deadLetterTopic = deadLetterTopic(record.topic(), serviceName);
            try (MDC.MDCCloseable ignored = MDC.putCloseable(ERROR_CATEGORY_MDC, category.name())) {
                recoverer.accept(record, consumer, exception);
                log.error(
                        "Record {}-{}@{} dead-lettered to {} ({}): {}",
                        record.topic(),
                        record.partition(),
                        record.offset(),
                        deadLetterTopic,
                        category,
                        exception.toString());
            }
            if (meters != null) {
                Counter.builder("saga.dlt.published")
                        .description("Records this service published to its dead-letter topics")
                        .tag("topic", deadLetterTopic)
                        .tag("category", category.name())
                        .register(meters)
                        .increment();
            }
        };
    }

    /** {@code maxDeliveries} counts the first delivery, so the backoff allows {@code maxDeliveries - 1} retries. */
    static ExponentialBackOff backOff(ConsumerRetryProperties retry) {
        var backOff = new ExponentialBackOff(retry.initialInterval().toMillis(), retry.multiplier());
        backOff.setMaxInterval(retry.maxInterval().toMillis());
        backOff.setJitter(retry.jitter().toMillis());
        backOff.setMaxAttempts(retry.maxDeliveries() - 1L);
        return backOff;
    }

    /**
     * First classified type found in the cause chain; anything else is technical. A {@link DuplicateKeyException}
     * stays technical even though it is a {@link DataIntegrityViolationException}: it is a concurrent insert that
     * the retry resolves, not a deterministic violation.
     */
    static ErrorCategory categorize(Throwable failure, Map<Class<? extends Exception>, ErrorCategory> categories) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof DuplicateKeyException) {
                return ErrorCategory.TECHNICAL;
            }
            for (Map.Entry<Class<? extends Exception>, ErrorCategory> entry : categories.entrySet()) {
                if (entry.getKey().isInstance(current)) {
                    return entry.getValue();
                }
            }
            if (current.getCause() == current) {
                break;
            }
        }
        return ErrorCategory.TECHNICAL;
    }

    static Map<Class<? extends Exception>, ErrorCategory> categories(
            Map<Class<? extends Exception>, ErrorCategory> classified) {
        Map<Class<? extends Exception>, ErrorCategory> categories = new LinkedHashMap<>(classified);
        // Spring Kafka never retries its default fatal exceptions either (deserialization, conversion,
        // ClassCastException,
        // ...): the record cannot reach the listener in a usable form, so the DLT header says CONTRACT, not TECHNICAL
        for (Class<? extends Throwable> type : ExceptionClassifier.defaultFatalExceptionsList()) {
            if (Exception.class.isAssignableFrom(type)) {
                categories.putIfAbsent(type.asSubclass(Exception.class), ErrorCategory.CONTRACT);
            }
        }
        // a CHECK, NOT NULL or foreign key violation is deterministic: retrying only blocks the partition, and the
        // record must not be offered for replay as TECHNICAL (review finding L3; sql-error-codes.xml maps MySQL 3819)
        categories.putIfAbsent(DataIntegrityViolationException.class, ErrorCategory.SEMANTIC);
        return Collections.unmodifiableMap(categories); // iteration order = classification precedence
    }

    private static Headers categoryHeader(ErrorCategory category) {
        Headers headers = new RecordHeaders();
        headers.add(ERROR_CATEGORY_HEADER, category.name().getBytes(StandardCharsets.UTF_8));
        return headers;
    }

    private static void requireName(String value, String name) {
        if (value == null || !NAME.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " must be a lowercase topic-style name: " + value);
        }
    }
}
