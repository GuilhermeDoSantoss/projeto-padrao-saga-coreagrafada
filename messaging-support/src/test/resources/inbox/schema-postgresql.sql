-- Copy of inventory-service changeset inventory-0002 (processed_messages), without Liquibase metadata.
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
CREATE INDEX ix_processed_messages_processed_at ON processed_messages (processed_at);
CREATE TABLE inbox_probe (id integer PRIMARY KEY);
