--liquibase formatted sql

--changeset saga-commerce:payments-0001-create-outbox-events
--comment: Transactional outbox (ADR-005). Business change and event row are written in the same local transaction.
CREATE TABLE outbox_events (
    id              BINARY(16)    NOT NULL COMMENT 'eventId (UUIDv7); stable across re-publications',
    aggregate_type  VARCHAR(50)   NOT NULL,
    aggregate_id    BINARY(16)    NOT NULL,
    event_type      VARCHAR(100)  NOT NULL,
    topic           VARCHAR(150)  NOT NULL,
    message_key     VARCHAR(100)  NOT NULL COMMENT 'Kafka key = orderId',
    schema_version  INT           NOT NULL,
    payload         JSON          NOT NULL COMMENT 'full event envelope',
    correlation_id  BINARY(16)    NOT NULL,
    causation_id    BINARY(16)    NULL,
    traceparent     VARCHAR(64)   NULL,
    tracestate      VARCHAR(512)  NULL,
    status          VARCHAR(20)   NOT NULL,
    attempts        INT           NOT NULL DEFAULT 0,
    next_attempt_at DATETIME(6)   NOT NULL,
    lease_owner     VARCHAR(100)  NULL,
    lease_until     DATETIME(6)   NULL,
    last_error      VARCHAR(1000) NULL,
    created_at      DATETIME(6)   NOT NULL,
    published_at    DATETIME(6)   NULL,
    CONSTRAINT pk_outbox_events PRIMARY KEY (id),
    CONSTRAINT ck_outbox_events_status CHECK (status IN ('PENDING', 'IN_FLIGHT', 'SENT', 'PARKED')),
    CONSTRAINT ck_outbox_events_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_outbox_events_schema_version CHECK (schema_version >= 1),
    CONSTRAINT ck_outbox_events_sent_has_timestamp CHECK (status <> 'SENT' OR published_at IS NOT NULL),
    CONSTRAINT ck_outbox_events_in_flight_has_lease CHECK (
        status <> 'IN_FLIGHT' OR (lease_owner IS NOT NULL AND lease_until IS NOT NULL))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Relay claim: WHERE status = 'PENDING' AND next_attempt_at <= ? (MySQL has no partial indexes).
CREATE INDEX ix_outbox_events_claim ON outbox_events (status, next_attempt_at);
CREATE INDEX ix_outbox_events_aggregate ON outbox_events (aggregate_id);
--rollback DROP TABLE outbox_events;
