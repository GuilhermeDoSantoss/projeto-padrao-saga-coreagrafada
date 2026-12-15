# orders-service

Dono do **pedido** e do estado da saga visto pelo cliente. Porta de desenvolvimento **8081**, banco **MySQL `orders_db`**.

## Estado atual (Fase 4)

| Item | Estado |
|---|---|
| Aplicação Spring Boot, health, liveness e readiness | ✅ Validado (Fase 1) |
| Porta de gerenciamento (`ORDERS_MANAGEMENT_PORT`, padrão `9081`): `health`, `info` e `prometheus`; a API escuta só em `127.0.0.1` (`SERVER_ADDRESS`) e responde 404 em `/actuator/**` | ✅ Validado (revisão final) |
| Limite do corpo das requisições (`saga.http.max-request-body`, 16 KB): 413 `PAYLOAD_TOO_LARGE`, inclusive com corpo *chunked*; invariante INV-14 de `CANCELLATION_PENDING` (domínio e CHECK da migration 0008); contratos dos 4 eventos consumidos testados contra o JSON Schema e o desserializador | ✅ Validado (revisão final) |
| Aggregate `Order`, value objects e máquina de estados (todas as transições do [state-machines.md](../docs/architecture/state-machines.md#1-order-orders-service)) | ✅ Validado (Fase 2, testes de domínio) |
| `POST /api/v1/orders` e `GET /api/v1/orders/{orderId}` com Bean Validation, RFC 9457 e OpenAPI | ✅ Validado |
| Idempotência HTTP durável (`Idempotency-Key`, fingerprint SHA-256, replay, 409, concorrência, retenção de 7 dias) | ✅ Validado |
| Migrations `orders` e `order_idempotency_keys` (CHECKs de INV-06/07) | ✅ Validado |
| Publicação de `orders.created` v1 via Transactional Outbox (relay com lease e fencing) | ✅ Validado |
| Consumers de `inventory.insufficient-stock`, `payments.authorized`, `payments.denied` e `inventory.released`, com Inbox, validação do contrato e 4 DLTs | ✅ Validado (Fase 4, `OrderSagaEventsIT`) |
| Atualização do pedido sob lock de linha (`SELECT ... FOR UPDATE`), preservando `stalled_since` (PEND-F2-08) | ✅ Validado (eventos contraditórios concorrentes) |
| Publicação de `orders.confirmed` v1 via outbox, com `causationId` = evento `payments.authorized` | ✅ Validado (JSON Schema) |
| Saga completa com Inventory e Payments (E2E-01/02/03) | ✅ Validado (módulo `e2e-tests`) |
| Reconciliação de pedidos parados: marca `stalled_since` em `PENDING`/`CANCELLATION_PENDING` sem evidência nova e **nunca** muda o status (`ReconcileStalledOrdersUseCase`, `JdbcStalledOrders` com `SKIP LOCKED`) | 🟢 Fase 5 (`OrderSagaEventsIT.reconciliationMarksStalledOrdersWithoutEverChangingTheirStatus`) |
| Purga do outbox (`SENT` com mais de 7 dias) e limites de tempo no MySQL (`socketTimeout` 30 s, validação 2 s): banco parado vira `503` | 🟢 Fase 5 |
| Observabilidade: span `order.create` e `saga.step` por evento consumido; `traceparent` da requisição gravado com `orders.created` e publicado no mesmo trace (inclusive após restart); histograma `saga.duration{outcome}` medido pelos timestamps duráveis do pedido; logs JSON; `/actuator/prometheus` | 🟢 Fase 6 ([observability.md](../docs/operations/observability.md)) |

Arquitetura implementada, diagramas e mapa de classes: [docs/architecture/orders-service.md](../docs/architecture/orders-service.md). Evidências: [phase-2.md](../docs/testing/evidence/phase-2.md).

## API

| Método e rota | Respostas |
|---|---|
| `POST /api/v1/orders` (header `Idempotency-Key` obrigatório, 8–128 caracteres `[A-Za-z0-9_-]`) | `201` + `Location` + `Idempotent-Replayed`; `400`; `409 IDEMPOTENCY_KEY_REUSED`; `503` com `Retry-After` |
| `GET /api/v1/orders/{orderId}` | `200`; `400` (id malformado); `404` |

`201` significa **pedido aceito e persistido**, não saga concluída. O cliente consulta o `GET` até chegar a `CONFIRMED` ou `CANCELLED`. Campos desconhecidos no corpo, como um preço, são rejeitados com `400`.

```bash
curl -i -X POST http://localhost:8081/api/v1/orders \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-0001-abcdef' \
  -d '{"customerId":"demo-customer-001","productId":"0194b9a6-7e3c-7d2a-9b41-5f8a2c1e0d33","quantity":2,"paymentType":"PIX"}'
```

Documentação interativa (somente no perfil `demo`, ligado por padrão em `scripts/start-services.sh`): `http://localhost:8081/swagger-ui.html` (contrato em `/v3/api-docs`). Sem perfil, os dois endpoints respondem `404` (PEND-F2-03).

## Como o pedido evolui (Fase 4)

| Evento consumido | Grupo e consumidor da Inbox | Efeito |
|---|---|---|
| `payments.authorized` | `orders-service.payments.authorized` | `PENDING → CONFIRMED` e `orders.confirmed` na mesma transação |
| `payments.denied` | `orders-service.payments.denied` | `PENDING → CANCELLATION_PENDING` (ainda não cancela) |
| `inventory.released` | `orders-service.inventory.released` | `→ CANCELLED` (`PAYMENT_DENIED`), só com a evidência da liberação |
| `inventory.insufficient-stock` | `orders-service.inventory.insufficient-stock` | `PENDING → CANCELLED` (`INSUFFICIENT_STOCK` ou `PRODUCT_UNAVAILABLE`) |

Um evento atrasado que contradiz um estado final (por exemplo, `payments.authorized` depois do cancelamento) é registrado como `ANOMALY` na Inbox e não muda o pedido. Erros de contrato e pedidos inexistentes vão para `<tópico>.orders-service.dlt`; erros técnicos (banco fora, lock) são retentados antes (cerca de 91 s).

## Configuração

| Variável ou propriedade | Uso |
|---|---|
| `ORDERS_DB_URL`, `ORDERS_DB_USERNAME`, `ORDERS_DB_PASSWORD` | Conexão com `orders_db`. A senha não tem valor padrão. |
| `KAFKA_BOOTSTRAP_SERVERS` | Padrão `localhost:9092` |
| `ORDERS_SERVICE_PORT` | Padrão `8081` |
| `saga.orders.idempotency.retention` | Padrão `7d` (depois disso, a mesma chave cria um pedido novo) |
| `saga.messaging.outbox.relay.*` | Relay ligado; `send-timeout` 40 s e `lease-duration` 60 s |
| `saga.messaging.consumer.retry.*` | Retentativas dos consumers: 1 s a 30 s, 8 entregas, depois DLT |
| `saga.orders.inbox.retention` | Padrão `30d` (maior que a retenção das DLTs) |
| `saga.orders.reconciliation.*` | Pedido parado depois de `stalled-after` (2 min), verificado a cada `interval` (1 min), até `batch-size` (100) por vez |
| `saga.messaging.outbox.maintenance.*` | Purga de `SENT` (7 dias, a cada 1 h, lotes de 500) e *gauges* de backlog |
| `ORDERS_DB_SOCKET_TIMEOUT_MS` | Timeout de socket do MySQL, padrão `30000` |
| `SPRING_PROFILES_ACTIVE` | `demo` liga o Swagger; sem perfil, fica desligado |

A liveness considera `livenessState` e `outboxRelay` (um relay parado por erro fatal da JVM derruba a liveness, e o orquestrador reinicia o processo). A readiness considera apenas `readinessState` e `db`. O Kafka fica de fora de propósito: o serviço continua aceitando pedidos com o broker indisponível, e o outbox publica quando ele volta (validado por `KafkaOutageIT` e `OrderOutboxResilienceIT`).

## Estrutura

`domain` (Java puro) · `application` (casos de uso e ports) · `infrastructure` (`web`, `persistence`, `messaging`, `config`). Regras verificadas por `HexagonalArchitectureTest`, sem aceitar camadas vazias.

## Testes

```bash
./mvnw -pl orders-service -am verify
```

Unitários e de arquitetura (Surefire) e integração com MySQL e Kafka reais via Testcontainers (Failsafe). A contagem atual está em [phase-4.md](../docs/testing/evidence/phase-4.md). Destaques: `OrderSagaEventsIT`, `OrderSagaUseCasesTest`, `OrderApiIT`, `OrderOutboxResilienceIT` e `OrdersCreatedContractTest`.
