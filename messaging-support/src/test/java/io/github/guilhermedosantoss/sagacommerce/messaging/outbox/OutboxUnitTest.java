package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;

import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.PublishFailureClassifier.Kind;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import org.apache.kafka.common.errors.NetworkException;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.errors.SaslAuthenticationException;
import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.errors.TopicAuthorizationException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.apache.kafka.common.errors.UnsupportedVersionException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaProducerException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class OutboxUnitTest {

    private final PublishFailureClassifier classifier = new PublishFailureClassifier();

    @Test
    void brokerUnavailabilityIsRetriableEvenWhenWrapped() {
        var wrapped = new ExecutionException(new KafkaProducerException(
                null,
                "send failed",
                new TimeoutException("Topic orders.created not present in metadata after 10000 ms")));

        assertThat(classifier.classify(wrapped)).isEqualTo(Kind.RETRIABLE);
        assertThat(classifier.classify(new NetworkException("disconnected"))).isEqualTo(Kind.RETRIABLE);
        assertThat(classifier.classify(new UnknownTopicOrPartitionException("not yet provisioned")))
                .isEqualTo(Kind.RETRIABLE);
        assertThat(classifier.classify(new java.util.concurrent.TimeoutException()))
                .isEqualTo(Kind.RETRIABLE);
    }

    @Test
    void recordLevelProblemsAreNotRetriable() {
        assertThat(classifier.classify(new ExecutionException(new RecordTooLargeException("too large"))))
                .isEqualTo(Kind.NON_RETRIABLE);
    }

    /** Cluster or credential problems affect every record: parking them would park the whole backlog. */
    @Test
    void environmentProblemsAreRetriedNotParked() {
        assertThat(classifier.classify(new TopicAuthorizationException("denied")))
                .isEqualTo(Kind.RETRIABLE);
        assertThat(classifier.classify(new SaslAuthenticationException("rotated")))
                .isEqualTo(Kind.RETRIABLE);
        assertThat(classifier.classify(new UnsupportedVersionException("old broker")))
                .isEqualTo(Kind.RETRIABLE);
        assertThat(classifier.classify(new InterruptedException("shutdown"))).isEqualTo(Kind.RETRIABLE);
    }

    @Test
    void unknownFailuresAreUnclassified() {
        assertThat(classifier.classify(new IllegalStateException("boom"))).isEqualTo(Kind.UNCLASSIFIED);
    }

    @Test
    void relaySettingsRejectALeaseShorterThanTheSendTimeout() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> settings(Duration.ofSeconds(30), Duration.ofSeconds(30)))
                .withMessageContaining("lease-duration");
        assertThat(settings(Duration.ofSeconds(60), Duration.ofSeconds(30)).leaseDuration())
                .hasSeconds(60);
    }

    @Test
    void dialectIsDetectedFromTheProductName() {
        assertThat(OutboxSqlDialect.fromProductName("MySQL")).isEqualTo(OutboxSqlDialect.MYSQL);
        assertThat(OutboxSqlDialect.fromProductName("PostgreSQL")).isEqualTo(OutboxSqlDialect.POSTGRESQL);
        assertThatIllegalStateException().isThrownBy(() -> OutboxSqlDialect.fromProductName("H2"));
        assertThat((byte[]) OutboxSqlDialect.MYSQL.bindUuid(UUID.randomUUID())).hasSize(16);
    }

    @Test
    void retryDelayFollowsTheCappedBackoffPlusBoundedJitter() {
        OutboxRelay relay = new OutboxRelay(
                mock(JdbcTemplate.class),
                mock(TransactionTemplate.class),
                OutboxSqlDialect.MYSQL,
                mock(KafkaTemplate.class),
                Clock.systemUTC(),
                settings(Duration.ofSeconds(60), Duration.ofSeconds(30)),
                "test",
                classifier);

        for (int i = 0; i < 100; i++) {
            assertThat(relay.retryDelay(1)).isBetween(Duration.ofSeconds(1), Duration.ofMillis(1200));
            // blueprint §12.1: min(backoff + jitter, 60s)
            assertThat(relay.retryDelay(5)).isBetween(Duration.ofSeconds(16), Duration.ofMillis(19_200));
            assertThat(relay.retryDelay(30)).isEqualTo(Duration.ofSeconds(60));
        }
    }

    private static OutboxProperties.Relay settings(Duration lease, Duration sendTimeout) {
        return new OutboxProperties.Relay(
                true,
                Duration.ofMillis(500),
                50,
                lease,
                sendTimeout,
                Duration.ofSeconds(1),
                Duration.ofSeconds(60),
                0.2,
                10,
                null);
    }
}
