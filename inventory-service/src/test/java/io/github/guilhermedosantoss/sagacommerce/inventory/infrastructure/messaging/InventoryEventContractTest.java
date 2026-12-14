package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.github.guilhermedosantoss.sagacommerce.inventory.EventContracts;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.EventReceipt;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.Product;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.product.ProductName;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.RejectionReason;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.ReservationId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.StockReservation;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.shared.Money;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeSerializer;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxMessage;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxWriter;
import io.github.guilhermedosantoss.sagacommerce.messaging.support.UuidV7Generator;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Producer contract tests: the three Inventory events match their schemas and the identity rules (§2). */
class InventoryEventContractTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant T0 = Instant.parse("2026-12-14T10:00:00.123456Z");

    private final OutboxWriter writer = mock(OutboxWriter.class);
    private final UuidV7Generator uuids = new UuidV7Generator();
    private final OutboxInventoryEventPublisher publisher =
            new OutboxInventoryEventPublisher(writer, new EnvelopeSerializer(JSON), uuids::next);
    private final UUID order = uuids.next();
    private final EventReceipt cause =
            new EventReceipt("inventory-service.orders.created", uuids.next(), "orders.created", order);
    private final Product product =
            Product.create(new ProductId(uuids.next()), new ProductName("Keyboard"), Money.brl(12_990), T0);

    @Test
    void inventoryReservedCarriesThePriceSnapshotAndTheForwardedPaymentData() {
        StockReservation reservation =
                StockReservation.reserve(new ReservationId(uuids.next()), new OrderId(order), product, 2, T0);

        publisher.stockReserved(reservation, cause, "demo-customer-001", "CREDIT_CARD");

        OutboxMessage message = captured();
        JsonNode envelope = JSON.readTree(message.payload());
        assertThat(EventContracts.violations("inventory.reserved", envelope)).isEmpty();
        assertIdentity(message, envelope, reservation, "inventory.reserved");
        JsonNode payload = envelope.get("payload");
        assertThat(payload.get("unitPriceCents").asLong()).isEqualTo(12_990);
        assertThat(payload.get("totalAmountCents").asLong()).isEqualTo(25_980);
        assertThat(payload.get("customerId").asString()).isEqualTo("demo-customer-001");
        assertThat(payload.get("paymentType").asString()).isEqualTo("CREDIT_CARD");
    }

    @Test
    void insufficientStockCarriesTheRejectionReason() {
        StockReservation rejected = StockReservation.reject(
                new ReservationId(uuids.next()),
                new OrderId(order),
                product.id(),
                5,
                RejectionReason.INSUFFICIENT_STOCK,
                T0);

        publisher.reservationRejected(rejected, cause);

        OutboxMessage message = captured();
        JsonNode envelope = JSON.readTree(message.payload());
        assertThat(EventContracts.violations("inventory.insufficient-stock", envelope))
                .isEmpty();
        assertIdentity(message, envelope, rejected, "inventory.insufficient-stock");
        assertThat(envelope.get("payload").get("reason").asString()).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(envelope.get("payload").get("requestedQuantity").asInt()).isEqualTo(5);
    }

    @Test
    void inventoryReleasedIsCausedByPaymentsDeniedAndNamesThePayment() {
        StockReservation reservation =
                StockReservation.reserve(new ReservationId(uuids.next()), new OrderId(order), product, 1, T0);
        reservation.release(T0.plusSeconds(1));
        EventReceipt denied =
                new EventReceipt("inventory-service.payments.denied", uuids.next(), "payments.denied", order);
        UUID payment = uuids.next();

        publisher.stockReleased(reservation, denied, payment);

        OutboxMessage message = captured();
        JsonNode envelope = JSON.readTree(message.payload());
        assertThat(EventContracts.violations("inventory.released", envelope)).isEmpty();
        assertThat(envelope.get("causationId").asString())
                .isEqualTo(denied.eventId().toString());
        assertThat(envelope.get("payload").get("paymentId").asString()).isEqualTo(payment.toString());
        assertThat(envelope.get("payload").get("releaseReason").asString()).isEqualTo("PAYMENT_DENIED");
        assertThat(envelope.get("occurredAt").asString()).isEqualTo("2026-12-14T10:00:01.123456Z");
    }

    private void assertIdentity(OutboxMessage message, JsonNode envelope, StockReservation reservation, String topic) {
        assertThat(envelope.get("eventId").asString())
                .isEqualTo(message.eventId().toString());
        assertThat(message.eventId().version()).isEqualTo(7);
        assertThat(message.topic()).isEqualTo(topic);
        assertThat(message.messageKey()).as("Kafka key = orderId").isEqualTo(order.toString());
        assertThat(message.aggregateId()).isEqualTo(reservation.id().value());
        assertThat(envelope.get("correlationId").asString()).isEqualTo(order.toString());
        assertThat(message.causationId()).isEqualTo(cause.eventId());
    }

    private OutboxMessage captured() {
        ArgumentCaptor<OutboxMessage> captor = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(writer).append(captor.capture());
        return captor.getValue();
    }
}
