package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeReader;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.EnvelopeSerializer;
import io.github.guilhermedosantoss.sagacommerce.messaging.envelope.InvalidEventException;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxMessage;
import io.github.guilhermedosantoss.sagacommerce.messaging.outbox.OutboxWriter;
import io.github.guilhermedosantoss.sagacommerce.messaging.support.UuidV7Generator;
import io.github.guilhermedosantoss.sagacommerce.payments.EventContracts;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.CustomerId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.DenialReason;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Money;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.Payment;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentDecision;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentId;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.PaymentType;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.ReservationId;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Producer contracts of payments.* and the consumer contract of inventory.reserved. */
class PaymentEventContractTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant T0 = Instant.parse("2026-12-14T10:00:00.123456Z");

    private final OutboxWriter writer = mock(OutboxWriter.class);
    private final UuidV7Generator uuids = new UuidV7Generator();
    private final OutboxPaymentEventPublisher publisher =
            new OutboxPaymentEventPublisher(writer, new EnvelopeSerializer(JSON), uuids::next);
    private final UUID order = uuids.next();
    private final UUID requestEvent = uuids.next();

    @Test
    void paymentsAuthorizedMatchesTheSchemaAndTheIdentityRules() {
        Payment payment = decided(new PaymentDecision.Approved("sim-ref"));

        publisher.authorized(payment);

        OutboxMessage message = captured();
        JsonNode envelope = JSON.readTree(message.payload());
        assertThat(EventContracts.violations("payments.authorized", envelope)).isEmpty();
        assertThat(message.messageKey()).isEqualTo(order.toString());
        assertThat(message.aggregateId()).isEqualTo(payment.id().value());
        assertThat(envelope.get("causationId").asString()).isEqualTo(requestEvent.toString());
        assertThat(envelope.get("correlationId").asString()).isEqualTo(order.toString());
        assertThat(envelope.get("payload").get("amountCents").asLong()).isEqualTo(25_980);
    }

    @Test
    void paymentsDeniedMatchesTheSchemaAndCarriesTheReason() {
        publisher.denied(decided(new PaymentDecision.Declined(DenialReason.AMOUNT_LIMIT_EXCEEDED)));

        JsonNode envelope = JSON.readTree(captured().payload());
        assertThat(EventContracts.violations("payments.denied", envelope)).isEmpty();
        assertThat(envelope.get("payload").get("reason").asString()).isEqualTo("AMOUNT_LIMIT_EXCEEDED");
    }

    @Test
    void inventoryReservedFixturesAreValidatedByTheSchemaAndTheConsumer() {
        String valid = """
                {"eventId":"0194b9a6-0000-7000-8000-000000000001","eventType":"inventory.reserved","schemaVersion":1,
                 "producer":"inventory-service","aggregateType":"StockReservation",
                 "aggregateId":"0194b9a6-0000-7000-8000-0000000000dd","correlationId":"0194b9a6-0000-7000-8000-0000000000aa",
                 "causationId":"0194b9a6-0000-7000-8000-0000000000cc","occurredAt":"2026-12-14T10:00:00Z","extra":true,
                 "payload":{"orderId":"0194b9a6-0000-7000-8000-0000000000aa","reservationId":"0194b9a6-0000-7000-8000-0000000000dd",
                            "productId":"0194b9a6-0000-7000-8000-0000000000bb","quantity":2,"unitPriceCents":12990,
                            "totalAmountCents":25980,"currency":"BRL","customerId":"demo-customer-001","paymentType":"PIX"}}""";
        EnvelopeReader reader = new EnvelopeReader();

        assertThat(EventContracts.violations("inventory.reserved", JSON.readTree(valid)))
                .isEmpty();
        reader.read(valid, "inventory.reserved", Set.of(1), InventoryReservedPayload.class)
                .payload()
                .validate();
        String inconsistent = valid.replace("\"totalAmountCents\":25980", "\"totalAmountCents\":25981");
        assertThatThrownBy(
                        () -> reader.read(inconsistent, "inventory.reserved", Set.of(1), InventoryReservedPayload.class)
                                .payload()
                                .validate())
                .isInstanceOf(InvalidEventException.class)
                .hasMessageContaining("differs");
        String boleto = valid.replace("\"paymentType\":\"PIX\"", "\"paymentType\":\"BOLETO\"");
        assertThat(EventContracts.violations("inventory.reserved", JSON.readTree(boleto)))
                .isNotEmpty();
        assertThatThrownBy(() -> reader.read(boleto, "inventory.reserved", Set.of(1), InventoryReservedPayload.class)
                        .payload()
                        .validate())
                .isInstanceOf(InvalidEventException.class);
    }

    private Payment decided(PaymentDecision decision) {
        Payment payment = Payment.request(
                new PaymentId(uuids.next()),
                new OrderId(order),
                new ReservationId(uuids.next()),
                new CustomerId("demo-customer-001"),
                Money.brl(25_980),
                PaymentType.CREDIT_CARD,
                requestEvent,
                T0);
        payment.startAttempt(T0);
        payment.decide(decision, T0);
        return payment;
    }

    private OutboxMessage captured() {
        ArgumentCaptor<OutboxMessage> captor = ArgumentCaptor.forClass(OutboxMessage.class);
        verify(writer).append(captor.capture());
        return captor.getValue();
    }
}
