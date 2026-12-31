# inventory-service

Dono do **catálogo, dos preços, dos saldos de estoque e das decisões de reserva**. Porta de desenvolvimento **8082**, banco **PostgreSQL `inventory_db`**. Arquitetura implementada, diagramas de sequência e mapa de classes: [docs/architecture/inventory-service.md](../docs/architecture/inventory-service.md).

## Estado atual

| Item | Estado |
|---|---|
| Aplicação Spring Boot, health, liveness (com `outboxRelay` e `kafkaListeners`) e readiness | ✅ Validado |
| Porta de gerenciamento (`INVENTORY_MANAGEMENT_PORT`, padrão `9082`): `health`, `info` e `prometheus`; a API escuta só em `127.0.0.1` (`SERVER_ADDRESS`) e responde 404 em `/actuator/**` | ✅ Validado (revisão final) |
| Limite do corpo das requisições (`saga.http.max-request-body`, 16 KB): 413 `PAYLOAD_TOO_LARGE` | ✅ Validado (revisão final) |
| Domínio: `Product`, `StockLevel`, `StockReservation`, `ReservationPolicy`, invariantes INV-01 a INV-04 | ✅ Validado (testes unitários) |
| Migrations `0003`–`0006`: `products`, `stock_levels`, `stock_reservations` (`UNIQUE(order_id)`), `stock_adjustments` | ✅ Validado (Testcontainers e smoke) |
| Consumo de `orders.created`: decisão durável `RESERVED` ou `REJECTED` por pedido | ✅ Validado com Kafka real |
| Consumo de `orders.confirmed` (confirmação) e `payments.denied` (compensação) | ✅ Validado: com eventos publicados pelos testes e com os produtores reais (Orders e Payments), no módulo `e2e-tests` |
| Transactional Inbox (`processed_messages`) e Outbox (`inventory.reserved`, `inventory.insufficient-stock`, `inventory.released`) | ✅ Validado |
| Lock pessimista em `stock_levels` com `lock_timeout` de 2s; concorrência real com até 20 threads | ✅ Validado |
| Retry bloqueante e DLT por assinatura (`<tópico>.inventory-service.dlt`) | ✅ Validado |
| API REST de catálogo, saldos, ajustes idempotentes e leitura de reservas (RFC 9457, OpenAPI) | ✅ Validado |
| Reconciliação: reservas `RESERVED` antigas e verificação de INV-13 — **só diagnostica**, nunca libera estoque por idade (`ReconcileInventoryUseCase`) | ✅ Validado (`InventoryReconciliationIT`) |
| Replay das 3 DLTs pelo `ops-cli` ([runbook](../docs/operations/dlt-runbook.md)) | ✅ Validado (`ReliabilityIT`) |
| Métricas expostas (Prometheus) e tracing: `saga.step` para `stock.reserve`, `stock.confirm` e `stock.release` (compensação), contexto do pedido herdado pelo outbox, lag e DLT; logs JSON com `orderId`/`eventId` | ✅ Validado ([observability.md](../docs/operations/observability.md)) |

## API (`/api/v1`)

| Método e rota | Descrição | Respostas |
|---|---|---|
| `POST /products` | `{name, unitPriceCents, initialQuantity}`. Preço em centavos de BRL | `201` + `Location`; `400` |
| `GET /products?page=0&perPage=20&sort=name,asc` | Página do catálogo. `sort`: `name` ou `createdAt`, com `,asc` ou `,desc` | `200 {items, page, perPage, totalItems, totalPages}`; `400` |
| `GET /products/{id}` | Produto com saldos | `200`; `404 PRODUCT_NOT_FOUND` |
| `GET /products/{id}/stock` | `{available, reserved, sold, updatedAt}` | `200`; `404` |
| `POST /products/{id}/stock/adjustments` | Header `Idempotency-Key`. Corpo `{delta ≠ 0, reason}` | `201` com os saldos logo depois do ajuste (`Idempotent-Replayed`); `409 INSUFFICIENT_AVAILABLE_STOCK`; `409 IDEMPOTENCY_KEY_REUSED`; `404` |
| `GET /stock-reservations?orderId=` | Decisão de reserva do pedido | `200`; `404 RESERVATION_NOT_FOUND` |

As reservas **não** são criadas por HTTP: só pelo consumo de `orders.created`. OpenAPI em `/swagger-ui.html`, somente no perfil `demo` (sem perfil, `404`; PEND-F2-03).

```bash
curl -i -X POST http://localhost:8082/api/v1/products \
  -H 'Content-Type: application/json' \
  -d '{"name":"Teclado mecânico","unitPriceCents":12990,"initialQuantity":3}'
```

## Eventos

| Direção | Tópico | Consumer group | Efeito |
|---|---|---|---|
| Consome | `orders.created` | `inventory-service.orders.created` | Decide `RESERVED` (move saldos, publica `inventory.reserved`) ou `REJECTED` (publica `inventory.insufficient-stock`) |
| Consome | `orders.confirmed` | `inventory-service.orders.confirmed` | `RESERVED → CONFIRMED`; `RELEASED` gera `ANOMALY` |
| Consome | `payments.denied` | `inventory-service.payments.denied` | `RESERVED → RELEASED` e `inventory.released`; `CONFIRMED` gera `ANOMALY` |
| Declara | `orders.created.inventory-service.dlt`, `orders.confirmed.inventory-service.dlt`, `payments.denied.inventory-service.dlt` | — | 1 partição, 14 dias |

Contratos: [contracts/events](../contracts/README.md) e [catálogo de eventos](../docs/events/event-catalog.md).

## Configuração

| Variável / propriedade | Uso |
|---|---|
| `INVENTORY_DB_URL`, `INVENTORY_DB_USERNAME`, `INVENTORY_DB_PASSWORD` | Conexão com `inventory_db`, cujo dono é um papel sem superusuário. A senha nunca tem valor padrão |
| `KAFKA_BOOTSTRAP_SERVERS` | Padrão `localhost:9092` |
| `INVENTORY_SERVICE_PORT` | Padrão `8082` |
| `saga.messaging.consumer.retry.*` | Retry de erros técnicos: 1s → 30s, jitter 500ms, 8 entregas |
| `saga.messaging.outbox.relay.*` | Relay ligado; `send-timeout` 40s < lease 60s |
| `saga.inventory.inbox.*` | Retenção da Inbox (30 dias, maior que a da DLT) e purga em lotes |
| `spring.datasource.hikari.data-source-properties.options` | `-c lock_timeout=2s` (ADR-007) |
| `INVENTORY_DB_SOCKET_TIMEOUT_SECONDS` | Timeout de socket do PostgreSQL, padrão `30` (banco congelado vira erro retriável) |
| `saga.inventory.reconciliation.*` | Reserva antiga depois de `aged-after` (10 min), a cada `interval` (1 min), amostra de 20 no log |
| `saga.messaging.outbox.maintenance.*` | Purga de `SENT` (7 dias) e *gauges* de backlog |

## Testes

```bash
./mvnw -pl inventory-service -am verify
```

59 testes unitários, de contrato e de arquitetura, e 50 de integração com PostgreSQL e Kafka reais (Testcontainers, auto-criação de tópicos desligada como no ambiente real):

| Classe | O que prova |
|---|---|
| `StockLevelTest`, `StockReservationTest`, `ReservationPolicyAndCatalogTest` | Invariantes e máquina de estados no domínio |
| `InventoryUseCasesTest` | Casos de uso, ordem dos locks, idempotência do ajuste |
| `InventoryEventContractTest`, `ConsumedEventContractTest` | JSON Schemas dos eventos produzidos e consumidos |
| `InventoryEventFlowIT` | Kafka → Inbox → domínio → Outbox → Kafka; duplicatas, anomalias, DLT, reentrega depois de reinício |
| `StockConcurrencyIT` | Último item, duplicata concorrente, corrida confirmação × liberação, `lock_timeout` |
| `InventoryApiIT` | API REST, paginação, ajuste idempotente concorrente, RFC 9457, OpenAPI |
| `InventorySchemaIT` | `CHECK`s e `UNIQUE` como última defesa |
| `InventoryKafkaOutageIT` | Decisão de reserva e **liberação da compensação** (E2E-18) tomadas com o broker pausado são publicadas uma vez quando ele volta; o saldo volta uma única vez |
| `InventoryServiceFoundationIT`, `PostgresLeastPrivilegeIT`, `HexagonalArchitectureTest` | Migrations, tópicos e DLTs, health, menor privilégio, camadas |

Documentação: [ADR-007 — concorrência do estoque](../docs/adr/ADR-007-inventory-concurrency-control.md) · [máquina de estados da reserva](../docs/architecture/state-machines.md#2-stockreservation-inventory-service) · [evidências de concorrência, Inbox e DLT](../docs/testing/evidence/phase-3.md).
