--liquibase formatted sql

--changeset saga-commerce:payments-0004-create-payment-attempts
--comment: Audit trail of provider attempts (blueprint 16.3). Written with the claim and with the result, never during the provider call.
CREATE TABLE payment_attempts (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    payment_id     BINARY(16)   NOT NULL,
    attempt_number INT          NOT NULL,
    operation      VARCHAR(20)  NOT NULL,
    result         VARCHAR(20)  NULL COMMENT 'NULL while running; FENCED = discarded after another worker took over',
    error_detail   VARCHAR(500) NULL,
    started_at     DATETIME(6)  NOT NULL,
    finished_at    DATETIME(6)  NULL,
    CONSTRAINT pk_payment_attempts PRIMARY KEY (id),
    CONSTRAINT uq_payment_attempts_number UNIQUE (payment_id, attempt_number),
    CONSTRAINT fk_payment_attempts_payment FOREIGN KEY (payment_id) REFERENCES payments (id),
    CONSTRAINT ck_payment_attempts_operation CHECK (operation IN ('AUTHORIZE', 'RECONCILE')),
    CONSTRAINT ck_payment_attempts_result CHECK (
        result IS NULL OR result IN ('AUTHORIZED', 'DENIED', 'UNKNOWN', 'FENCED')),
    CONSTRAINT ck_payment_attempts_finished CHECK ((result IS NULL) = (finished_at IS NULL))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
--rollback DROP TABLE payment_attempts;
