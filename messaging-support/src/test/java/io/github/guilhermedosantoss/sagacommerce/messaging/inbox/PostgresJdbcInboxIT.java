package io.github.guilhermedosantoss.sagacommerce.messaging.inbox;

import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxSqlDialect;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Inbox against PostgreSQL 18 (Inventory): there a key violation aborts the whole transaction. */
class PostgresJdbcInboxIT extends AbstractJdbcInboxIT {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    static {
        POSTGRES.start();
    }

    private final DataSource dataSource =
            new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());

    @Override
    protected DataSource dataSource() {
        return dataSource;
    }

    @Override
    protected OutboxSqlDialect dialect() {
        return OutboxSqlDialect.POSTGRESQL;
    }

    @Override
    protected String schemaScript() {
        return "inbox/schema-postgresql.sql";
    }
}
