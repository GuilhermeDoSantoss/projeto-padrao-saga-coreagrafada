# payments-service

Processa **pagamentos de forma assíncrona** por meio de um **provedor simulado**: nenhum dinheiro real é movimentado. Porta **8083** (consulta operacional e gerenciamento), banco **MySQL `payments_db`**.

## Estado atual

| Item | Estado |
|---|---|
| Aplicação Spring Boot, health, liveness e readiness | ✅ Validado |
| Porta de gerenciamento (`PAYMENTS_MANAGEMENT_PORT`, padrão `9083`): `health`, `info` e `prometheus`; a API escuta só em `127.0.0.1` (`SERVER_ADDRESS`) e responde 404 em `/actuator/**` | ✅ Validado (revisão final) |
| Revisão final: consulta de status com o **valor** registrado pelo provedor (outro valor → revisão manual `PROVIDER_AMOUNT_MISMATCH`); erros do provedor expostos só como códigos estáveis; conferência com *settle lag* que não pula commits tardios nem para num pagamento sem resposta; worker que drena o backlog (antes, ~10 pagamentos/s) | ✅ Validado (unitários, `PaymentFlowIT`, `PaymentWorkerIT`, benchmark) |
| Aggregate `Payment` (`PENDING`, `PROCESSING`, `AUTHORIZED`, `DENIED`, `UNKNOWN`) e invariantes | ✅ Validado (unitários + CHECKs no banco) |
| Consumer de `inventory.reserved` com Inbox, validação do contrato e DLT | ✅ Validado (Testcontainers) |
| Worker em duas etapas (claim com `SKIP LOCKED` + lease, chamada ao provedor fora de transação, fencing) | ✅ Validado |
| Provedor simulado determinístico, com consulta de status pela mesma chave | ✅ Validado |
| `UNKNOWN` reconciliado por consulta (nunca vira recusa) | ✅ Validado |
| Publicação de `payments.authorized` e `payments.denied` pela outbox | ✅ Validado (JSON Schemas) |
| Saga completa com Orders e Inventory | ✅ Validado (módulo `e2e-tests`) |
| Runbook e sinais para `UNKNOWN` em revisão manual (*gauges* `saga.payments.unknown`, `.manual.review`); replay da DLT pelo `ops-cli` | ✅ Validado ([runbook](../docs/operations/dlt-runbook.md)); painel *Payments & Reliability* no Grafana |
| Observabilidade: `payments.traceparent` (migration 0007) para o worker continuar o trace do pedido; span `payment attempt` e `payment.provider` (timer por operação e desfecho; `UNCERTAIN` não é erro); `saga.payments.attempts{outcome}`; porta `PaymentTracing` sem tipos de telemetria na aplicação | ✅ Validado (`PaymentFlowIT.theWorkerContinuesTheTraceOfTheRequestThatCreatedThePayment`) |
| Reconciliação com o provedor: decisões finais da última hora conferidas por consulta; divergência vira ERROR e *gauge*, **sem** mudar nada; divergência de valor num `UNKNOWN` vira ERROR, contador e alerta (`ReconcilePaymentsUseCase`) | ✅ Validado (`PaymentWorkerIT`) |

Não existe endpoint para **iniciar** pagamentos: o pagamento começa sempre a partir de `inventory.reserved` ([ADR-009](../docs/adr/ADR-009-simulated-payment-provider.md)). Detalhes: [arquitetura do Payments](../docs/architecture/payments-service.md).

## API

| Método | Caminho | Uso |
|---|---|---|
| `GET` | `/api/v1/payments?orderId={orderId}` | Estado do pagamento de um pedido, com a lista de tentativas (`404` se não houver) |

O Swagger UI e o `/v3/api-docs` só ficam ligados no perfil `demo`.

## Provedor simulado

| Entrada | Resultado |
|---|---|
| PIX | Aprovado |
| CREDIT_CARD até R$ 1.000,00 | Aprovado |
| CREDIT_CARD acima de R$ 1.000,00 | Recusado (`AMOUNT_LIMIT_EXCEEDED`) |

Cenários de falha (somente nos perfis `demo` e `test`), escolhidos pelo prefixo do `customerId` do pedido:

| Prefixo | Comportamento |
|---|---|
| `sim-decline-` | Recusado (`CARD_DECLINED`) |
| `sim-timeout-` | Aprovado, mas a resposta se perde: `UNKNOWN` e depois `AUTHORIZED` por consulta |
| `sim-timeout-decline-` | Recusado, mas a resposta se perde: `UNKNOWN` e depois `DENIED` por consulta |
| `sim-unavailable-` | As 2 primeiras chamadas falham sem registro; depois segue as regras normais |
| `sim-bug-` | Aprova e registra, depois falha com uma exceção não classificada: o pagamento vai para `UNKNOWN` com revisão manual e é reconciliado pela mesma chave, sem segunda cobrança (PEND-AUD-01) |

## Configuração

| Variável ou propriedade | Uso |
|---|---|
| `PAYMENTS_DB_URL`, `PAYMENTS_DB_USERNAME`, `PAYMENTS_DB_PASSWORD` | Conexão com `payments_db`. O usuário é isolado do `orders_db` (decisão D3). |
| `KAFKA_BOOTSTRAP_SERVERS` | Padrão `localhost:9092` |
| `PAYMENTS_SERVICE_PORT` | Padrão `8083` |
| `SPRING_PROFILES_ACTIVE` | `demo` liga o Swagger e os cenários `sim-*`; sem perfil, ficam desligados |
| `saga.payments.worker.*` | Intervalo (1s), lote (10), lease (30s) e `max-batches-per-poll` (50: um lote cheio é seguido de outro na hora, até esse número por ciclo) |
| `saga.payments.unknown.*` | Reconciliação de `UNKNOWN`: 5s até 5 min; revisão manual depois de 30 min (sem virar recusa) |
| `saga.payments.reconciliation.*` | A cada `interval` (1 min): atrasos depois de `overdue-after` (1 min) e conferência com o provedor na `check-window` (1 h, até `check-limit` = 2.000 por execução e `check-budget` = 30 s), só de pagamentos finalizados há mais de `settle-lag` (1 min) |
| `PAYMENTS_DB_SOCKET_TIMEOUT_MS` | Timeout de socket do MySQL, padrão `30000` |

## Testes

```bash
./mvnw -pl payments-service -am verify
```

Unitários (domínio e casos de uso), integração com MySQL e Kafka reais (`PaymentFlowIT`, `PaymentWorkerIT`, `PaymentsServiceFoundationIT`), contratos (`PaymentEventContractTest`) e arquitetura (`HexagonalArchitectureTest`). Os cenários de ponta a ponta estão no módulo [`e2e-tests`](../e2e-tests/README.md).

Documentação: [máquina de estados do pagamento](../docs/architecture/state-machines.md#3-payment-payments-service).
