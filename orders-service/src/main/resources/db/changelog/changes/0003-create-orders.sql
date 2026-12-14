--liquibase formatted sql

--changeset saga-commerce:orders-0003-create-orders
--comment: Order aggregate (blueprint 16.1, state-machines.md 1). CHECKs are defence in depth for the domain invariants.
-- MySQL evaluates a CHECK whose expression is NULL as satisfied, so every conditional CHECK
-- spells out IS NOT NULL instead of relying on NULL comparisons.
CREATE TABLE orders (
    id                  BINARY(16)   NOT NULL COMMENT 'orderId (UUIDv7)',
    customer_id         VARCHAR(64)  NOT NULL,
    product_id          BINARY(16)   NOT NULL COMMENT 'Inventory product id; no cross-database FK',
    quantity            INT          NOT NULL,
    payment_type        VARCHAR(20)  NOT NULL,
    status              VARCHAR(30)  NOT NULL,
    cancellation_reason VARCHAR(40)  NULL,
    payment_outcome     VARCHAR(20)  NULL,
    payment_id          BINARY(16)   NULL,
    total_amount_cents  BIGINT       NULL,
    currency            CHAR(3)      NULL,
    stock_released_at   DATETIME(6)  NULL,
    stalled_since       DATETIME(6)  NULL COMMENT 'set by local reconciliation (Phase 5)',
    created_at          DATETIME(6)  NOT NULL,
    updated_at          DATETIME(6)  NOT NULL,
    confirmed_at        DATETIME(6)  NULL,
    cancelled_at        DATETIME(6)  NULL,
    CONSTRAINT pk_orders PRIMARY KEY (id),
    CONSTRAINT ck_orders_quantity CHECK (quantity BETWEEN 1 AND 100),
    CONSTRAINT ck_orders_payment_type CHECK (payment_type IN ('PIX', 'CREDIT_CARD')),
    CONSTRAINT ck_orders_status CHECK (status IN ('PENDING', 'CANCELLATION_PENDING', 'CONFIRMED', 'CANCELLED')),
    CONSTRAINT ck_orders_cancellation_reason CHECK (
        cancellation_reason IS NULL
        OR cancellation_reason IN ('INSUFFICIENT_STOCK', 'PRODUCT_UNAVAILABLE', 'PAYMENT_DENIED')),
    CONSTRAINT ck_orders_payment_outcome CHECK (
        payment_outcome IS NULL OR payment_outcome IN ('AUTHORIZED', 'DENIED')),
    CONSTRAINT ck_orders_amount_positive CHECK (total_amount_cents IS NULL OR total_amount_cents > 0),
    CONSTRAINT ck_orders_amount_has_currency CHECK ((total_amount_cents IS NULL) = (currency IS NULL)),
    -- INV-06: CONFIRMED => authorized payment recorded
    CONSTRAINT ck_orders_confirmed_authorized CHECK (
        status <> 'CONFIRMED'
        OR (payment_outcome IS NOT NULL AND payment_outcome = 'AUTHORIZED'
            AND payment_id IS NOT NULL AND total_amount_cents IS NOT NULL)),
    CONSTRAINT ck_orders_cancelled_has_reason CHECK (status <> 'CANCELLED' OR cancellation_reason IS NOT NULL),
    -- INV-07: cancelled because the payment was denied => stock release recorded
    CONSTRAINT ck_orders_denied_released CHECK (
        cancellation_reason IS NULL OR cancellation_reason <> 'PAYMENT_DENIED' OR stock_released_at IS NOT NULL)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Local reconciliation scans old non-terminal orders (Phase 5).
CREATE INDEX ix_orders_status_created ON orders (status, created_at);
--rollback DROP TABLE orders;
