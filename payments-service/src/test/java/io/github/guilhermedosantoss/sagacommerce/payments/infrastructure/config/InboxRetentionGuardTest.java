package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * ADR-006: the inbox must remember a processed event longer than a dead letter can wait for a replay (14 days),
 * otherwise a replayed event is no longer recognized as a duplicate (audit of 2026-12-15, D4).
 */
class InboxRetentionGuardTest {

    @Test
    void aRetentionNotLongerThanTheDeadLetterRetentionIsRejectedAtStartup() {
        assertThatThrownBy(() -> new PaymentsProperties.Inbox(Duration.ofDays(14), Duration.ofHours(1), 500))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("14-day DLT retention");
        assertThatThrownBy(() -> new PaymentsProperties.Inbox(Duration.ofDays(1), Duration.ofHours(1), 500))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatCode(() -> new PaymentsProperties.Inbox(Duration.ofDays(30), Duration.ofHours(1), 500))
                .doesNotThrowAnyException();
    }
}
