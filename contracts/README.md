# Contratos de eventos

JSON Schemas versionados dos eventos de integração ([ADR-013](../docs/adr/ADR-013-event-contract-versioning.md)). Não há Schema Registry na v1: o contrato é o arquivo, e cada produtor tem um teste que valida a mensagem que realmente produz.

| Evento | Versão | Schema | Produtor | Teste de contrato | Estado |
|---|---|---|---|---|---|
| `orders.created` | v1 | [v1.schema.json](events/orders.created/v1.schema.json) | orders-service | `OrdersCreatedContractTest` e `OrderApiIT` (registro consumido do Kafka) | ✅ Validado (Fase 2) |
| `orders.confirmed` | v1 | [v1.schema.json](events/orders.confirmed/v1.schema.json) | orders-service | Consumidor (Inventory): `ConsumedEventContractTest`. Produtor: — | 🔵 Schema fixado na Fase 3; produtor na Fase 4 |
| `inventory.reserved` | v1 | [v1.schema.json](events/inventory.reserved/v1.schema.json) | inventory-service | `InventoryEventContractTest` e `InventoryEventFlowIT` (registro consumido do Kafka) | ✅ Validado (Fase 3) |
| `inventory.insufficient-stock` | v1 | [v1.schema.json](events/inventory.insufficient-stock/v1.schema.json) | inventory-service | `InventoryEventContractTest` e `InventoryEventFlowIT` | ✅ Validado (Fase 3) |
| `inventory.released` | v1 | [v1.schema.json](events/inventory.released/v1.schema.json) | inventory-service | `InventoryEventContractTest` e `InventoryEventFlowIT` | ✅ Validado (Fase 3) |
| `payments.denied` | v1 | [v1.schema.json](events/payments.denied/v1.schema.json) | payments-service | Consumidor (Inventory): `ConsumedEventContractTest`. Produtor: — | 🔵 Schema fixado na Fase 3; produtor na Fase 4 |
| `payments.authorized` | v1 | — | payments-service | — | ⚪ Fase 4 |

**Regras:**
- Cada arquivo descreve o envelope **e** o payload de uma versão *major* (`schemaVersion`).
- Campos desconhecidos são permitidos: os consumidores ignoram o que não conhecem (compatibilidade para frente).
- Uma mudança incompatível cria `v2.schema.json`. O produtor publica v2 só depois que os consumidores aceitam as duas versões.
- Os schemas de `orders.confirmed` e `payments.denied` foram escritos **pelo lado consumidor** na Fase 3, a partir do catálogo. Quando o produtor for implementado (Fase 4), o teste de contrato dele valida a mensagem real contra o mesmo arquivo; qualquer divergência é corrigida pelo processo de evolução do ADR-013, nunca alterando o schema em silêncio.
- Formato de cada campo: [catálogo de eventos](../docs/events/event-catalog.md).
