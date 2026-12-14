# payments-service

Processa **pagamentos de forma assíncrona** por meio de um **provedor simulado**: nenhum dinheiro real é movimentado. Porta **8083** (gerenciamento e leitura operacional), banco **MySQL `payments_db`**.

## Estado atual

| Item | Estado |
|---|---|
| Aplicação Spring Boot, health, liveness e readiness | ✅ Validado (Fase 1) |
| Migrations técnicas (`outbox_events`, `processed_messages`) | ✅ Validado |
| Tópicos de que é dono: `payments.authorized`, `payments.denied` | ✅ Provisionados |
| Aggregate `Payment`, provedor simulado determinístico, estado `UNKNOWN`, worker com lease, consumer de `inventory.reserved` | ⚪ Fase 4 |
| Reconciliação de pagamentos `UNKNOWN` | ⚪ Fase 5 |

Não existe endpoint público para iniciar pagamentos. O pagamento começa sempre a partir de `inventory.reserved` ([ADR-009](../docs/adr/ADR-009-simulated-payment-provider.md)).

## Configuração

| Variável | Uso |
|---|---|
| `PAYMENTS_DB_URL`, `PAYMENTS_DB_USERNAME`, `PAYMENTS_DB_PASSWORD` | Conexão com `payments_db`. O usuário é isolado do `orders_db` (decisão D3). |
| `KAFKA_BOOTSTRAP_SERVERS` | Padrão `localhost:9092` |
| `PAYMENTS_SERVICE_PORT` | Padrão `8083` |

## Testes

```bash
./mvnw -pl payments-service -am verify
```

Documentação: [máquina de estados do pagamento](../docs/architecture/state-machines.md#3-payment-payments-service).
