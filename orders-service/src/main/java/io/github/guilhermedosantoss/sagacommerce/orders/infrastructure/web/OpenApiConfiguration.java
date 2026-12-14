package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.web;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** OpenAPI document metadata (served at /v3/api-docs, UI at /swagger-ui.html). */
@Configuration(proxyBeanMethods = false)
class OpenApiConfiguration {

    @Bean
    OpenAPI ordersOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Saga Commerce — Orders Service API")
                        .version("v1")
                        .description(
                                "Entry point of the choreographed order saga. Responses describe the locally persisted "
                                        + "state: 201 means accepted, not confirmed. Errors follow RFC 9457 (application/problem+json). "
                                        + "Demonstration environment: no authentication in v1."));
    }
}
