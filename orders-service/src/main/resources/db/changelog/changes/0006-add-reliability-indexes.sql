--liquibase formatted sql

--changeset saga-commerce:orders-0006-add-reliability-indexes
--comment: Phase 5. The outbox purge deletes SENT rows by published_at, and the reconciliation scans open orders by updated_at; without these indexes both scan the table and lock every candidate row.
CREATE INDEX ix_outbox_events_sent_published ON outbox_events (status, published_at);
CREATE INDEX ix_orders_status_updated ON orders (status, updated_at);
--rollback DROP INDEX ix_orders_status_updated ON orders;
--rollback DROP INDEX ix_outbox_events_sent_published ON outbox_events;
