--liquibase formatted sql

--changeset saga-commerce:payments-0008-add-finalized-payments-index
--comment: PEND-F5-01. The reconciliation reads finalized payments incrementally in (finalized_at, id) order (keyset pagination from a checkpoint); without this index every run scanned the whole table.
CREATE INDEX ix_payments_finalized ON payments (finalized_at, id);
--rollback DROP INDEX ix_payments_finalized ON payments;
