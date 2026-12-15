package io.github.guilhermedosantoss.sagacommerce.e2e;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.MountableFile;

/**
 * The whole saga on one machine, started once per test JVM: MySQL (orders_db and payments_db with isolated
 * users, created by the same init script as Docker Compose), PostgreSQL (inventory_db owned by a non-superuser
 * role, same init script), Kafka in KRaft mode without topic auto-creation, and the three services as separate
 * JVMs with the {@code demo} profile. Each service provisions its own topics, as in the Compose stack (ADR-004).
 *
 * <p>Credentials are random per run and never written anywhere but the container and process environments.
 */
final class SagaStack {

    static final String MYSQL_IMAGE = "mysql:8.4.13";
    static final String POSTGRES_IMAGE = "postgres:18.7";
    static final String KAFKA_IMAGE = "apache/kafka:4.3.2";
    /** Trace backend of the E2E suite (Phase 6): the services export OTLP straight to it, sampling every trace. */
    static final String JAEGER_IMAGE = "jaegertracing/jaeger:2.20.0";

    static final int JAEGER_OTLP_HTTP = 4318;
    static final int JAEGER_QUERY = 16686;

    /** Every consumer group of the saga; the stack is ready when all of them own their partitions. */
    static final List<String> CONSUMER_GROUPS = List.of(
            "inventory-service.orders.created",
            "inventory-service.orders.confirmed",
            "inventory-service.payments.denied",
            "payments-service.inventory.reserved",
            "orders-service.inventory.insufficient-stock",
            "orders-service.inventory.released",
            "orders-service.payments.authorized",
            "orders-service.payments.denied");

    private static SagaStack instance;

    final Credentials orders = Credentials.random("orders_app");
    final Credentials payments = Credentials.random("payments_app");
    final Credentials inventory = Credentials.random("inventory_app");
    final MySQLContainer mysql;
    final PostgreSQLContainer postgres;
    final KafkaContainer kafka;
    final GenericContainer<?> jaeger;
    private final Map<String, ServiceProcess> services = new LinkedHashMap<>();

    private SagaStack() {
        Path root = Path.of(System.getProperty("saga.root", ".."));
        Path init = root.resolve("infrastructure/docker");
        mysql = new MySQLContainer(MYSQL_IMAGE)
                .withEnv("ORDERS_DB_USERNAME", orders.username())
                .withEnv("ORDERS_DB_PASSWORD", orders.password())
                .withEnv("PAYMENTS_DB_USERNAME", payments.username())
                .withEnv("PAYMENTS_DB_PASSWORD", payments.password())
                .withCopyFileToContainer(
                        MountableFile.forHostPath(init.resolve("mysql/init/01-create-service-databases.sh"), 0755),
                        "/docker-entrypoint-initdb.d/01-create-service-databases.sh");
        postgres = new PostgreSQLContainer(POSTGRES_IMAGE)
                .withEnv("INVENTORY_DB_USERNAME", inventory.username())
                .withEnv("INVENTORY_DB_PASSWORD", inventory.password())
                .withCopyFileToContainer(
                        MountableFile.forHostPath(init.resolve("postgres/init/01-create-inventory-database.sh"), 0755),
                        "/docker-entrypoint-initdb.d/01-create-inventory-database.sh");
        kafka = new KafkaContainer(KAFKA_IMAGE).withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");
        jaeger = new GenericContainer<>(JAEGER_IMAGE)
                .withExposedPorts(JAEGER_OTLP_HTTP, JAEGER_QUERY)
                .waitingFor(Wait.forHttp("/").forPort(JAEGER_QUERY));
    }

    /** Starts the stack on first use; later calls return the running stack. */
    static synchronized SagaStack get() {
        if (instance == null) {
            SagaStack stack = new SagaStack();
            stack.start();
            instance = stack;
        }
        return instance;
    }

    private void start() {
        mysql.start();
        postgres.start();
        kafka.start();
        jaeger.start();
        Path logs = Path.of("target", "e2e-logs");
        // Same policies as production, shorter numbers: a technical consumer error reaches the DLT after 4
        // deliveries (~1.4s of backoff) instead of 8 (~91s), and a query on a frozen database fails after 5s, so a
        // prolonged-outage scenario fits in a test run. The 91s production budget is asserted by unit tests.
        Map<String, String> common = Map.ofEntries(
                Map.entry("SAGA_ORDERS_RECONCILIATION_STALLED_AFTER", "10s"),
                Map.entry("SAGA_ORDERS_RECONCILIATION_INTERVAL", "2s"),
                Map.entry("SPRING_PROFILES_ACTIVE", "demo"),
                Map.entry("KAFKA_BOOTSTRAP_SERVERS", kafka.getBootstrapServers()),
                Map.entry("SAGA_MESSAGING_CONSUMER_RETRY_INITIAL_INTERVAL", "200ms"),
                Map.entry("SAGA_MESSAGING_CONSUMER_RETRY_MAX_INTERVAL", "1s"),
                Map.entry("SAGA_MESSAGING_CONSUMER_RETRY_JITTER", "0ms"),
                Map.entry("SAGA_MESSAGING_CONSUMER_RETRY_MAX_DELIVERIES", "4"),
                Map.entry("ORDERS_DB_SOCKET_TIMEOUT_MS", "5000"),
                Map.entry("PAYMENTS_DB_SOCKET_TIMEOUT_MS", "5000"),
                Map.entry("INVENTORY_DB_SOCKET_TIMEOUT_SECONDS", "5"),
                // A frozen database must turn into a bounded 503. Not ..._HIKARI_CONNECTION_TIMEOUT: relaxed binding
                // also reads it as "connection.timeout" and calls HikariDataSource.getConnection() to bind it, which
                // starts the pool before it is configured.
                Map.entry("SPRING_DATASOURCE_HIKARI_VALIDATION_TIMEOUT", "1000"),
                // Observability (Phase 6): every trace sampled and exported to Jaeger with a short batch delay, so a
                // test can read the trace a few seconds after the saga ends. Logs are not exported (no Loki here).
                Map.entry("MANAGEMENT_TRACING_SAMPLING_PROBABILITY", "1.0"),
                Map.entry(
                        "MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT",
                        "http://" + jaeger.getHost() + ":" + jaeger.getMappedPort(JAEGER_OTLP_HTTP) + "/v1/traces"),
                Map.entry("MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_SCHEDULE_DELAY", "500ms"));
        services.put(
                "orders-service", newService("orders-service", "ORDERS", mysqlUrl("orders_db"), orders, common, logs));
        services.put(
                "inventory-service",
                newService("inventory-service", "INVENTORY", postgresUrl(), inventory, common, logs));
        services.put(
                "payments-service",
                newService("payments-service", "PAYMENTS", mysqlUrl("payments_db"), payments, common, logs));
        Runtime.getRuntime().addShutdownHook(new Thread(this::stopServices));
        try {
            services.values().forEach(ServiceProcess::start);
            awaitConsumersAssigned(Duration.ofSeconds(120));
        } catch (RuntimeException startupFailure) {
            // leave nothing running behind a failed start (the containers are removed by Testcontainers' Ryuk)
            stopServices();
            jaeger.stop();
            kafka.stop();
            postgres.stop();
            mysql.stop();
            throw startupFailure;
        }
    }

    private void stopServices() {
        services.values().forEach(ServiceProcess::stop);
    }

    ServiceProcess service(String name) {
        return services.get(name);
    }

    /** Freezes a container (docker pause): its port still accepts connections, but nothing answers. */
    void pause(org.testcontainers.containers.GenericContainer<?> container) {
        container
                .getDockerClient()
                .pauseContainerCmd(container.getContainerId())
                .exec();
    }

    void unpause(org.testcontainers.containers.GenericContainer<?> container) {
        container
                .getDockerClient()
                .unpauseContainerCmd(container.getContainerId())
                .exec();
    }

    /** Base URL of Jaeger's query API (traces by id). */
    String jaegerQueryUrl() {
        return "http://" + jaeger.getHost() + ":" + jaeger.getMappedPort(JAEGER_QUERY);
    }

    String mysqlUrl(String database) {
        return "jdbc:mysql://" + mysql.getHost() + ":" + mysql.getMappedPort(3306) + "/" + database;
    }

    String postgresUrl() {
        return "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/inventory_db";
    }

    /**
     * Waits until every saga consumer group is stable with partitions assigned: an event published before that
     * would still be consumed (offsets start at the earliest record), but a test would wait for the rebalance.
     */
    void awaitConsumersAssigned(Duration timeout) {
        try (Admin admin =
                Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers()))) {
            long deadline = System.nanoTime() + timeout.toNanos();
            Map<String, ConsumerGroupDescription> groups = Map.of();
            while (System.nanoTime() < deadline) {
                groups = admin.describeConsumerGroups(CONSUMER_GROUPS).all().get(10, TimeUnit.SECONDS);
                boolean assigned = groups.values().stream()
                        .allMatch(group -> !group.members().isEmpty()
                                && group.members().stream().allMatch(member -> !member.assignment()
                                        .topicPartitions()
                                        .isEmpty()));
                if (assigned) {
                    return;
                }
                Thread.sleep(500);
            }
            throw new IllegalStateException("consumer groups not assigned after " + timeout + ": " + groups);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        } catch (Exception ex) {
            throw new IllegalStateException("cannot describe the saga consumer groups", ex);
        }
    }

    private static ServiceProcess newService(
            String name, String prefix, String url, Credentials credentials, Map<String, String> common, Path logs) {
        Map<String, String> env = new HashMap<>(common);
        env.put(prefix + "_SERVICE_PORT", Integer.toString(freePort()));
        env.put(prefix + "_MANAGEMENT_PORT", Integer.toString(freePort()));
        env.put(prefix + "_DB_URL", url);
        env.put(prefix + "_DB_USERNAME", credentials.username());
        env.put(prefix + "_DB_PASSWORD", credentials.password());
        return new ServiceProcess(
                name,
                Integer.parseInt(env.get(prefix + "_SERVICE_PORT")),
                Integer.parseInt(env.get(prefix + "_MANAGEMENT_PORT")),
                env,
                logs.resolve(name + ".log"));
    }

    /** One more JVM of an already running service: same database, Kafka and consumer groups, its own port and log. */
    ServiceProcess anotherInstance(String name) {
        return services.get(name).anotherInstance(freePort(), freePort());
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** Database user of one service; the password is random per run. */
    record Credentials(String username, String password) {

        static Credentials random(String username) {
            return new Credentials(
                    username, "e2e-" + UUID.randomUUID().toString().replace("-", ""));
        }
    }
}
