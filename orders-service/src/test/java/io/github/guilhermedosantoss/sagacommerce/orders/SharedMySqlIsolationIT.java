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

    private static Connection connect(String database, String user, String password) throws SQLException {
        String url = "jdbc:mysql://%s:%d/%s?allowPublicKeyRetrieval=true&sslMode=DISABLED"
                .formatted(MYSQL.getHost(), MYSQL.getMappedPort(3306), database);
        return DriverManager.getConnection(url, user, password);
    }
}
