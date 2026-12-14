--liquibase formatted sql

--changeset saga-commerce:inventory-0006-create-stock-adjustments
--comment: Manual stock corrections: audit trail and HTTP idempotency record (blueprint §13). Keys never expire: the row is the audit entry.
CREATE TABLE stock_adjustments (
    id                  uuid         NOT NULL,
    product_id          uuid         NOT NULL,
    delta               integer      NOT NULL,
    reason              varchar(200) NOT NULL,
    idempotency_key     varchar(128) NOT NULL,
    request_fingerprint char(64)     NOT NULL,
    available_after     integer      NOT NULL,
    reserved_after      integer      NOT NULL,
    sold_after          integer      NOT NULL,
    created_at          timestamptz  NOT NULL,
    CONSTRAINT pk_stock_adjustments PRIMARY KEY (id),
    CONSTRAINT uq_stock_adjustments_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT fk_stock_adjustments_product FOREIGN KEY (product_id) REFERENCES products (id),
    CONSTRAINT ck_stock_adjustments_delta_not_zero CHECK (delta <> 0),
    CONSTRAINT ck_stock_adjustments_balances_non_negative CHECK (
        available_after >= 0 AND reserved_after >= 0 AND sold_after >= 0)
);

COMMENT ON COLUMN stock_adjustments.available_after IS 'Balances right after the adjustment: an idempotent replay returns the original response';

CREATE INDEX ix_stock_adjustments_product ON stock_adjustments (product_id, created_at);
--rollback DROP TABLE stock_adjustments;
