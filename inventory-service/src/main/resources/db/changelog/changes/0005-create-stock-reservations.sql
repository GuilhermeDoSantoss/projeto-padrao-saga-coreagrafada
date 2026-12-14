--liquibase formatted sql

--changeset saga-commerce:inventory-0005-create-stock-reservations
--comment: One durable reservation decision per order, accepted or rejected (INV-03, ADR-006). No FK on product_id: a REJECTED decision may name a product that does not exist; RESERVED decisions are protected by the lock on stock_levels, which has the FK.
CREATE TABLE stock_reservations (
    id                 uuid        NOT NULL,
    order_id           uuid        NOT NULL,
    product_id         uuid        NOT NULL,
    quantity           integer     NOT NULL,
    unit_price_cents   bigint      NULL,
    total_amount_cents bigint      NULL,
    currency           char(3)     NULL,
    status             varchar(20) NOT NULL,
    rejection_reason   varchar(40) NULL,
    created_at         timestamptz NOT NULL,
    updated_at         timestamptz NOT NULL,
    confirmed_at       timestamptz NULL,
    released_at        timestamptz NULL,
    CONSTRAINT pk_stock_reservations PRIMARY KEY (id),
    CONSTRAINT uq_stock_reservations_order UNIQUE (order_id),
    CONSTRAINT ck_stock_reservations_quantity_positive CHECK (quantity > 0),
    CONSTRAINT ck_stock_reservations_status CHECK (status IN ('RESERVED', 'REJECTED', 'CONFIRMED', 'RELEASED')),
    CONSTRAINT ck_stock_reservations_rejection_reason CHECK (
        (status = 'REJECTED') = (rejection_reason IS NOT NULL)
        AND (rejection_reason IS NULL
             OR rejection_reason IN ('INSUFFICIENT_STOCK', 'PRODUCT_NOT_FOUND', 'PRODUCT_INACTIVE'))),
    -- explicit IS NOT NULL: a CHECK whose expression evaluates to NULL passes, so comparisons alone would accept
    -- an accepted reservation without a price snapshot (caught by InventorySchemaIT)
    CONSTRAINT ck_stock_reservations_price_snapshot CHECK (
        status = 'REJECTED'
        OR (unit_price_cents IS NOT NULL AND total_amount_cents IS NOT NULL AND currency IS NOT NULL
            AND unit_price_cents > 0 AND currency = 'BRL' AND total_amount_cents = unit_price_cents * quantity)),
    -- a rejected decision never carries a price snapshot
    CONSTRAINT ck_stock_reservations_rejected_without_price CHECK (
        status <> 'REJECTED'
        OR (unit_price_cents IS NULL AND total_amount_cents IS NULL AND currency IS NULL)),
    -- INV-02: confirmed and released are mutually exclusive; each terminal state has exactly its own timestamp
    CONSTRAINT ck_stock_reservations_terminal_timestamps CHECK (
        (status = 'CONFIRMED' AND confirmed_at IS NOT NULL AND released_at IS NULL)
        OR (status = 'RELEASED' AND released_at IS NOT NULL AND confirmed_at IS NULL)
        OR (status IN ('RESERVED', 'REJECTED') AND confirmed_at IS NULL AND released_at IS NULL))
);

COMMENT ON COLUMN stock_reservations.unit_price_cents IS 'Price snapshot at reservation time; NULL for REJECTED';

-- Stale RESERVED decisions are flagged by the Phase 5 reconciliation (never released by time, D14).
CREATE INDEX ix_stock_reservations_reserved_created_at ON stock_reservations (created_at)
    WHERE status = 'RESERVED';
-- INV-13 check: sum of RESERVED quantities per product.
CREATE INDEX ix_stock_reservations_product_status ON stock_reservations (product_id, status);
--rollback DROP TABLE stock_reservations;
