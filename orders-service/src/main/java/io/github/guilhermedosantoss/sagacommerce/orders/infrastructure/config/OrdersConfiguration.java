package io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.config;

import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeSerializer;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxWriter;
import io.github.guilhermedosantoss.sagacommerce.messaging.support.UuidV7Generator;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.IdempotencyKeyStore;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderEventOutbox;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderIdGenerator;
import io.github.guilhermedosantoss.sagacommerce.orders.application.port.out.OrderRepository;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.GetOrderUseCase;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.OrderPlacementTransactions;
import io.github.guilhermedosantoss.sagacommerce.orders.application.usecase.PlaceOrderUseCase;
import io.github.guilhermedosantoss.sagacommerce.orders.domain.order.OrderId;
import io.github.guilhermedosantoss.sagacommerce.orders.infrastructure.messaging.OutboxOrderEventPublisher;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the application layer: use cases are plain classes, so they are declared here instead of
 * being annotated with Spring stereotypes (ADR-002).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OrdersProperties.class)
class OrdersConfiguration {

    /**
     * Microsecond clock: MySQL DATETIME(6) keeps microseconds, so the instant returned to the client
     * equals the stored one and an idempotent replay is byte-for-byte identical to the first response.
     */
    @Bean
    Clock clock() {
        return new MicrosecondClock(Clock.systemUTC());
    }

    @Bean
    UuidV7Generator uuidV7Generator(Clock clock) {
        return new UuidV7Generator(clock);
    }

    @Bean
    OrderIdGenerator orderIdGenerator(UuidV7Generator uuids) {
        return () -> new OrderId(uuids.next());
    }

    /** Dedicated mapper: the event wire format must not change when the web JSON settings change. */
    @Bean
    OrderEventOutbox orderEventOutbox(OutboxWriter writer, UuidV7Generator uuids) {
        return new OutboxOrderEventPublisher(
                writer, new EnvelopeSerializer(JsonMapper.builder().build()), uuids);
    }

    @Bean
    OrderPlacementTransactions orderPlacementTransactions(
            OrderRepository orders,
            IdempotencyKeyStore keys,
            OrderEventOutbox outbox,
            OrderIdGenerator ids,
            OrdersProperties properties) {
        return new OrderPlacementTransactions(
                orders, keys, outbox, ids, properties.idempotency().retention());
    }

    @Bean
    PlaceOrderUseCase placeOrderUseCase(OrderPlacementTransactions transactions, Clock clock) {
        return new PlaceOrderUseCase(transactions, clock);
    }

    @Bean
    GetOrderUseCase getOrderUseCase(OrderRepository orders) {
        return new GetOrderUseCase(orders);
    }
}
