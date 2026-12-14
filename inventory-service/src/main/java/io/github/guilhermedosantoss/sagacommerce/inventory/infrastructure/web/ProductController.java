package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web;

import static io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web.ProblemResponses.PROBLEM_JSON;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.idempotency.IdempotencyKey;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.AdjustStockCommand;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.AdjustStockResult;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.AdjustStockUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.CatalogQueries;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.CreateProductCommand;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.CreateProductUseCase;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ProductPageQuery;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ProductSort;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.ProductView;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductName;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.DomainValidationException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Thin REST adapter for the catalog and stock balances (blueprint §17.2); no business rule lives here. */
@RestController
@RequestMapping(path = ProductController.BASE_PATH, produces = MediaType.APPLICATION_JSON_VALUE)
@Tag(name = "Products", description = "Catalog, prices and stock balances")
class ProductController {

    static final String BASE_PATH = "/api/v1/products";
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String IDEMPOTENT_REPLAYED = "Idempotent-Replayed";

    private final CreateProductUseCase createProduct;
    private final AdjustStockUseCase adjustStock;
    private final CatalogQueries queries;

    ProductController(CreateProductUseCase createProduct, AdjustStockUseCase adjustStock, CatalogQueries queries) {
        this.createProduct = createProduct;
        this.adjustStock = adjustStock;
        this.queries = queries;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Create a product", description = "Creates the product and its balances atomically.")
    @ApiResponse(
            responseCode = "201",
            description = "Product created",
            headers = @Header(name = "Location", description = "URI of the product"))
    @ApiResponse(
            responseCode = "400",
            description = "Invalid body",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    ResponseEntity<ProductResponse> create(@Valid @RequestBody CreateProductRequest body) {
        ProductView product = createProduct.execute(
                new CreateProductCommand(new ProductName(body.name()), body.unitPriceCents(), body.initialQuantity()));
        return ResponseEntity.status(HttpStatus.CREATED)
                // relative reference (RFC 9110 §10.2.2): never built from the client-controlled Host header
                .location(URI.create(BASE_PATH + "/" + product.productId()))
                .body(ProductResponse.of(product));
    }

    @GetMapping
    @Operation(
            summary = "List products",
            description = "Paged catalog. page starts at 0; perPage 1-100 (default 20); sort is name or createdAt, "
                    + "optionally followed by ,asc or ,desc.")
    @ApiResponse(responseCode = "200", description = "One page of products")
    @ApiResponse(
            responseCode = "400",
            description = "Invalid paging or sort parameter",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    ProductPageResponse list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "" + ProductPageQuery.DEFAULT_PER_PAGE) int perPage,
            @RequestParam(defaultValue = "name,asc") String sort) {
        return ProductPageResponse.of(queries.products(pageQuery(page, perPage, sort)));
    }

    @GetMapping("/{productId}")
    @Operation(summary = "Get a product", description = "Product and its current balances.")
    @ApiResponse(responseCode = "200", description = "Product found")
    @ApiResponse(
            responseCode = "404",
            description = "Product not found",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    ProductResponse get(@PathVariable UUID productId) {
        return ProductResponse.of(queries.product(new ProductId(productId)));
    }

    @GetMapping("/{productId}/stock")
    @Operation(summary = "Get the balances of a product")
    @ApiResponse(responseCode = "200", description = "Balances")
    @ApiResponse(
            responseCode = "404",
            description = "Product not found",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    StockResponse stock(@PathVariable UUID productId) {
        return StockResponse.of(queries.stock(new ProductId(productId)));
    }

    @PostMapping(path = "/{productId}/stock/adjustments", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "Adjust the available balance",
            description = "Adds or removes available units exactly once per Idempotency-Key. Repeating the request "
                    + "with the same key and body returns the original response with Idempotent-Replayed: true; the "
                    + "same key with another body returns 409 IDEMPOTENCY_KEY_REUSED.")
    @ApiResponse(
            responseCode = "201",
            description = "Adjustment applied (or replayed)",
            headers =
                    @Header(
                            name = IDEMPOTENT_REPLAYED,
                            description = "true when this response replays an earlier request"))
    @ApiResponse(
            responseCode = "400",
            description = "Invalid body or Idempotency-Key",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "404",
            description = "Product not found",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(
            responseCode = "409",
            description = "INSUFFICIENT_AVAILABLE_STOCK or IDEMPOTENCY_KEY_REUSED (see the code field)",
            content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ProblemDetail.class)))
    ResponseEntity<StockAdjustmentResponse> adjust(
            @PathVariable UUID productId,
            @Parameter(
                            in = ParameterIn.HEADER,
                            required = true,
                            example = "restock-2026-12-14-001",
                            description = "Client-generated key, 8-128 chars [A-Za-z0-9_-]; reuse it when retrying")
                    @RequestHeader(IDEMPOTENCY_KEY)
                    String idempotencyKey,
            @Valid @RequestBody StockAdjustmentRequest body) {
        AdjustStockResult result = adjustStock.execute(new AdjustStockCommand(
                new IdempotencyKey(idempotencyKey), new ProductId(productId), body.delta(), body.reason()));
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create(BASE_PATH + "/" + productId + "/stock"))
                .header(IDEMPOTENT_REPLAYED, Boolean.toString(result.replayed()))
                .body(StockAdjustmentResponse.of(result));
    }

    /** Parses {@code sort=<field>[,asc|desc]} against the allowed fields only. */
    static ProductPageQuery pageQuery(int page, int perPage, String sort) {
        String[] parts = sort.split(",", -1);
        if (parts.length > 2) {
            throw new DomainValidationException("sort must be <field>[,asc|desc]");
        }
        ProductSort field =
                switch (parts[0].strip()) {
                    case "name" -> ProductSort.NAME;
                    case "createdAt" -> ProductSort.CREATED_AT;
                    default -> throw new DomainValidationException("sort field must be name or createdAt");
                };
        String direction = parts.length == 2 ? parts[1].strip().toLowerCase(Locale.ROOT) : "asc";
        if (!direction.equals("asc") && !direction.equals("desc")) {
            throw new DomainValidationException("sort direction must be asc or desc");
        }
        return new ProductPageQuery(page, perPage, field, direction.equals("asc"));
    }
}
