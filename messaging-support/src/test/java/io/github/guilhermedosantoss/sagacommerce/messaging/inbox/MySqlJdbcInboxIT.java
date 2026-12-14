package io.github.guilhermedosantoss.sagacommerce.messaging.inbox;

import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxSqlDialect;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mysql.MySQLContainer;

/** Inbox against MySQL 8.4 (Orders and Payments, Phase 4). */
class MySqlJdbcInboxIT extends AbstractJdbcInboxIT {

    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4.13");

    static {
        MYSQL.start();
    }

    private final DataSource dataSource =
            new DriverManagerDataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());

    @Override
    protected DataSource dataSource() {
        return dataSource;
    }

    @Override
    protected OutboxSqlDialect dialect() {
        return OutboxSqlDialect.MYSQL;
    }

    @Override
    protected String schemaScript() {
        return "inbox/schema-mysql.sql";
    }
}
