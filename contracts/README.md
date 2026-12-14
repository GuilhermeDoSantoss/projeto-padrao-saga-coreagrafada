# Contratos de eventos

JSON Schemas versionados dos eventos de integração ([ADR-013](../docs/adr/ADR-013-event-contract-versioning.md)). Não há Schema Registry na v1: o contrato é o arquivo, e cada produtor tem um teste que valida a mensagem que realmente produz.

| Evento | Versão | Schema | Produtor | Teste de contrato | Estado |
|---|---|---|---|---|---|
| `orders.created` | v1 | [v1.schema.json](events/orders.created/v1.schema.json) | orders-service | `OrdersCreatedContractTest` e `OrderApiIT` (registro consumido do Kafka) | ✅ Validado (Fase 2) |
| `orders.confirmed` | v1 | — | orders-service | — | ⚪ Fase 4 |
| `inventory.reserved`, `inventory.insufficient-stock`, `inventory.released` | v1 | — | inventory-service | — | ⚪ Fases 3–4 |
| `payments.authorized`, `payments.denied` | v1 | — | payments-service | — | ⚪ Fase 4 |

**Regras:**
- Cada arquivo descreve o envelope **e** o payload de uma versão *major* (`schemaVersion`).
- Campos desconhecidos são permitidos: os consumidores ignoram o que não conhecem (compatibilidade para frente).
- Uma mudança incompatível cria `v2.schema.json`. O produtor publica v2 só depois que os consumidores aceitam as duas versões.
- Formato de cada campo: [catálogo de eventos](../docs/events/event-catalog.md).
