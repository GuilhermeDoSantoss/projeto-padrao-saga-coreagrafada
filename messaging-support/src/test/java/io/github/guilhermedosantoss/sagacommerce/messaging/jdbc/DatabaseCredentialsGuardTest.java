package io.github.guilhermedosantoss.sagacommerce.messaging.jdbc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.zaxxer.hikari.HikariDataSource;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/** PEND-F1-03: no service starts with a missing database password, and the value is never printed. */
class DatabaseCredentialsGuardTest {

    private final DatabaseCredentialsGuard guard = new DatabaseCredentialsGuard();

    /** The root cause: Spring Boot's binder keeps an unresolvable placeholder as the literal password. */
    @Test
    void anUnsetVariableReachesThePoolAsTheLiteralPlaceholder() {
        StandardEnvironment environment = new StandardEnvironment();
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "application", Map.of("spring.datasource.password", "${SAGA_TEST_UNSET_DB_PASSWORD_7F3A}")));
        Binder binder = new Binder(
                ConfigurationPropertySources.get(environment), new PropertySourcesPlaceholdersResolver(environment));

        assertThat(binder.bind("spring.datasource.password", String.class).get())
                .isEqualTo("${SAGA_TEST_UNSET_DB_PASSWORD_7F3A}");
    }

    @Test
    void anUnresolvedPlaceholderStopsTheServiceAndNamesTheSetting() {
        HikariDataSource pool = pool("${ORDERS_DB_PASSWORD}");

        assertThatThrownBy(() -> guard.postProcessBeforeInitialization(pool, "dataSource"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("${ORDERS_DB_PASSWORD} was never resolved")
                .hasMessageContaining("_DB_PASSWORD environment variable");
    }

    @Test
    void anEmptyPasswordStopsTheService() {
        assertThatThrownBy(() -> guard.postProcessBeforeInitialization(pool(""), "dataSource"))
                .hasMessageContaining("is not set (empty)");
        assertThatThrownBy(() -> guard.postProcessBeforeInitialization(pool(null), "dataSource"))
                .hasMessageContaining("is not set (empty)");
    }

    @Test
    void aRealPasswordPassesAndIsNeverPrinted() {
        HikariDataSource pool = pool("s3cr3t-value");

        assertThat(guard.postProcessBeforeInitialization(pool, "dataSource")).isSameAs(pool);
        assertThat(DatabaseCredentialsGuard.problem("s3cr3t-value")).isNull();
    }

    @Test
    void otherBeansAreUntouched() {
        Object other = new Object();

        assertThat(guard.postProcessBeforeInitialization(other, "other")).isSameAs(other);
    }

    private static HikariDataSource pool(String password) {
        HikariDataSource pool = new HikariDataSource();
        pool.setJdbcUrl("jdbc:mysql://localhost:3306/orders_db");
        pool.setPassword(password);
        return pool;
    }
}
