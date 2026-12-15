package io.github.guilhermedosantoss.sagacommerce.e2e;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * One service running from its executable jar in its own JVM, exactly as {@code scripts/start-services.sh}
 * starts it. Output goes to {@code target/e2e-logs/<service>.log}, kept as evidence.
 */
final class ServiceProcess {

    private static final HttpClient HTTP =
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private final String name;
    private final int port;
    private final int managementPort;
    private final Map<String, String> environment;
    private final Path log;
    private Process process;
    private boolean logStarted;

    /**
     * @param managementPort actuator port (health, prometheus); the API port serves no actuator endpoint
     * @param log file that receives the JVM's output (a restart appends to it)
     */
    ServiceProcess(String name, int port, int managementPort, Map<String, String> environment, Path log) {
        this.name = name;
        this.port = port;
        this.managementPort = managementPort;
        this.environment = Map.copyOf(environment);
        this.log = log;
    }

    /** A second JVM of this service on {@code newPort} and {@code newManagementPort}, logging next to the first one. */
    ServiceProcess anotherInstance(int newPort, int newManagementPort) {
        Map<String, String> env = new java.util.HashMap<>(environment);
        env.replaceAll((key, value) -> key.endsWith("_SERVICE_PORT")
                ? Integer.toString(newPort)
                : key.endsWith("_MANAGEMENT_PORT") ? Integer.toString(newManagementPort) : value);
        Path secondLog = log.resolveSibling(name + "-" + newPort + ".log");
        return new ServiceProcess(name, newPort, newManagementPort, env, secondLog);
    }

    String name() {
        return name;
    }

    /** File that receives this JVM's console output (structured JSON logs). */
    Path log() {
        return log;
    }

    URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    /** Actuator URI (health, prometheus) on the management port (PEND-F6-03). */
    URI managementUri(String path) {
        return URI.create("http://localhost:" + managementPort + path);
    }

    /** Starts the JVM and waits until the readiness probe answers 200. */
    void start() {
        Path jar = executableJar(name);
        ProcessBuilder builder = new ProcessBuilder(
                        List.of(javaExecutable(), "-Xmx256m", "-XX:+UseSerialGC", "-jar", jar.toString()))
                .redirectErrorStream(true)
                // a fresh log per test run; a restart inside the run appends, so the log shows both lives
                .redirectOutput(
                        logStarted
                                ? ProcessBuilder.Redirect.appendTo(log.toFile())
                                : ProcessBuilder.Redirect.to(log.toFile()));
        logStarted = true;
        builder.environment().putAll(environment);
        try {
            Files.createDirectories(log.getParent());
            process = builder.start();
        } catch (IOException ex) {
            throw new IllegalStateException("cannot start " + name, ex);
        }
        awaitReady(Duration.ofSeconds(120));
    }

    /** Stops the JVM gracefully (SIGTERM), as an orchestrator would, and waits for it to exit. */
    void stop() {
        if (process == null || !process.isAlive()) {
            return;
        }
        process.destroy();
        try {
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }

    /** Kills the JVM at once (SIGKILL): no shutdown hook, no graceful close, as in a crash. */
    void kill() {
        if (process != null && process.isAlive()) {
            process.destroyForcibly();
            try {
                process.waitFor(30, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void awaitReady(Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (!process.isAlive()) {
                throw new IllegalStateException(name + " exited during startup:\n" + tail());
            }
            if (readinessStatus() == 200) {
                return;
            }
            sleep(500);
        }
        throw new IllegalStateException(name + " not ready after " + timeout + ":\n" + tail());
    }

    private int readinessStatus() {
        try {
            return HTTP.send(
                            HttpRequest.newBuilder(managementUri("/actuator/health/readiness"))
                                    .timeout(Duration.ofSeconds(2))
                                    .build(),
                            HttpResponse.BodyHandlers.discarding())
                    .statusCode();
        } catch (IOException ex) {
            return -1; // not listening yet
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    private String tail() {
        try {
            List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
            return String.join("\n", lines.subList(Math.max(0, lines.size() - 40), lines.size()));
        } catch (IOException ex) {
            return "(no log: " + ex + ")";
        }
    }

    /**
     * The repackaged jar of this build: {@code <service>-<saga.version>.jar}, set by the module's Failsafe
     * configuration, so a jar of another version left in {@code target/} is never picked by accident.
     */
    private static Path executableJar(String service) {
        String version = System.getProperty("saga.version");
        if (version == null) {
            throw new IllegalStateException("saga.version is not set; run the E2E tests through Maven (Failsafe)");
        }
        Path jar = Path.of(System.getProperty("saga.root", ".."))
                .resolve(service)
                .resolve("target")
                .resolve(service + "-" + version + ".jar");
        if (!Files.isRegularFile(jar)) {
            throw new IllegalStateException(
                    jar.toAbsolutePath() + " not found; build the services first (./mvnw verify)");
        }
        return jar;
    }

    private static String javaExecutable() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}
