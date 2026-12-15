/**
 * Domain layer of the Payments Service: the {@code Payment} aggregate, value objects, state machine and
 * invariants.
 *
 * <p>Plain Java only: no Spring, JPA, Jackson, Kafka or HTTP types (ADR-002, enforced by {@code
 * HexagonalArchitectureTest}).
 */
package io.github.guilhermedosantoss.sagacommerce.payments.domain;
