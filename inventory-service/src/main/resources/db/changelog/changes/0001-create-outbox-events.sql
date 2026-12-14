--liquibase formatted sql

--changeset saga-commerce:inventory-0001-create-outbox-events
--comment: Transactional outbox (ADR-005). Business change and event row are written in the same local transaction.
CREATE TABLE outbox_events (
    id              uuid          NOT NULL,
    aggregate_type  varchar(50)   NOT NULL,
    aggregate_id    uuid          NOT NULL,
    event_type      varchar(100)  NOT NULL,
    topic           varchar(150)  NOT NULL,
    message_key     varchar(100)  NOT NULL,
    schema_version  integer       NOT NULL,
    payload         jsonb         NOT NULL,
    correlation_id  uuid          NOT NULL,
    causation_id    uuid          NULL,
    traceparent     varchar(64)   NULL,
    tracestate      varchar(512)  NULL,
    status          varchar(20)   NOT NULL,
    attempts        integer       NOT NULL DEFAULT 0,
    next_attempt_at timestamptz   NOT NULL,
    lease_owner     varchar(100)  NULL,
    lease_until     timestamptz   NULL,
    last_error      varchar(1000) NULL,
    created_at      timestamptz   NOT NULL,
    published_at    timestamptz   NULL,
    CONSTRAINT pk_outbox_events PRIMARY KEY (id),
    CONSTRAINT ck_outbox_events_status CHECK (status IN ('PENDING', 'IN_FLIGHT', 'SENT', 'PARKED')),
    CONSTRAINT ck_outbox_events_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_outbox_events_schema_version CHECK (schema_version >= 1),
    CONSTRAINT ck_outbox_events_sent_has_timestamp CHECK (status <> 'SENT' OR published_at IS NOT NULL),
    CONSTRAINT ck_outbox_events_in_flight_has_lease CHECK (
        status <> 'IN_FLIGHT' OR (lease_owner IS NOT NULL AND lease_until IS NOT NULL))
);

COMMENT ON TABLE outbox_events IS 'Transactional outbox (ADR-005); id = eventId, stable across re-publications';
COMMENT ON COLUMN outbox_events.message_key IS 'Kafka key = orderId';
COMMENT ON COLUMN outbox_events.payload IS 'Full event envelope';

-- Partial index: only rows the relay can still claim (blueprint §12.1).
CREATE INDEX ix_outbox_events_claim ON outbox_events (status, next_attempt_at)
    WHERE status IN ('PENDING', 'IN_FLIGHT');
CREATE INDEX ix_outbox_events_aggregate ON outbox_events (aggregate_id);
--rollback DROP TABLE outbox_events;
