# Architecture Decision Records

Formato: Contexto · Problema · Decisão · Alternativas · Consequências (+/−) · Trade-offs · Riscos · Reavaliar quando.
ADRs não são imutáveis. Uma mudança gera um novo ADR que *supersede* o anterior, e o histórico é preservado.

| ADR | Título | Status |
|---|---|---|
| [001](ADR-001-choreographed-saga.md) | Saga coreografada | Aceito |
| [002](ADR-002-bounded-contexts-and-hexagonal.md) | Três bounded contexts e arquitetura hexagonal | Aceito |
| [003](ADR-003-database-per-service-and-identifiers.md) | Banco por serviço, MySQL/PostgreSQL e identificadores UUIDv7 | Aceito |
| [004](ADR-004-kafka-delivery-semantics.md) | Apache Kafka e semântica de entrega | Aceito |
| [005](ADR-005-transactional-outbox-polling.md) | Transactional Outbox com Polling Publisher | Aceito · implementado (Fase 2) |
| [006](ADR-006-transactional-inbox-idempotency.md) | Inbox transacional e idempotência | Aceito |
| [007](ADR-007-inventory-concurrency-control.md) | Controle de concorrência do estoque | Aceito |
| [008](ADR-008-state-machines-and-compensation.md) | Máquinas de estado e compensações | Aceito |
| [009](ADR-009-simulated-payment-provider.md) | Provedor de pagamento simulado | Aceito |
| [010](ADR-010-distributed-observability.md) | Observabilidade distribuída | Aceito |
| [011](ADR-011-docker-for-limited-hardware.md) | Docker para hardware limitado | Aceito |
| [012](ADR-012-redis-not-in-v1.md) | Redis fora da v1 | Aceito |
| [013](ADR-013-event-contract-versioning.md) | Versionamento de contratos de eventos | Aceito · 1º contrato implementado (Fase 2) |
| [014](ADR-014-timeouts-retries-reconciliation.md) | Timeouts, retries, DLT e reconciliação | Aceito · retry e DLT (Fases 3–4), replay e reconciliação (Fase 5) |
| [015](ADR-015-security-and-isolation.md) | Segurança e isolamento de serviços | Aceito |
| [016](ADR-016-liquibase-license.md) | Liquibase 5 e a licença FSL-1.1-ALv2 | Aceito |
| [017](ADR-017-dlt-replay-operations.md) | Replay manual e auditado das DLTs (`ops-cli`) | Aceito · implementado (Fase 5) |
