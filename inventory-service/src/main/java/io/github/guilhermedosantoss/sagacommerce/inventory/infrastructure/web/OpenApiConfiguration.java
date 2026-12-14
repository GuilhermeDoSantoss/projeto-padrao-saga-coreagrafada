package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.web;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** OpenAPI document metadata (served at /v3/api-docs, UI at /swagger-ui.html). */
@Configuration(proxyBeanMethods = false)
class OpenApiConfiguration {

    @Bean
    OpenAPI inventoryOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Saga Commerce — Inventory Service API")
                        .version("v1")
                        .description("Catalog, prices and stock balances (Inventory is the price authority of v1), "
                                + "manual stock adjustments and operational reads of reservation decisions. "
                                + "Reservations are decided asynchronously from orders.created, never over HTTP. "
                                + "Errors follow RFC 9457 (application/problem+json). "
                                + "Demonstration environment: no authentication in v1."));
    }
}
