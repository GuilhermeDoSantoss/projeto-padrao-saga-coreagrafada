--liquibase formatted sql

--changeset saga-commerce:orders-0008-add-cancellation-pending-invariant
--comment: INV-14 (final review, finding D2). CANCELLATION_PENDING is only reached through payments.denied, which names the payment and the reservation to release. COALESCE keeps a NULL outcome from satisfying the CHECK (MySQL treats a NULL CHECK as passed).
ALTER TABLE orders ADD CONSTRAINT ck_orders_cancellation_pending_denied CHECK (
    status <> 'CANCELLATION_PENDING'
    OR (COALESCE(payment_outcome, '') = 'DENIED' AND payment_id IS NOT NULL AND reservation_id IS NOT NULL));
--rollback ALTER TABLE orders DROP CHECK ck_orders_cancellation_pending_denied;
