# orders-service

Dono do **pedido** e do estado da saga visto pelo cliente. Porta de desenvolvimento **8081**, banco **MySQL `orders_db`**.

## Estado atual (Fase 2)

| Item | Estado |
|---|---|
| Aplicação Spring Boot, health, liveness e readiness | ✅ Validado (Fase 1) |
| Aggregate `Order`, value objects e máquina de estados (todas as transições do [state-machines.md](../docs/architecture/state-machines.md#1-order-orders-service)) | ✅ Validado (Fase 2, testes de domínio) |
| `POST /api/v1/orders` e `GET /api/v1/orders/{orderId}` com Bean Validation, RFC 9457 e OpenAPI | ✅ Validado |
| Idempotência HTTP durável (`Idempotency-Key`, fingerprint SHA-256, replay, 409, concorrência, retenção de 7 dias) | ✅ Validado |
| Migrations `orders` e `order_idempotency_keys` (CHECKs de INV-06/07) | ✅ Validado |
| Publicação de `orders.created` v1 via Transactional Outbox (relay com lease e fencing) | ✅ Validado |
| Consumers de `payments.*` e `inventory.*`, Inbox e `orders.confirmed` | ⚪ Fase 4 |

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

Documentação interativa: `http://localhost:8081/swagger-ui.html` (contrato em `/v3/api-docs`).

## Configuração

| Variável ou propriedade | Uso |
|---|---|
| `ORDERS_DB_URL`, `ORDERS_DB_USERNAME`, `ORDERS_DB_PASSWORD` | Conexão com `orders_db`. A senha não tem valor padrão. |
| `KAFKA_BOOTSTRAP_SERVERS` | Padrão `localhost:9092` |
| `ORDERS_SERVICE_PORT` | Padrão `8081` |
| `saga.orders.idempotency.retention` | Padrão `7d` (depois disso, a mesma chave cria um pedido novo) |
| `saga.messaging.outbox.relay.*` | Relay ligado; `send-timeout` 40 s e `lease-duration` 60 s |

A liveness considera `livenessState` e `outboxRelay` (um relay parado por erro fatal da JVM derruba a liveness, e o orquestrador reinicia o processo). A readiness considera apenas `readinessState` e `db`. O Kafka fica de fora de propósito: o serviço continua aceitando pedidos com o broker indisponível, e o outbox publica quando ele volta (validado por `KafkaOutageIT` e `OrderOutboxResilienceIT`).

## Estrutura

`domain` (Java puro) · `application` (casos de uso e ports) · `infrastructure` (`web`, `persistence`, `messaging`, `config`). Regras verificadas por `HexagonalArchitectureTest`, sem aceitar camadas vazias.

## Testes

```bash
./mvnw -pl orders-service -am verify
```

São 58 testes unitários e de arquitetura e 27 de integração (MySQL e Kafka reais via Testcontainers). Destaques: `OrderApiIT`, `OrderOutboxResilienceIT`, `OrderControllerTest` e `OrdersCreatedContractTest`.
