package io.github.guilhermedosantoss.sagacommerce.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * ADR-010: distributed tracing across the three services, observed from the outside with real MySQL,
 * PostgreSQL, Kafka and Jaeger. The trace id is never taken from the services' own word: it is read from the outbox
 * rows, from the Kafka headers and from Jaeger, and the three must agree.
 *
 * <ul>
 *   <li>one saga = one trace, carried by the outbox {@code traceparent} of the three databases, by every Kafka record
 *       and by the payment row the worker resumes;
 *   <li>Jaeger holds spans of the three services for that trace, all connected to a single root (no orphan span);
 *   <li>the compensation and the rejection paths are in the trace too;
 *   <li>two concurrent orders never share a trace;
 *   <li>the trace backend going down changes nothing in the business outcome;
 *   <li>metrics carry no identifier as a label; logs carry the trace id next to the order id.
 * </ul>
 */
class SagaObservabilityIT extends SagaEndToEndTest {

    private static final Duration SAGA = Duration.ofSeconds(60);
    private static final Duration EXPORT = Duration.ofSeconds(30);
    private static final Pattern TRACEPARENT = Pattern.compile("00-([0-9a-f]{32})-([0-9a-f]{16})-[0-9a-f]{2}");
    private static final List<String> SERVICES = List.of("orders-service", "inventory-service", "payments-service");
    private static final HttpClient HTTP = HttpClient.newHttpClient();

    @Test
    void aConfirmedSagaIsOneTraceAcrossTheThreeServicesTheOutboxAndKafka() throws IOException {
        UUID product = createProduct(12_490, 10);
        UUID order = placeOrder("demo-customer-601", product, 1, "PIX");
        awaitOrderStatus(order, "CONFIRMED", SAGA);
        await().atMost(SAGA).until(() -> "CONFIRMED".equals(reservationStatus(order)));

        String traceId = traceIdOfOutbox(SagaEndToEndTest::ordersDb, order, "orders.created");
        await().atMost(SAGA).untilAsserted(() -> {
            assertThat(outboxTraceIds(ordersDb(), order)).as("orders outbox").containsOnly(traceId);
            assertThat(outboxTraceIds(inventoryDb(), order))
                    .as("inventory outbox")
                    .containsOnly(traceId);
            assertThat(outboxTraceIds(paymentsDb(), order))
                    .as("payments outbox")
                    .containsOnly(traceId);
        });
        assertThat(traceId((String) paymentRow(order).get("traceparent")))
                .as("the payment row lets the worker continue the trace")
                .isEqualTo(traceId);

        List<ConsumerRecord<String, String>> records = sagaRecords(order, 4);
        assertThat(records)
                .extracting(ConsumerRecord::topic)
                .containsExactlyInAnyOrder(
                        "orders.created", "inventory.reserved", "payments.authorized", "orders.confirmed");
        records.forEach(record -> {
            List<Header> traceparents = new ArrayList<>();
            record.headers().headers("traceparent").forEach(traceparents::add);
            assertThat(traceparents)
                    .as("exactly one traceparent on %s", record.topic())
                    .hasSize(1);
            assertThat(traceId(new String(traceparents.getFirst().value(), StandardCharsets.UTF_8)))
                    .as("traceparent of %s", record.topic())
                    .isEqualTo(traceId);
        });

        List<Span> trace = awaitTrace(
                traceId,
                Set.of(
                        "order.create",
                        "stock.reserve",
                        "payment.request",
                        "payment attempt",
                        "payment provider authorize",
                        "order.confirm",
                        "stock.confirm"));
        assertThat(servicesOf(trace)).containsAll(SERVICES);
        assertThat(operationsOf(trace)).contains("outbox publish");
        assertSingleConnectedTree(trace);
        // the identifiers are span attributes (high cardinality belongs in traces, not in metric labels)
        assertThat(tagValues(trace, "saga.order.id")).contains(order.toString());

        // the HTTP span's trace id is in the orders-service JSON log, next to the order id once a consumer logs it
        await().atMost(EXPORT).untilAsserted(() -> assertThat(logLinesWith("orders-service", traceId))
                .anyMatch(line -> line.contains("\"orderId\":\"" + order + "\"")));
    }

    @Test
    void theRejectionAndTheCompensationAreTracedWithTheSaga() {
        UUID scarce = createProduct(5_000, 1);
        UUID rejected = placeOrder("demo-customer-602", scarce, 2, "PIX");
        awaitOrderStatus(rejected, "CANCELLED", SAGA);
        String rejectedTrace = traceIdOfOutbox(SagaEndToEndTest::ordersDb, rejected, "orders.created");
        List<Span> rejection =
                awaitTrace(rejectedTrace, Set.of("order.create", "stock.reserve", "order.cancel-on-rejection"));
        assertThat(servicesOf(rejection)).containsExactlyInAnyOrder("orders-service", "inventory-service");
        assertSingleConnectedTree(rejection);
        // a hop that lost the context would start another trace, invisible from this one: every fact of the saga must
        // carry this trace id
        assertThat(allOutboxTraceIds(rejected)).containsOnly(rejectedTrace);

        // CREDIT_CARD above R$ 1.000,00 is declined by the simulator's business rule (no fault injection)
        UUID expensive = createProduct(60_000, 5);
        UUID denied = placeOrder("demo-customer-603", expensive, 2, "CREDIT_CARD");
        awaitOrderStatus(denied, "CANCELLED", SAGA);
        String deniedTrace = traceIdOfOutbox(SagaEndToEndTest::ordersDb, denied, "orders.created");
        List<Span> compensation = awaitTrace(
                deniedTrace,
                Set.of(
                        "order.create",
                        "stock.reserve",
                        "payment attempt",
                        "stock.release",
                        "order.begin-cancellation",
                        "order.complete-cancellation",
                        "outbox publish",
                        "payments.denied send",
                        "inventory.released send"));
        assertThat(allOutboxTraceIds(denied))
                .as("every fact of the compensated saga")
                .containsOnly(deniedTrace);
        assertThat(servicesOf(compensation)).containsAll(SERVICES);
        assertThat(tagPairs(compensation, "outcome"))
                .as("the compensation span records what it did")
                .contains("stock.release=RELEASED");
        assertSingleConnectedTree(compensation);
    }

    @Test
    void twoConcurrentOrdersNeverShareATrace() {
        UUID product = createProduct(1_000, 10);
        CompletableFuture<UUID> first =
                CompletableFuture.supplyAsync(() -> placeOrder("demo-customer-604", product, 1, "PIX"));
        CompletableFuture<UUID> second =
                CompletableFuture.supplyAsync(() -> placeOrder("demo-customer-605", product, 1, "PIX"));
        UUID a = first.join();
        UUID b = second.join();
        awaitOrderStatus(a, "CONFIRMED", SAGA);
        awaitOrderStatus(b, "CONFIRMED", SAGA);

        await().atMost(SAGA).untilAsserted(() -> {
            Set<String> traceA = allOutboxTraceIds(a);
            Set<String> traceB = allOutboxTraceIds(b);
            assertThat(traceA).hasSize(1);
            assertThat(traceB).hasSize(1);
            assertThat(traceA).doesNotContainAnyElementsOf(traceB);
        });
        List<Span> traceOfA = awaitTrace(allOutboxTraceIds(a).iterator().next(), Set.of("order.confirm"));
        assertThat(tagValues(traceOfA, "saga.order.id"))
                .as("no span of order A's trace is about order B")
                .contains(a.toString())
                .doesNotContain(b.toString());
    }

    @Test
    void theSagaCompletesNormallyWhileTheTraceBackendIsDown() {
        UUID product = createProduct(2_000, 3);
        stack.pause(stack.jaeger);
        UUID order;
        try {
            order = placeOrder("demo-customer-606", product, 1, "PIX");
            awaitOrderStatus(order, "CONFIRMED", SAGA);
            await().atMost(SAGA).until(() -> "CONFIRMED".equals(reservationStatus(order)));
            awaitBalances(product, SAGA, 2, 0, 1);
            assertThat(paymentCount(order)).isEqualTo(1);
        } finally {
            stack.unpause(stack.jaeger);
        }
        // the trace context was still propagated; only its export was lost while Jaeger was frozen
        assertThat(allOutboxTraceIds(order)).hasSize(1).doesNotContainNull();
    }

    @Test
    void metricsAreExposedWithBoundedLabelsOnly() throws IOException {
        UUID product = createProduct(3_000, 5);
        UUID order = placeOrder("demo-customer-607", product, 1, "PIX");
        awaitOrderStatus(order, "CONFIRMED", SAGA);

        Map<String, String> scrapes = new HashMap<>();
        await().atMost(EXPORT).untilAsserted(() -> {
            for (String service : SERVICES) {
                scrapes.put(service, scrape(service));
            }
            assertThat(scrapes.get("orders-service"))
                    .contains("saga_duration_seconds_bucket{")
                    .contains("outcome=\"CONFIRMED\"")
                    .contains("saga_step_seconds_bucket{")
                    .contains("step=\"order.create\"")
                    .contains("saga_outbox_publish_delay_seconds_bucket")
                    .contains("saga_outbox_publications_total{");
            assertThat(scrapes.get("inventory-service")).contains("step=\"stock.reserve\"");
            assertThat(scrapes.get("payments-service"))
                    .contains("payment_provider_seconds_bucket{")
                    .contains("saga_payments_attempts_total{");
            assertThat(scrapes.values()).allSatisfy(body -> assertThat(body).contains("saga_consumer_lag{"));
        });
        UUID payment = uuid(paymentRow(order).get("id"));
        String trace = traceIdOfOutbox(SagaEndToEndTest::ordersDb, order, "orders.created");
        for (Map.Entry<String, String> scrape : scrapes.entrySet()) {
            assertThat(scrape.getValue())
                    .as("no identifier becomes a metric label in %s", scrape.getKey())
                    .doesNotContain(order.toString())
                    .doesNotContain(payment.toString());
            // trace ids may appear only as exemplars (after '#'), never as a label of a series
            scrape.getValue()
                    .lines()
                    .filter(line -> !line.startsWith("#"))
                    .map(line -> line.contains(" # ") ? line.substring(0, line.indexOf(" # ")) : line)
                    .forEach(series -> assertThat(series).doesNotContain(trace));
        }
        assertThat(http404(stack.service("orders-service").managementUri("/actuator/env")))
                .as("only health, info and prometheus are exposed, on the management port")
                .isTrue();
        assertThat(get("orders-service", "/actuator/prometheus").status())
                .as("PEND-F6-03: the API port serves no actuator endpoint")
                .isEqualTo(404);
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    /** The rows helpers close their connection, so each query gets a fresh one from {@code db}. */
    private static String traceIdOfOutbox(Supplier<Connection> db, UUID order, String eventType) {
        String sql = "SELECT traceparent FROM outbox_events WHERE message_key = ? AND event_type = ?";
        await().atMost(SAGA)
                .until(() -> !rows(db.get(), sql, order.toString(), eventType).isEmpty());
        String traceId = traceId(
                (String) single(db.get(), sql, order.toString(), eventType).get("traceparent"));
        assertThat(traceId).as("traceparent stored with %s", eventType).isNotNull();
        return traceId;
    }

    private static Set<String> outboxTraceIds(Connection db, UUID order) {
        Set<String> ids = new HashSet<>();
        for (Map<String, Object> row :
                rows(db, "SELECT traceparent FROM outbox_events WHERE message_key = ?", order.toString())) {
            ids.add(traceId((String) row.get("traceparent")));
        }
        return ids;
    }

    private static Set<String> allOutboxTraceIds(UUID order) {
        Set<String> ids = new HashSet<>(outboxTraceIds(ordersDb(), order));
        ids.addAll(outboxTraceIds(inventoryDb(), order));
        ids.addAll(outboxTraceIds(paymentsDb(), order));
        return ids;
    }

    private static String traceId(String traceparent) {
        if (traceparent == null) {
            return null;
        }
        Matcher matcher = TRACEPARENT.matcher(traceparent);
        return matcher.matches() ? matcher.group(1) : null;
    }

    /** Records of one saga (key = order id) on the seven topics, with their headers. */
    private static List<ConsumerRecord<String, String>> sagaRecords(UUID order, int expected) {
        List<ConsumerRecord<String, String>> found = new ArrayList<>();
        try (var consumer = new KafkaConsumer<String, String>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                stack.kafka.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG,
                "e2e-trace-reader-" + UUID.randomUUID(),
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                StringDeserializer.class,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG,
                false,
                ConsumerConfig.ISOLATION_LEVEL_CONFIG,
                "read_committed"))) {
            List<TopicPartition> partitions = new ArrayList<>();
            for (String topic : SAGA_TOPICS) {
                for (PartitionInfo info : consumer.partitionsFor(topic, Duration.ofSeconds(10))) {
                    partitions.add(new TopicPartition(topic, info.partition()));
                }
            }
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (System.nanoTime() < deadline && found.size() < expected) {
                consumer.poll(Duration.ofMillis(500)).forEach(record -> {
                    if (order.toString().equals(record.key())) {
                        found.add(record);
                    }
                });
            }
        }
        return found;
    }

    /**
     * Waits until Jaeger returns the whole trace, with at least these span names, and returns its spans. Each service
     * exports its spans in its own batches, so a parent may arrive after its child: a partial trace is read again, and
     * a context that was really lost never connects. Jaeger v2 serves the trace over its API v3 in OTLP JSON.
     */
    private static List<Span> awaitTrace(String traceId, Set<String> operations) {
        List<Span> trace = new ArrayList<>();
        await().atMost(EXPORT)
                .pollInterval(Duration.ofMillis(500))
                .ignoreExceptions()
                .untilAsserted(() -> {
                    JsonNode body =
                            JSON.readTree(http(URI.create(stack.jaegerQueryUrl() + "/api/v3/traces/" + traceId)));
                    List<Span> spans = new ArrayList<>();
                    body.get("result").get("resourceSpans").forEach(resource -> {
                        String service = attribute(resource.get("resource").get("attributes"), "service.name");
                        resource.get("scopeSpans")
                                .forEach(scope -> scope.get("spans").forEach(span -> {
                                    Map<String, String> attributes = new HashMap<>();
                                    span.get("attributes")
                                            .forEach(attribute -> attributes.put(
                                                    attribute.get("key").asString(),
                                                    attribute
                                                            .get("value")
                                                            .path("stringValue")
                                                            .asString()));
                                    spans.add(new Span(
                                            service,
                                            span.get("name").asString(),
                                            span.get("spanId").asString(),
                                            span.path("parentSpanId").asString(""),
                                            attributes));
                                }));
                    });
                    assertThat(operationsOf(spans)).containsAll(operations);
                    assertSingleConnectedTree(spans);
                    trace.clear();
                    trace.addAll(spans);
                });
        return trace;
    }

    /** One span of a trace as Jaeger returned it. */
    private record Span(
            String service, String name, String spanId, String parentSpanId, Map<String, String> attributes) {}

    private static String attribute(JsonNode attributes, String key) {
        for (JsonNode attribute : attributes) {
            if (key.equals(attribute.get("key").asString())) {
                return attribute.get("value").path("stringValue").asString();
            }
        }
        return null;
    }

    private static Set<String> operationsOf(List<Span> trace) {
        Set<String> operations = new HashSet<>();
        trace.forEach(span -> operations.add(span.name()));
        return operations;
    }

    private static Set<String> servicesOf(List<Span> trace) {
        Set<String> services = new HashSet<>();
        trace.forEach(span -> services.add(span.service()));
        return services;
    }

    private static Set<String> tagValues(List<Span> trace, String key) {
        Set<String> values = new HashSet<>();
        trace.forEach(span -> {
            if (span.attributes().containsKey(key)) {
                values.add(span.attributes().get(key));
            }
        });
        return values;
    }

    /** {@code <span name>=<attribute value>} for the spans that carry the attribute. */
    private static Set<String> tagPairs(List<Span> trace, String key) {
        Set<String> pairs = new HashSet<>();
        trace.forEach(span -> {
            if (span.attributes().containsKey(key)) {
                pairs.add(span.name() + "=" + span.attributes().get(key));
            }
        });
        return pairs;
    }

    /**
     * Every span's parent is in the trace, except exactly one root: the HTTP request that placed the order. A span
     * whose parent is missing would mean a hop lost the context and started a detached branch.
     */
    private static void assertSingleConnectedTree(List<Span> trace) {
        Set<String> ids = new HashSet<>();
        trace.forEach(span -> ids.add(span.spanId()));
        List<String> roots = new ArrayList<>();
        for (Span span : trace) {
            if (span.parentSpanId().isEmpty()) {
                roots.add(span.name());
            } else {
                assertThat(ids).as("parent of span %s", span.name()).contains(span.parentSpanId());
            }
        }
        assertThat(roots).as("root spans").containsExactly("http post /api/v1/orders");
    }

    private static List<String> logLinesWith(String service, String text) throws IOException {
        return Files.readAllLines(stack.service(service).log(), StandardCharsets.UTF_8).stream()
                .filter(line -> line.contains(text))
                .toList();
    }

    private static String scrape(String service) throws IOException {
        return http(stack.service(service).managementUri("/actuator/prometheus"));
    }

    private static boolean http404(URI uri) throws IOException {
        try {
            return HTTP.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.discarding())
                            .statusCode()
                    == 404;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    private static String http(URI uri) throws IOException {
        try {
            HttpResponse<String> response = HTTP.send(
                    HttpRequest.newBuilder(uri)
                            .timeout(Duration.ofSeconds(10))
                            .GET()
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IOException(uri + " answered " + response.statusCode());
            }
            return response.body();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IOException(ex);
        }
    }
}
