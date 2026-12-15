package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.web;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** OpenAPI document metadata (served only in the demo and test profiles). */
@Configuration(proxyBeanMethods = false)
class OpenApiConfiguration {

    @Bean
    OpenAPI paymentsOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Saga Commerce — Payments Service API")
                        .version("v1")
                        .description("Operational read of payments and provider attempts. Payments are created only "
                                + "from inventory.reserved and processed by a worker; there is no creation endpoint. "
                                + "Errors follow RFC 9457. Simulated provider: no real money moves."));
    }
}
