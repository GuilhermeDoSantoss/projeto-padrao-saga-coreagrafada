# inventory-service

Dono do **catálogo, preços, saldos de estoque e reservas**. Porta de desenvolvimento **8082**, banco **PostgreSQL `inventory_db`**.

## Estado atual

| Item | Estado |
|---|---|
| Aplicação Spring Boot, health, liveness e readiness | ✅ Validado (Fase 1) |
| Migrations técnicas em SQL próprio do PostgreSQL (`uuid`, `jsonb`, `timestamptz`, índice parcial) | ✅ Validado |
| Tópicos de que é dono: `inventory.reserved`, `inventory.insufficient-stock`, `inventory.released` | ✅ Provisionados |
| Produtos, `StockLevel`, `StockReservation`, reserva com lock pessimista, decisões `RESERVED` e `REJECTED`, API de catálogo | ⚪ Fase 3 |
| Liberação compensatória e confirmação de reserva | ⚪ Fase 4 |

## Configuração

| Variável | Uso |
|---|---|
| `INVENTORY_DB_URL`, `INVENTORY_DB_USERNAME`, `INVENTORY_DB_PASSWORD` | Conexão com `inventory_db`, cujo dono é um papel sem superusuário |
| `KAFKA_BOOTSTRAP_SERVERS` | Padrão `localhost:9092` |
| `INVENTORY_SERVICE_PORT` | Padrão `8082` |

## Testes

```bash
./mvnw -pl inventory-service -am verify
```

Inclui `InventoryServiceFoundationIT` e `PostgresLeastPrivilegeIT`, que valida o script de inicialização e o menor privilégio.

Documentação: [ADR-007 — concorrência do estoque](../docs/adr/ADR-007-inventory-concurrency-control.md) · [máquina de estados da reserva](../docs/architecture/state-machines.md#2-stockreservation-inventory-service).
