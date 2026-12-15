# Contratos de eventos

JSON Schemas versionados dos eventos de integração ([ADR-013](../docs/adr/ADR-013-event-contract-versioning.md)). Não há Schema Registry na v1: o contrato é o arquivo, e cada produtor tem um teste que valida a mensagem que realmente produz.

| Evento | Versão | Schema | Produtor | Teste de contrato | Estado |
|---|---|---|---|---|---|
| `orders.created` | v1 | [v1.schema.json](events/orders.created/v1.schema.json) | orders-service | `OrdersCreatedContractTest` e `OrderApiIT` (registro consumido do Kafka) | ✅ Validado (Fase 2) |
| `orders.confirmed` | v1 | [v1.schema.json](events/orders.confirmed/v1.schema.json) | orders-service | Produtor: `OrderSagaEventsIT` (registro consumido do Kafka) e `SagaFlowsIT` (E2E). Consumidor (Inventory): `ConsumedEventContractTest` | ✅ Validado (Fase 4) |
| `inventory.reserved` | v1 | [v1.schema.json](events/inventory.reserved/v1.schema.json) | inventory-service | `InventoryEventContractTest` e `InventoryEventFlowIT` (registro consumido do Kafka) | ✅ Validado (Fase 3) |
| `inventory.insufficient-stock` | v1 | [v1.schema.json](events/inventory.insufficient-stock/v1.schema.json) | inventory-service | `InventoryEventContractTest` e `InventoryEventFlowIT` | ✅ Validado (Fase 3) |
| `inventory.released` | v1 | [v1.schema.json](events/inventory.released/v1.schema.json) | inventory-service | `InventoryEventContractTest` e `InventoryEventFlowIT` | ✅ Validado (Fase 3) |
| `payments.denied` | v1 | [v1.schema.json](events/payments.denied/v1.schema.json) | payments-service | Produtor: `PaymentEventContractTest` e `PaymentFlowIT` (registro do Kafka). Consumidores: `ConsumedEventContractTest` (Inventory), `OrderSagaEventsIT` (Orders) | ✅ Validado (Fase 4) |
| `payments.authorized` | v1 | [v1.schema.json](events/payments.authorized/v1.schema.json) | payments-service | Produtor: `PaymentEventContractTest` e `PaymentFlowIT`. Consumidor (Orders): `OrderSagaEventsIT`; cadeia completa em `SagaFlowsIT` | ✅ Validado (Fase 4) |

**Regras:**
- Cada arquivo descreve o envelope **e** o payload de uma versão *major* (`schemaVersion`).
- Campos desconhecidos são permitidos: os consumidores ignoram o que não conhecem (compatibilidade para frente).
- Uma mudança incompatível cria `v2.schema.json`. O produtor publica v2 só depois que os consumidores aceitam as duas versões.
- Os schemas de `orders.confirmed` e `payments.denied` foram escritos **pelo lado consumidor** na Fase 3, a partir do catálogo. Na Fase 4 os produtores reais passaram a ser validados contra os **mesmos arquivos**, sem mudança de estrutura: só o texto de `description` foi atualizado (removida a menção "fixado na Fase 3").
- Os 7 eventos da saga têm schema e são validados nos testes de ponta a ponta (`SagaFlowsIT.assertCausalChain`): schema, `correlationId` = `orderId` e `causationId` = `eventId` do evento anterior.
- Formato de cada campo: [catálogo de eventos](../docs/events/event-catalog.md).
