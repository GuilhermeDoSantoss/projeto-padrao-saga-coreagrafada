package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.provider;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Simulated provider ({@code saga.payments.simulator.*}, ADR-009).
 *
 * @param creditCardLimitCents demo business rule: a CREDIT_CARD payment above this amount is declined with
 *     {@code AMOUNT_LIMIT_EXCEEDED}; PIX is always approved
 * @param scenariosEnabled turns on the fault-injection scenarios selected by the {@code customerId} prefix
 *     (decision D11). Only the {@code demo} and {@code test} profiles set it; it is off by default
 * @param unavailableFailures calls rejected before recording anything in the {@code sim-unavailable-} scenario
 */
@ConfigurationProperties("saga.payments.simulator")
public record SimulatorSettings(
        @DefaultValue("100000") long creditCardLimitCents,
        @DefaultValue("false") boolean scenariosEnabled,
        @DefaultValue("2") int unavailableFailures) {

    public SimulatorSettings {
        if (creditCardLimitCents <= 0 || unavailableFailures < 0) {
            throw new IllegalArgumentException("invalid saga.payments.simulator settings");
        }
    }
}
