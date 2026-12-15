package io.github.guilhermedosantoss.sagacommerce.orders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Validates decision D3 with the real init script used by Docker Compose: one MySQL instance,
 * two databases, and users that cannot reach each other's database.
 */
@Testcontainers
class SharedMySqlIsolationIT {

    private static final Path INIT_SCRIPT =
            Path.of("..", "infrastructure", "docker", "mysql", "init", "01-create-service-databases.sh");

    @Container
    static final MySQLContainer MYSQL = new MySQLContainer(TestcontainersConfiguration.MYSQL_IMAGE)
            .withEnv("ORDERS_DB_USERNAME", "orders_app")
            .withEnv("ORDERS_DB_PASSWORD", "orders-test-pass")
            .withEnv("PAYMENTS_DB_USERNAME", "payments_app")
            .withEnv("PAYMENTS_DB_PASSWORD", "payments-test-pass")
            .withCopyFileToContainer(
                    MountableFile.forHostPath(INIT_SCRIPT, 0755),
                    "/docker-entrypoint-initdb.d/01-create-service-databases.sh");

    @Test
    void eachServiceUserCanCreateTablesInItsOwnDatabase() throws SQLException {
        try (Connection orders = connect("orders_db", "orders_app", "orders-test-pass");
                Statement statement = orders.createStatement()) {
            statement.execute("CREATE TABLE isolation_probe (id INT PRIMARY KEY)");
        }
        try (Connection payments = connect("payments_db", "payments_app", "payments-test-pass");
                Statement statement = payments.createStatement()) {
            statement.execute("CREATE TABLE isolation_probe (id INT PRIMARY KEY)");
        }
    }

    @Test
    void ordersUserCannotAccessPaymentsDatabase() {
        assertThatThrownBy(() ->
                        connect("payments_db", "orders_app", "orders-test-pass").close())
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("Access denied");
    }

    @Test
    void paymentsUserCannotAccessOrdersDatabase() {
        assertThatThrownBy(() -> connect("orders_db", "payments_app", "payments-test-pass")
                        .close())
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("Access denied");
    }

    @Test
    void serviceUsersCannotSeeTheOtherDatabaseInTheCatalog() throws SQLException {
        try (Connection orders = connect("orders_db", "orders_app", "orders-test-pass");
                Statement statement = orders.createStatement();
                var result = statement.executeQuery("SHOW DATABASES LIKE 'payments_db'")) {
            assertThat(result.next()).isFalse();
        }
    }

    /**
     * A-F8: in a MySQL grant, {@code _} is a wildcard; {@code orders_db.*} also matched {@code orders1db}, so the
     * service user could create and own databases outside its schema.
     */
    @Test
    void theGrantCoversOnlyTheServiceDatabaseNotNamesMatchingItsWildcard() throws SQLException {
        try (Connection orders = connect("orders_db", "orders_app", "orders-test-pass");
                Statement statement = orders.createStatement()) {
            assertThatThrownBy(() -> statement.execute("CREATE DATABASE orders1db"))
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("denied");
            StringBuilder grants = new StringBuilder();
            try (var result = statement.executeQuery("SHOW GRANTS")) {
                while (result.next()) {
                    grants.append(result.getString(1)).append('\n');
                }
            }
            assertThat(grants.toString())
                    .contains("`orders\\_db`.*")
                    .doesNotContain("ALL PRIVILEGES")
                    .doesNotContain("WITH GRANT OPTION");
        }
    }

    @Test
    void theExplicitPrivilegesAreEnoughForMigrationsAndTheApplication() throws SQLException {
        try (Connection payments = connect("payments_db", "payments_app", "payments-test-pass");
                Statement statement = payments.createStatement()) {
            statement.execute("CREATE TABLE parent_probe (id INT PRIMARY KEY)");
            statement.execute("CREATE TABLE child_probe (id INT PRIMARY KEY, parent_id INT NOT NULL,"
                    + " CONSTRAINT fk_probe FOREIGN KEY (parent_id) REFERENCES parent_probe (id))");
            statement.execute("CREATE INDEX ix_probe ON child_probe (parent_id)");
            statement.execute("ALTER TABLE child_probe ADD COLUMN note VARCHAR(20) NULL");
            statement.execute("INSERT INTO parent_probe VALUES (1)");
            statement.execute("INSERT INTO child_probe (id, parent_id) VALUES (1, 1)");
            statement.execute("UPDATE child_probe SET note = 'x' WHERE id = 1");
            try (var locked = statement.executeQuery("SELECT id FROM child_probe FOR UPDATE SKIP LOCKED")) {
                assertThat(locked.next()).isTrue();
            }
            statement.execute("DELETE FROM child_probe");
            statement.execute("DROP TABLE child_probe");
            statement.execute("DROP TABLE parent_probe");
        }
    }

    private static Connection connect(String database, String user, String password) throws SQLException {
        String url = "jdbc:mysql://%s:%d/%s?allowPublicKeyRetrieval=true&sslMode=DISABLED"
                .formatted(MYSQL.getHost(), MYSQL.getMappedPort(3306), database);
        return DriverManager.getConnection(url, user, password);
    }
}
