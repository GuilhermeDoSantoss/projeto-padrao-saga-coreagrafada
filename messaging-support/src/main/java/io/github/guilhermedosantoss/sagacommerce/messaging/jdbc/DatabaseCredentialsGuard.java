package io.github.guilhermedosantoss.sagacommerce.messaging.jdbc;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;

/**
 * Refuses to start a service whose database password is missing (PEND-F1-03), before the pool opens a connection.
 *
 * <p>The services read the password from {@code ${<SERVICE>_DB_PASSWORD}} with no default, on purpose (no fallback
 * credential). But Spring Boot's binder leaves an unresolvable placeholder as literal text, so an unset variable used
 * to reach MySQL or PostgreSQL as the password {@code "${ORDERS_DB_PASSWORD}"} and surfaced only as "Access denied"
 * after the connection attempts. An empty value failed the same way. Now the service stops at once and says which
 * setting is missing, without printing any value. Credentials supplied by a connection-details bean (Testcontainers)
 * reach the pool directly and pass the same check.
 */
public final class DatabaseCredentialsGuard implements BeanPostProcessor {

    @Override
    public Object postProcessBeforeInitialization(Object bean, String beanName) throws BeansException {
        if (bean instanceof HikariDataSource dataSource) {
            String problem = problem(dataSource.getPassword());
            if (problem != null) {
                throw new IllegalStateException("Database password for " + dataSource.getJdbcUrl() + " " + problem
                        + ": set the service's <SERVICE>_DB_PASSWORD environment variable (scripts/init-env.sh"
                        + " generates it); there is no default password");
            }
        }
        return bean;
    }

    /** Why the password cannot be used, or {@code null}; never echoes the value. */
    static String problem(String password) {
        if (password == null || password.isBlank()) {
            return "is not set (empty)";
        }
        if (password.startsWith("${") && password.endsWith("}")) {
            return "is not set (" + password + " was never resolved)";
        }
        return null;
    }
}
