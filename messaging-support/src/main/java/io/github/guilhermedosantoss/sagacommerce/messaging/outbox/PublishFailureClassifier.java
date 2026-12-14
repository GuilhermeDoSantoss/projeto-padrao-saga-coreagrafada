package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import java.util.HashSet;
import java.util.Set;
import org.apache.kafka.common.errors.AuthenticationException;
import org.apache.kafka.common.errors.AuthorizationException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.RetriableException;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.errors.UnsupportedVersionException;

/**
 * Classifies a failed publication (ADR-005 / ADR-014).
 *
 * <ul>
 *   <li>{@link Kind#RETRIABLE}: the environment, not the record, is the problem: broker unavailable,
 *       timeouts, leader changes, unknown topic (it may still be provisioned), credentials or ACLs being
 *       rotated (authentication/authorization), an incompatible broker version, or the relay being
 *       interrupted on shutdown. These affect every record alike, so parking them would park the whole
 *       backlog; they are retried forever with capped backoff and resume by themselves once fixed.
 *   <li>{@link Kind#NON_RETRIABLE}: the record itself can never be published (too large, not
 *       serializable, invalid topic name). Parked immediately.
 *   <li>{@link Kind#UNCLASSIFIED}: anything else; retried a bounded number of times, then parked.
 * </ul>
 */
public final class PublishFailureClassifier {

    /** Failure category. */
    public enum Kind {
        RETRIABLE,
        NON_RETRIABLE,
        UNCLASSIFIED
    }

    /** Walks the cause chain (futures and Spring wrap the Kafka exception). */
    public Kind classify(Throwable failure) {
        Set<Throwable> seen = new HashSet<>();
        for (Throwable current = failure; current != null && seen.add(current); current = current.getCause()) {
            if (current instanceof RecordTooLargeException
                    || current instanceof SerializationException
                    || current instanceof InvalidTopicException) {
                return Kind.NON_RETRIABLE;
            }
            if (current instanceof RetriableException
                    || current instanceof AuthenticationException
                    || current instanceof AuthorizationException
                    || current instanceof UnsupportedVersionException
                    || current instanceof InterruptedException
                    || current instanceof java.util.concurrent.TimeoutException) {
                return Kind.RETRIABLE;
            }
        }
        return Kind.UNCLASSIFIED;
    }
}
