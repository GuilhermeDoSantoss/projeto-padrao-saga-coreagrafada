--liquibase formatted sql

--changeset saga-commerce:inventory-0004-create-stock-levels
--comment: Balances per product (ADR-007). The row is locked (SELECT ... FOR UPDATE) before every movement; the CHECKs are the last line of defence of INV-01.
CREATE TABLE stock_levels (
    product_id uuid        NOT NULL,
    available  integer     NOT NULL,
    reserved   integer     NOT NULL DEFAULT 0,
    sold       integer     NOT NULL DEFAULT 0,
    updated_at timestamptz NOT NULL,
    CONSTRAINT pk_stock_levels PRIMARY KEY (product_id),
    CONSTRAINT fk_stock_levels_product FOREIGN KEY (product_id) REFERENCES products (id),
    CONSTRAINT ck_stock_levels_available_non_negative CHECK (available >= 0),
    CONSTRAINT ck_stock_levels_reserved_non_negative CHECK (reserved >= 0),
    CONSTRAINT ck_stock_levels_sold_non_negative CHECK (sold >= 0)
);
--rollback DROP TABLE stock_levels;
