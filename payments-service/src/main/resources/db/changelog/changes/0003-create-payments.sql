--liquibase formatted sql

--changeset saga-commerce:payments-0003-create-payments
--comment: Payment aggregate (blueprint 16.3, state-machines.md 3). One payment per order (INV-05); the provider key is the payment id. MySQL treats a CHECK that evaluates to NULL as satisfied, so conditional CHECKs spell out IS NOT NULL.
CREATE TABLE payments (
    id                       BINARY(16)   NOT NULL COMMENT 'paymentId (UUIDv7)',
    order_id                 BINARY(16)   NOT NULL,
    reservation_id           BINARY(16)   NOT NULL,
    customer_id              VARCHAR(64)  NOT NULL,
    amount_cents             BIGINT       NOT NULL,
    currency                 CHAR(3)      NOT NULL,
    payment_type             VARCHAR(20)  NOT NULL,
    status                   VARCHAR(20)  NOT NULL,
    denial_reason            VARCHAR(40)  NULL,
    provider_idempotency_key CHAR(36)     NOT NULL COMMENT 'stable key sent on every attempt = payment id',
    provider_reference       VARCHAR(64)  NULL,
    request_event_id         BINARY(16)   NOT NULL COMMENT 'inventory.reserved eventId, causation of the outgoing event',
    attempt_count            INT          NOT NULL DEFAULT 0 COMMENT 'fences a worker whose lease expired',
    lease_owner              VARCHAR(100) NULL,
    lease_until              DATETIME(6)  NULL,
    next_attempt_at          DATETIME(6)  NULL,
    last_error               VARCHAR(500) NULL,
    requires_manual_review   BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at               DATETIME(6)  NOT NULL,
    updated_at               DATETIME(6)  NOT NULL,
    finalized_at             DATETIME(6)  NULL,
    CONSTRAINT pk_payments PRIMARY KEY (id),
    CONSTRAINT uq_payments_order UNIQUE (order_id),
    CONSTRAINT uq_payments_provider_key UNIQUE (provider_idempotency_key),
    CONSTRAINT ck_payments_amount_positive CHECK (amount_cents > 0),
    CONSTRAINT ck_payments_currency CHECK (currency = 'BRL'),
    CONSTRAINT ck_payments_payment_type CHECK (payment_type IN ('PIX', 'CREDIT_CARD')),
    CONSTRAINT ck_payments_status CHECK (status IN ('PENDING', 'PROCESSING', 'AUTHORIZED', 'DENIED', 'UNKNOWN')),
    CONSTRAINT ck_payments_attempts CHECK (attempt_count >= 0),
    -- a denial carries a known reason, and only a denial carries one (a timeout is never a denial, INV-09)
    CONSTRAINT ck_payments_denial_reason CHECK (
        (status = 'DENIED' AND denial_reason IS NOT NULL
             AND denial_reason IN ('CARD_DECLINED', 'AMOUNT_LIMIT_EXCEEDED'))
        OR (status <> 'DENIED' AND denial_reason IS NULL)),
    CONSTRAINT ck_payments_authorized_reference CHECK (status <> 'AUTHORIZED' OR provider_reference IS NOT NULL),
    CONSTRAINT ck_payments_final_timestamp CHECK (
        (status IN ('AUTHORIZED', 'DENIED') AND finalized_at IS NOT NULL)
        OR (status NOT IN ('AUTHORIZED', 'DENIED') AND finalized_at IS NULL)),
    -- a running attempt always has a lease, so a crashed worker can be taken over
    CONSTRAINT ck_payments_processing_lease CHECK (
        status <> 'PROCESSING' OR (lease_owner IS NOT NULL AND lease_until IS NOT NULL)),
    CONSTRAINT ck_payments_retry_scheduled CHECK (
        status NOT IN ('PENDING', 'UNKNOWN') OR next_attempt_at IS NOT NULL)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Worker claim: due PENDING / UNKNOWN payments, and PROCESSING payments with an expired lease.
CREATE INDEX ix_payments_status_next_attempt ON payments (status, next_attempt_at);
CREATE INDEX ix_payments_status_lease ON payments (status, lease_until);
--rollback DROP TABLE payments;
