--liquibase formatted sql

--changeset saga-commerce:inventory-0003-create-products
--comment: Catalog (blueprint §16.2). Inventory is the price authority of v1; prices are immutable in v1.
CREATE TABLE products (
    id               uuid         NOT NULL,
    name             varchar(120) NOT NULL,
    unit_price_cents bigint       NOT NULL,
    currency         char(3)      NOT NULL,
    active           boolean      NOT NULL DEFAULT true,
    created_at       timestamptz  NOT NULL,
    updated_at       timestamptz  NOT NULL,
    CONSTRAINT pk_products PRIMARY KEY (id),
    CONSTRAINT ck_products_unit_price_positive CHECK (unit_price_cents > 0),
    CONSTRAINT ck_products_currency CHECK (currency = 'BRL'),
    CONSTRAINT ck_products_name_not_blank CHECK (length(btrim(name)) > 0)
);

COMMENT ON COLUMN products.unit_price_cents IS 'Price in cents (never floating point); snapshotted by each reservation';

-- Paging by name and by creation time (GET /api/v1/products), with the id as stable tie-breaker.
CREATE INDEX ix_products_name ON products (name, id);
CREATE INDEX ix_products_created_at ON products (created_at, id);
--rollback DROP TABLE products;
