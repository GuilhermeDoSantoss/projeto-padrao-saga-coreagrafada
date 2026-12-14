/**
 * Application layer of the Payments Service: use cases ({@code usecase}) and outbound ports ({@code
 * port.out}), implemented from Phase 2.
 *
 * <p>May depend on the domain and, as the only framework concession, on Spring's
 * {@code @Transactional}. Must not depend on {@code infrastructure} (ADR-002).
 */
package io.github.guilhermedosantoss.sagacommerce.payments.application;
