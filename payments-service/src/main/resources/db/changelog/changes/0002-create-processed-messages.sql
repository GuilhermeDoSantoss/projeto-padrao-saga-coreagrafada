--liquibase formatted sql

--changeset saga-commerce:payments-0002-create-processed-messages
--comment: Transactional inbox (ADR-006). The insert is the first statement of every consumer transaction; a primary-key violation means duplicate delivery.
CREATE TABLE processed_messages (
    consumer_name VARCHAR(150) NOT NULL COMMENT 'equals the Kafka consumer group, e.g. payments-service.inventory.reserved',
    event_id      BINARY(16)   NOT NULL,
    event_type    VARCHAR(100) NOT NULL,
    order_id      BINARY(16)   NOT NULL,
    outcome       VARCHAR(20)  NOT NULL COMMENT 'inserted as APPLIED, downgraded in the same transaction when needed',
    processed_at  DATETIME(6)  NOT NULL,
    CONSTRAINT pk_processed_messages PRIMARY KEY (consumer_name, event_id),
    CONSTRAINT ck_processed_messages_outcome CHECK (outcome IN ('APPLIED', 'NO_OP', 'ANOMALY'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Retention purge (30 days, blueprint §12.2).
CREATE INDEX ix_processed_messages_processed_at ON processed_messages (processed_at);
--rollback DROP TABLE processed_messages;
