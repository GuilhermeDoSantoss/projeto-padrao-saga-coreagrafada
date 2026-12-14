/**
 * Generic messaging infrastructure shared by the Saga Commerce services.
 *
 * <p>Allowed: Kafka/Spring infrastructure that is identical for every service (topic provisioning,
 * health indicators and, from Phase 2, the event envelope, transactional outbox relay and inbox).
 *
 * <p>Forbidden: aggregates, business rules, use cases, business repositories or any type that is
 * specific to Orders, Inventory or Payments. The rule is enforced by {@code
 * MessagingSupportArchitectureTest}.
 */
package io.github.guilhermedosantoss.sagacommerce.messaging;
