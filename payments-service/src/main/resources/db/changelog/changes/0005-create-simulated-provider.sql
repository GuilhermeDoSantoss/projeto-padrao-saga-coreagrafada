--liquibase formatted sql

--changeset saga-commerce:payments-0005-create-simulated-provider
--comment: State of the SIMULATED payment provider (ADR-009). It represents an external system: only the simulator adapter writes here, in its own transaction, and nothing else reads it. A real provider would keep this state on its side.
CREATE TABLE sim_provider_transactions (
    idempotency_key    CHAR(36)    NOT NULL COMMENT 'payment id: the same key never creates a second charge',
    outcome            VARCHAR(20) NOT NULL,
    decline_reason     VARCHAR(40) NULL,
    provider_reference VARCHAR(64) NOT NULL,
    amount_cents       BIGINT      NOT NULL,
    created_at         DATETIME(6) NOT NULL,
    CONSTRAINT pk_sim_provider_transactions PRIMARY KEY (idempotency_key),
    CONSTRAINT ck_sim_provider_outcome CHECK (outcome IN ('APPROVED', 'DECLINED')),
    CONSTRAINT ck_sim_provider_decline_reason CHECK (
        (outcome = 'DECLINED' AND decline_reason IS NOT NULL) OR (outcome = 'APPROVED' AND decline_reason IS NULL))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;

-- Calls rejected before the simulator recorded anything (sim-unavailable-* scenario, demo/test profiles only).
CREATE TABLE sim_provider_call_failures (
    idempotency_key CHAR(36) NOT NULL,
    failures        INT      NOT NULL,
    CONSTRAINT pk_sim_provider_call_failures PRIMARY KEY (idempotency_key)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_0900_ai_ci;
--rollback DROP TABLE sim_provider_call_failures; DROP TABLE sim_provider_transactions;
