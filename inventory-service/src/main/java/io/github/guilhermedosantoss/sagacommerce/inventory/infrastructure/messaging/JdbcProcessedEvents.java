package io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.messaging;

import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.DuplicateEventException;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.inventory.application.usecase.EventReceipt;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.OrderId;
import io.github.guilhermedosantoss.sagacommerce.inventory.domain.reservation.TransitionResult;
import io.github.guilhermedosantoss.sagacommerce.messaging.inbox.DuplicateMessageException;
import io.github.guilhermedosantoss.sagacommerce.messaging.inbox.InboxOutcome;
import io.github.guilhermedosantoss.sagacommerce.messaging.inbox.JdbcInbox;
import org.springframework.stereotype.Component;

/** {@link ProcessedEvents} on the shared transactional inbox ({@code processed_messages}, ADR-006). */
@Component
class JdbcProcessedEvents implements ProcessedEvents {

    private final JdbcInbox inbox;

    JdbcProcessedEvents(JdbcInbox inbox) {
        this.inbox = inbox;
    }

    @Override
    public void register(EventReceipt receipt, OrderId orderId) {
        try {
            inbox.register(receipt.consumer(), receipt.eventId(), receipt.eventType(), orderId.value());
        } catch (DuplicateMessageException duplicate) {
            throw new DuplicateEventException(receipt.consumer(), receipt.eventId(), duplicate);
        }
    }

    @Override
    public void recordOutcome(EventReceipt receipt, TransitionResult outcome) {
        inbox.recordOutcome(receipt.consumer(), receipt.eventId(), InboxOutcome.valueOf(outcome.name()));
    }
}
