package io.github.guilhermedosantoss.sagacommerce.payments.infrastructure.messaging;

import io.github.guilhermedosantoss.sagacommerce.messaging.inbox.DuplicateMessageException;
import io.github.guilhermedosantoss.sagacommerce.messaging.inbox.InboxOutcome;
import io.github.guilhermedosantoss.sagacommerce.messaging.inbox.JdbcInbox;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.DuplicateEventException;
import io.github.guilhermedosantoss.sagacommerce.payments.application.port.out.ProcessedEvents;
import io.github.guilhermedosantoss.sagacommerce.payments.application.usecase.EventReceipt;
import io.github.guilhermedosantoss.sagacommerce.payments.domain.payment.OrderId;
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
    public void recordOutcome(EventReceipt receipt, String outcome) {
        inbox.recordOutcome(receipt.consumer(), receipt.eventId(), InboxOutcome.valueOf(outcome));
    }
}
