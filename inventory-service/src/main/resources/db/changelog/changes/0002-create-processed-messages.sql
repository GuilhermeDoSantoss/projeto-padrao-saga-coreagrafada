--liquibase formatted sql

--changeset saga-commerce:inventory-0002-create-processed-messages
--comment: Transactional inbox (ADR-006). The insert is the first statement of every consumer transaction; a primary-key violation means duplicate delivery.
CREATE TABLE processed_messages (
    consumer_name varchar(150) NOT NULL,
    event_id      uuid         NOT NULL,
    event_type    varchar(100) NOT NULL,
    order_id      uuid         NOT NULL,
    outcome       varchar(20)  NOT NULL,
    processed_at  timestamptz  NOT NULL,
    CONSTRAINT pk_processed_messages PRIMARY KEY (consumer_name, event_id),
    CONSTRAINT ck_processed_messages_outcome CHECK (outcome IN ('APPLIED', 'NO_OP', 'ANOMALY'))
);

COMMENT ON COLUMN processed_messages.consumer_name IS 'Equals the Kafka consumer group, e.g. inventory-service.orders.created';
COMMENT ON COLUMN processed_messages.outcome IS 'Inserted as APPLIED, downgraded in the same transaction when needed';

-- Retention purge (30 days, blueprint §12.2).
CREATE INDEX ix_processed_messages_processed_at ON processed_messages (processed_at);
--rollback DROP TABLE processed_messages;
