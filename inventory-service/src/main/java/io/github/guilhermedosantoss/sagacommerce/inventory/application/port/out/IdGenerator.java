package io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out;

import java.util.UUID;

/** Time-ordered identifiers (UUIDv7, ADR-003). */
@FunctionalInterface
public interface IdGenerator {

    UUID next();
}
