package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.mysql.MySQLContainer;

/** Outbox writer and relay against MySQL 8.4 (Orders and Payments). */
class MySqlOutboxRelayIT extends AbstractOutboxRelayIT {

    static final MySQLContainer MYSQL = new MySQLContainer("mysql:8.4.13");

    static {
        MYSQL.start();
    }

    private final DataSource dataSource = new DriverManagerDataSource(
            MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());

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
        return "outbox/schema-mysql.sql";
    }
}
