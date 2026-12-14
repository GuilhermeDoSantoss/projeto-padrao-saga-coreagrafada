package io.github.guilhermedosantoss.sagacommerce.messaging.outbox;

import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Outbox writer and relay against PostgreSQL 18 (Inventory). */
class PostgresOutboxRelayIT extends AbstractOutboxRelayIT {

    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.7");

    static {
        POSTGRES.start();
    }

    private final DataSource dataSource = new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());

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
        return "outbox/schema-postgresql.sql";
    }
}
