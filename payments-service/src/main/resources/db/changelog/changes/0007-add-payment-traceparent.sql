--liquibase formatted sql

--changeset saga-commerce:payments-0007-add-payment-traceparent
--comment: Phase 6 (ADR-010). W3C traceparent of the inventory.reserved consumer that created the payment. The worker resumes the payment later (another thread, possibly another instance or after a restart) and continues that trace from this value. Telemetry only: no business rule reads it, and NULL (sampling off, older rows) is valid.
ALTER TABLE payments ADD COLUMN traceparent VARCHAR(55) NULL COMMENT 'W3C traceparent of the request that created the payment (observability only)';
--rollback ALTER TABLE payments DROP COLUMN traceparent;
