/**
 * Infrastructure layer of the Inventory Service: driving adapters (REST controllers, Kafka listeners,
 * schedulers), driven adapters (persistence, outbox, inbox) and configuration.
 *
 * <p>Adapters stay thin: business rules live in the domain and use cases (ADR-002).
 */
package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure;
