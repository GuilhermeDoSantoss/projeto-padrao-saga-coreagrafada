--liquibase formatted sql

--changeset saga-commerce:inventory-0007-add-outbox-purge-index
--comment: Phase 5. The outbox purge deletes SENT rows by published_at; the claim index is partial (PENDING, IN_FLIGHT), so without this one every batch is a sequential scan.
CREATE INDEX ix_outbox_events_sent_published ON outbox_events (published_at) WHERE status = 'SENT';
--rollback DROP INDEX ix_outbox_events_sent_published;
