package io.github.guilhermedosantoss.sagacommerce.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;

/** Inventory gate, HTTP side (blueprint §17.2): catalog, balances, idempotent adjustments and RFC 9457 errors. */
class InventoryApiIT extends InventoryIntegrationTest {

    @Test
    void createsAProductWithItsBalancesAndLocation() {
        ResponseEntity<JsonNode> created = post(
                "/api/v1/products",
                null,
                "{\"name\":\" Gaming mouse \",\"unitPriceCents\":15990,\"initialQuantity\":7}");

        assertThat(created.getStatusCode().value()).isEqualTo(201);
        JsonNode body = created.getBody();
        UUID id = UUID.fromString(body.get("productId").asString());
        assertThat(id.version()).isEqualTo(7);
        assertThat(created.getHeaders().getLocation()).hasToString("/api/v1/products/" + id);
        assertThat(body.get("name").asString()).isEqualTo("Gaming mouse");
        assertThat(body.get("currency").asString()).isEqualTo("BRL");
        assertThat(body.get("stock").get("available").asInt()).isEqualTo(7);

        JsonNode fetched = get("/api/v1/products/" + id).getBody();
        assertThat(fetched.get("unitPriceCents").asLong()).isEqualTo(15_990);
        JsonNode stock = get("/api/v1/products/" + id + "/stock").getBody();
        assertThat(stock.get("available").asInt()).isEqualTo(7);
        assertThat(stock.get("reserved").asInt()).isZero();
        assertThat(stock.get("sold").asInt()).isZero();
    }

    @Test
    void rejectsInvalidProductsWithProblemDetails() {
        ResponseEntity<JsonNode> noPrice = post("/api/v1/products", null, "{\"name\":\"x\",\"initialQuantity\":1}");
        ResponseEntity<JsonNode> floatPrice =
                post("/api/v1/products", null, "{\"name\":\"x\",\"unitPriceCents\":10.5,\"initialQuantity\":1}");
        ResponseEntity<JsonNode> unknownField = post(
                "/api/v1/products",
                null,
                "{\"name\":\"x\",\"unitPriceCents\":10,\"initialQuantity\":1,\"currency\":\"USD\"}");
        ResponseEntity<JsonNode> negative =
                post("/api/v1/products", null, "{\"name\":\"x\",\"unitPriceCents\":10,\"initialQuantity\":-1}");

        assertThat(List.of(noPrice, floatPrice, unknownField, negative))
                .allSatisfy(
                        response -> assertThat(response.getStatusCode().value()).isEqualTo(400));
        assertThat(noPrice.getHeaders().getContentType()).hasToString("application/problem+json");
        assertThat(noPrice.getBody().get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(noPrice.getBody().get("traceId").asString())
                .as("PEND-F6-02: also on validation errors")
                .matches("[0-9a-f]{32}");
        assertThat(noPrice.getBody().get("type").asString()).isEqualTo("urn:saga-commerce:problem:validation-failed");
        assertThat(floatPrice.getBody().get("code").asString()).isEqualTo("MALFORMED_REQUEST");
    }

    @Test
    void listsProductsInStablePagesWithTheAllowedSorts() {
        String prefix = "Paging " + UUID.randomUUID().toString().substring(0, 6) + " ";
        for (String suffix : List.of("C", "A", "B")) {
            createProduct(prefix + suffix, 1_000, 1);
        }

        JsonNode first = get("/api/v1/products?page=0&perPage=2&sort=name,asc").getBody();
        assertThat(first.get("page").asInt()).isZero();
        assertThat(first.get("perPage").asInt()).isEqualTo(2);
        assertThat(first.get("items")).hasSize(2);
        assertThat(first.get("totalItems").asLong()).isGreaterThanOrEqualTo(3);
        assertThat(first.get("totalPages").asLong())
                .isEqualTo((first.get("totalItems").asLong() + 1) / 2);

        List<String> ours = new ArrayList<>();
        long pages = first.get("totalPages").asLong();
        for (int page = 0; page < pages; page++) {
            for (JsonNode item : get("/api/v1/products?perPage=2&sort=name&page=" + page)
                    .getBody()
                    .get("items")) {
                if (item.get("name").asString().startsWith(prefix)) {
                    ours.add(item.get("name").asString());
                }
            }
        }
        assertThat(ours).containsExactly(prefix + "A", prefix + "B", prefix + "C");

        assertThat(get("/api/v1/products?sort=price").getStatusCode().value()).isEqualTo(400);
        assertThat(get("/api/v1/products?sort=name,up").getStatusCode().value()).isEqualTo(400);
        assertThat(get("/api/v1/products?perPage=101").getStatusCode().value()).isEqualTo(400);
        assertThat(get("/api/v1/products?page=-1").getStatusCode().value()).isEqualTo(400);
        assertThat(get("/api/v1/products?sort=createdAt,desc").getStatusCode().value())
                .isEqualTo(200);
    }

    @Test
    void unknownProductsAndReservationsAre404() {
        ResponseEntity<JsonNode> product = get("/api/v1/products/" + UUID.randomUUID());
        ResponseEntity<JsonNode> reservation = get("/api/v1/stock-reservations?orderId=" + UUID.randomUUID());

        assertThat(product.getStatusCode().value()).isEqualTo(404);
        assertThat(product.getBody().get("code").asString()).isEqualTo("PRODUCT_NOT_FOUND");
        assertThat(product.getBody().get("traceId").asString()).as("PEND-F6-02").matches("[0-9a-f]{32}");
        assertThat(reservation.getStatusCode().value()).isEqualTo(404);
        assertThat(reservation.getBody().get("code").asString()).isEqualTo("RESERVATION_NOT_FOUND");
        assertThat(get("/api/v1/products/not-a-uuid").getStatusCode().value()).isEqualTo(400);
        ResponseEntity<JsonNode> noOrderId = get("/api/v1/stock-reservations");
        assertThat(noOrderId.getStatusCode().value()).isEqualTo(400);
        assertThat(noOrderId.getBody().get("code").asString()).isEqualTo("MISSING_PARAMETER");
        assertThat(noOrderId.getBody().get("detail").asString()).contains("orderId");
    }

    /** A-F6: a valid body padded past the limit is refused before the stock is touched. */
    @Test
    void anOversizedBodyIsRefusedWith413() {
        UUID product = createProduct("Bounded", 2_000, 3);
        String padded = "{" + " ".repeat(20 * 1024) + "\"delta\":5,\"reason\":\"Restock from supplier\"}";

        ResponseEntity<JsonNode> response = post(adjustments(product), "adjust-" + UUID.randomUUID(), padded);

        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(response.getBody().get("code").asString()).isEqualTo("PAYLOAD_TOO_LARGE");
        assertThat(balances(product)).containsExactly(3, 0, 0);
    }

    /** A-F6: chunked body whose limit is crossed inside a field value, where the JSON reader wraps the exception. */
    @Test
    void anOversizedFieldInAChunkedBodyIsRefusedWith413() throws Exception {
        UUID product = createProduct("Chunked", 2_000, 3);
        String body = "{\"delta\":5,\"reason\":\"" + "x".repeat(20 * 1024) + "\"}";

        HttpResponse<String> response = HttpClient.newHttpClient()
                .send(
                        HttpRequest.newBuilder(URI.create("http://localhost:" + port + adjustments(product)))
                                .header("Idempotency-Key", "adjust-" + UUID.randomUUID())
                                .header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofInputStream(
                                        () -> new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8))))
                                .build(),
                        HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).as(response.body()).isEqualTo(413);
        assertThat(response.body()).contains("PAYLOAD_TOO_LARGE");
        assertThat(balances(product)).containsExactly(3, 0, 0);
    }

    /** PostgreSQL cannot store NUL in text: it is an invalid request, not an internal error. */
    @Test
    void aReasonWithControlCharactersIsAnInvalidRequest() {
        UUID product = createProduct("Control characters", 2_000, 3);

        ResponseEntity<JsonNode> response =
                post(adjustments(product), "adjust-" + UUID.randomUUID(), "{\"delta\":1,\"reason\":\"a\\u0000b\"}");

        assertThat(response.getStatusCode().value()).isEqualTo(400);
        assertThat(response.getBody().get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(balances(product)).containsExactly(3, 0, 0);
    }

    @Test
    void adjustmentIsAppliedOncePerKeyAndReplaysTheOriginalResponse() {
        UUID product = createProduct("Adjustable", 2_000, 3);
        String key = "adjust-" + UUID.randomUUID();
        String body = "{\"delta\":5,\"reason\":\"Restock from supplier\"}";

        ResponseEntity<JsonNode> first = post(adjustments(product), key, body);
        ResponseEntity<JsonNode> replay = post(adjustments(product), key, body);
        ResponseEntity<JsonNode> conflict =
                post(adjustments(product), key, "{\"delta\":6,\"reason\":\"Restock from supplier\"}");

        assertThat(first.getStatusCode().value()).isEqualTo(201);
        assertThat(first.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("false");
        assertThat(first.getBody().get("available").asInt()).isEqualTo(8);
        assertThat(replay.getStatusCode().value()).isEqualTo(201);
        assertThat(replay.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(replay.getBody()).isEqualTo(first.getBody());
        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(conflict.getBody().get("code").asString()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(balances(product)).containsExactly(8, 0, 0);
    }

    @Test
    void aRemovalLargerThanAvailableIsAConflictAndChangesNothing() {
        UUID product = createProduct("Removable", 2_000, 3);

        ResponseEntity<JsonNode> removal =
                post(adjustments(product), "remove-" + UUID.randomUUID(), "{\"delta\":-4,\"reason\":\"Damaged\"}");

        assertThat(removal.getStatusCode().value()).isEqualTo(409);
        assertThat(removal.getBody().get("code").asString()).isEqualTo("INSUFFICIENT_AVAILABLE_STOCK");
        assertThat(balances(product)).containsExactly(3, 0, 0);
        assertThat(post(adjustments(product), "zero-" + UUID.randomUUID(), "{\"delta\":0,\"reason\":\"x\"}")
                        .getStatusCode()
                        .value())
                .isEqualTo(400);
        assertThat(post(adjustments(product), null, "{\"delta\":1,\"reason\":\"x\"}")
                        .getBody()
                        .get("code")
                        .asString())
                .isEqualTo("MISSING_PARAMETER");
        assertThat(post(adjustments(UUID.randomUUID()), "ghost-" + UUID.randomUUID(), "{\"delta\":1,\"reason\":\"x\"}")
                        .getStatusCode()
                        .value())
                .isEqualTo(404);
    }

    @Test
    void concurrentRequestsWithTheSameKeyApplyTheAdjustmentOnce() throws Exception {
        UUID product = createProduct("Concurrent adjust", 2_000, 0);

        assertAppliedOnce(concurrentAdjustments(product, "{\"delta\":10,\"reason\":\"Initial load\"}"));

        assertThat(balances(product)).containsExactly(10, 0, 0);
    }

    /**
     * A removal that uses the stock up: the requests that lost the race find no balance left, and still have to get the
     * winner's response. Answering "insufficient stock" would tell the client that a removal it made did not happen.
     */
    @Test
    void concurrentRemovalsWithTheSameKeyNeverReportTheirOwnRemovalAsMissingStock() throws Exception {
        for (int round = 0; round < 5; round++) {
            UUID product = createProduct("Concurrent removal " + round, 2_000, 10);

            assertAppliedOnce(concurrentAdjustments(product, "{\"delta\":-10,\"reason\":\"Damaged\"}"));

            assertThat(balances(product)).containsExactly(0, 0, 0);
        }
    }

    private List<ResponseEntity<JsonNode>> concurrentAdjustments(UUID product, String body) throws Exception {
        String key = "concurrent-" + UUID.randomUUID();
        ExecutorService threads = Executors.newFixedThreadPool(6);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<ResponseEntity<JsonNode>>> calls = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                calls.add(threads.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return post(adjustments(product), key, body);
                }));
            }
            start.countDown();
            List<ResponseEntity<JsonNode>> responses = new ArrayList<>();
            for (Future<ResponseEntity<JsonNode>> call : calls) {
                responses.add(call.get(30, TimeUnit.SECONDS));
            }
            return responses;
        } finally {
            threads.shutdownNow();
        }
    }

    private static void assertAppliedOnce(List<ResponseEntity<JsonNode>> responses) {
        assertThat(responses).allSatisfy(r -> assertThat(r.getStatusCode().value())
                .as(String.valueOf(r.getBody()))
                .isEqualTo(201));
        assertThat(responses)
                .filteredOn(r -> "false".equals(r.getHeaders().getFirst("Idempotent-Replayed")))
                .hasSize(1);
        assertThat(responses)
                .extracting(r -> r.getBody().get("adjustmentId").asString())
                .containsOnly(responses.getFirst().getBody().get("adjustmentId").asString());
    }

    @Test
    void reservationDecisionsCanBeReadByOrder() {
        UUID product = createProduct("Readable", 4_500, 2);
        UUID order = UUID.randomUUID();
        publish("orders.created", order, ordersCreated(UUID.randomUUID(), order, product, 2));
        awaitReservation(order);

        JsonNode reservation =
                get("/api/v1/stock-reservations?orderId=" + order).getBody();

        assertThat(reservation.get("status").asString()).isEqualTo("RESERVED");
        assertThat(reservation.get("totalAmountCents").asLong()).isEqualTo(9_000);
        assertThat(reservation.has("rejectionReason")).isFalse();
    }

    @Test
    void openApiDocumentsTheInventoryEndpoints() {
        JsonNode paths = get("/v3/api-docs").getBody().get("paths");

        assertThat(paths.has("/api/v1/products")).isTrue();
        assertThat(paths.has("/api/v1/products/{productId}/stock/adjustments")).isTrue();
        assertThat(paths.has("/api/v1/stock-reservations")).isTrue();
    }

    private static String adjustments(UUID product) {
        return "/api/v1/products/" + product + "/stock/adjustments";
    }
}
