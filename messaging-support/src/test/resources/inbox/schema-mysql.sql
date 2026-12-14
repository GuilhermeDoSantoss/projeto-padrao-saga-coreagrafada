-- Copy of orders-service changeset orders-0002 (processed_messages), without Liquibase metadata.
CREATE TABLE processed_messages (
    consumer_name VARCHAR(150) NOT NULL,
    event_id      BINARY(16)   NOT NULL,
    event_type    VARCHAR(100) NOT NULL,
    order_id      BINARY(16)   NOT NULL,
    outcome       VARCHAR(20)  NOT NULL,
    processed_at  DATETIME(6)  NOT NULL,
    CONSTRAINT pk_processed_messages PRIMARY KEY (consumer_name, event_id),
    CONSTRAINT ck_processed_messages_outcome CHECK (outcome IN ('APPLIED', 'NO_OP', 'ANOMALY'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
CREATE INDEX ix_processed_messages_processed_at ON processed_messages (processed_at);
CREATE TABLE inbox_probe (id INT PRIMARY KEY) ENGINE = InnoDB;
