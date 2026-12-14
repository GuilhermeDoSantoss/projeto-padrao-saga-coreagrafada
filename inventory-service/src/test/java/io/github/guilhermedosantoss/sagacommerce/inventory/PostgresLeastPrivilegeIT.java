package io.github.guilhermedosantoss.sagacommerce.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * Validates the real init script used by Docker Compose: inventory_db is owned by a non-superuser
 * role, and other roles cannot connect to it (ADR-015).
 */
@Testcontainers
class PostgresLeastPrivilegeIT {

    private static final Path INIT_SCRIPT =
            Path.of("..", "infrastructure", "docker", "postgres", "init", "01-create-inventory-database.sh");

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE)
            .withEnv("INVENTORY_DB_USERNAME", "inventory_app")
            .withEnv("INVENTORY_DB_PASSWORD", "inventory-test-pass")
            .withCopyFileToContainer(
                    MountableFile.forHostPath(INIT_SCRIPT, 0755),
                    "/docker-entrypoint-initdb.d/01-create-inventory-database.sh");

    @Test
    void serviceRoleOwnsItsDatabaseAndCanCreateTables() throws SQLException {
        try (Connection connection = connect("inventory_db", "inventory_app", "inventory-test-pass");
                Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE privilege_probe (id integer PRIMARY KEY)");
            try (ResultSet owner = statement.executeQuery(
                    "SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = 'inventory_db'")) {
                owner.next();
                assertThat(owner.getString(1)).isEqualTo("inventory_app");
            }
        }
    }

    @Test
    void serviceRoleIsNotASuperuserNorCanCreateRolesOrDatabases() throws SQLException {
        try (Connection connection = connect("inventory_db", "inventory_app", "inventory-test-pass");
                Statement statement = connection.createStatement();
                ResultSet role = statement.executeQuery(
                        "SELECT rolsuper, rolcreatedb, rolcreaterole FROM pg_roles WHERE rolname = current_user")) {
            role.next();
            assertThat(role.getBoolean("rolsuper")).isFalse();
            assertThat(role.getBoolean("rolcreatedb")).isFalse();
            assertThat(role.getBoolean("rolcreaterole")).isFalse();
        }
    }

    @Test
    void otherRolesCannotConnectToInventoryDatabase() throws SQLException {
        try (Connection admin = connect("postgres", POSTGRES.getUsername(), POSTGRES.getPassword());
                Statement statement = admin.createStatement()) {
            statement.execute("CREATE ROLE intruder LOGIN PASSWORD 'intruder-pass'");
        }

        assertThatThrownBy(() ->
                        connect("inventory_db", "intruder", "intruder-pass").close())
                .isInstanceOf(SQLException.class)
                .hasMessageContaining("permission denied");
    }

    private static Connection connect(String database, String user, String password) throws SQLException {
        String url = "jdbc:postgresql://%s:%d/%s".formatted(POSTGRES.getHost(), POSTGRES.getMappedPort(5432), database);
        return DriverManager.getConnection(url, user, password);
    }
}
