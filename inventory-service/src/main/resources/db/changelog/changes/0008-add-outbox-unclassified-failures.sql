--liquibase formatted sql

--changeset saga-commerce:inventory-0008-add-outbox-unclassified-failures
--comment: M1 of the final review. Unclassified publish failures are counted apart from attempts, which also counts retriable failures and lease reclaims: after a long broker outage the first unclassified failure no longer parks the event (and blocks its aggregate) at once. Reset when an operator requeues a PARKED event.
ALTER TABLE outbox_events ADD COLUMN unclassified_failures integer NOT NULL DEFAULT 0,
    ADD CONSTRAINT ck_outbox_events_unclassified_failures CHECK (unclassified_failures >= 0);
--rollback ALTER TABLE outbox_events DROP CONSTRAINT ck_outbox_events_unclassified_failures, DROP COLUMN unclassified_failures;
