--liquibase formatted sql

--changeset saga-commerce:orders-0004-create-order-idempotency-keys
--comment: Durable Idempotency-Key of POST /api/v1/orders (blueprint 13). Written in the same transaction as the order and its outbox row.
CREATE TABLE order_idempotency_keys (
    -- binary collation: keys are case-sensitive ('abcDEF12' and 'abcdef12' are different keys)
    idempotency_key     VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_fingerprint CHAR(64)     CHARACTER SET ascii COLLATE ascii_bin NOT NULL COMMENT 'SHA-256 hex of the canonical payload',
    order_id            BINARY(16)   NOT NULL,
    created_at          DATETIME(6)  NOT NULL,
    expires_at          DATETIME(6)  NOT NULL,
    CONSTRAINT pk_order_idempotency_keys PRIMARY KEY (idempotency_key),
    CONSTRAINT uq_order_idempotency_keys_order UNIQUE (order_id),
    CONSTRAINT fk_order_idempotency_keys_order FOREIGN KEY (order_id) REFERENCES orders (id),
    CONSTRAINT ck_order_idempotency_keys_fingerprint CHECK (CHAR_LENGTH(request_fingerprint) = 64),
    CONSTRAINT ck_order_idempotency_keys_expiry CHECK (expires_at > created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Daily purge of expired keys.
CREATE INDEX ix_order_idempotency_keys_expires ON order_idempotency_keys (expires_at);
--rollback DROP TABLE order_idempotency_keys;
