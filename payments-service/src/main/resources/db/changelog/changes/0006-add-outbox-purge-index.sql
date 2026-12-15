--liquibase formatted sql

--changeset saga-commerce:payments-0006-add-outbox-purge-index
--comment: Phase 5. The outbox purge deletes SENT rows by published_at; without this index every batch scans all SENT rows.
CREATE INDEX ix_outbox_events_sent_published ON outbox_events (status, published_at);
--rollback DROP INDEX ix_outbox_events_sent_published ON outbox_events;
