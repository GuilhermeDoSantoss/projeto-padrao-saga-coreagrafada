--liquibase formatted sql

--changeset saga-commerce:orders-0005-add-order-reservation
--comment: Phase 4. reservation_id is learned from payments.* and inventory.released; orders.confirmed carries it to Inventory (event-catalog 4.2). INV-06 now also requires it.
ALTER TABLE orders ADD COLUMN reservation_id BINARY(16) NULL COMMENT 'Inventory reservation id; no cross-database FK' AFTER payment_id;
ALTER TABLE orders ADD CONSTRAINT ck_orders_confirmed_reservation CHECK (status <> 'CONFIRMED' OR reservation_id IS NOT NULL);
-- PAYMENT_DENIED is only ever recorded together with the payment that was denied (event-catalog 6).
ALTER TABLE orders ADD CONSTRAINT ck_orders_denied_has_payment CHECK (
    payment_outcome IS NULL OR payment_outcome <> 'DENIED' OR payment_id IS NOT NULL);
--rollback ALTER TABLE orders DROP CHECK ck_orders_denied_has_payment;
--rollback ALTER TABLE orders DROP CHECK ck_orders_confirmed_reservation;
--rollback ALTER TABLE orders DROP COLUMN reservation_id;
