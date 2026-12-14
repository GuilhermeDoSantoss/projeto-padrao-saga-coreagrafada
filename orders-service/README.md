# orders-service

Dono do **pedido** e do estado da saga visto pelo cliente. Porta de desenvolvimento **8081**, banco **MySQL `orders_db`**.

## Estado atual

| Item | Estado |
|---|---|
| Aplicação Spring Boot, health, liveness e readiness | ✅ Validado (Fase 1) |
| Migrations técnicas (`outbox_events`, `processed_messages`) | ✅ Validado |
| Tópicos de que é dono: `orders.created`, `orders.confirmed` | ✅ Provisionados |
| Aggregate `Order`, máquina de estados, API `POST/GET /api/v1/orders`, idempotência HTTP, outbox relay | ⚪ Fase 2 |
| Consumers de `payments.*` e `inventory.*` | ⚪ Fase 4 |

## Configuração

| Variável | Uso |
|---|---|
| `ORDERS_DB_URL`, `ORDERS_DB_USERNAME`, `ORDERS_DB_PASSWORD` | Conexão com `orders_db`. A senha não tem valor padrão. |
| `KAFKA_BOOTSTRAP_SERVERS` | Padrão `localhost:9092` |
| `ORDERS_SERVICE_PORT` | Padrão `8081` |

A readiness considera apenas `readinessState` e `db`. O Kafka fica de fora de propósito, porque o serviço deve continuar aceitando escritas com o broker indisponível (validado por `KafkaOutageIT`).

## Estrutura

`domain` (Java puro) · `application` (casos de uso e ports) · `infrastructure` (adapters e configuração). Regras verificadas por `HexagonalArchitectureTest`.

## Testes

```bash
./mvnw -pl orders-service -am verify
```

Inclui `OrdersServiceFoundationIT`, `KafkaOutageIT` e `SharedMySqlIsolationIT`, que valida o script de inicialização do MySQL compartilhado (decisão D3).

Documentação: [blueprint](../docs/architecture/phase-0-blueprint.md) · [máquina de estados do pedido](../docs/architecture/state-machines.md#1-order-orders-service).
