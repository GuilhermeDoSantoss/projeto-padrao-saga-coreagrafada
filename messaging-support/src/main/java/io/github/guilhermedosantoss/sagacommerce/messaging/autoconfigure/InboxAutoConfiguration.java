package io.github.guilhermedosantoss.sagacommerce.messaging.autoconfigure;

import io.github.guilhermedosantoss.sagacommerce.messaging.inbox.JdbcInbox;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxSqlDialect;
import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

/** Transactional inbox (ADR-006) for every service that has the outbox, i.e. a {@link JdbcTemplate}. */
@AutoConfiguration(after = OutboxAutoConfiguration.class)
@ConditionalOnBean({JdbcTemplate.class, OutboxSqlDialect.class})
public class InboxAutoConfiguration {

    @Bean
    JdbcInbox jdbcInbox(JdbcTemplate jdbcTemplate, OutboxSqlDialect dialect, ObjectProvider<Clock> clock) {
        return new JdbcInbox(jdbcTemplate, dialect, clock.getIfAvailable(Clock::systemUTC));
    }
}
