# e2e-tests

Testes de ponta a ponta da **saga coreografada completa**. Os três serviços rodam como **processos separados**, a partir dos próprios jars executáveis (`java -jar`, perfil `demo`), contra containers reais:

| Componente | Como sobe |
|---|---|
| MySQL 8.4 | `orders_db` e `payments_db` com usuários isolados, criados pelo **mesmo script** do Docker Compose (`infrastructure/docker/mysql/init`) |
| PostgreSQL 18 | `inventory_db` com dono sem superusuário, criado pelo **mesmo script** do Compose (`infrastructure/docker/postgres/init`) |
| Kafka 4.3 (KRaft) | Sem auto-criação de tópicos: cada serviço provisiona os seus, como no Compose (ADR-004) |
| Orders, Inventory, Payments | Um JVM por serviço; logs JSON em `e2e-tests/target/e2e-logs/<serviço>.log` |
| Jaeger 2.20 (Fase 6) | Recebe os traces dos três serviços por OTLP, com amostragem de 100%; os testes consultam a API de traces |

As senhas dos bancos são geradas a cada execução e não são gravadas em nenhum arquivo do repositório. Os testes só observam os serviços **de fora**, como um operador: APIs HTTP, as três bases (com o usuário de cada serviço) e os sete tópicos Kafka.

## Cenários

| Classe | Cenário | Verifica |
|---|---|---|
| `SagaFlowsIT` | E2E-01 pedido aprovado | `CONFIRMED`, pagamento `AUTHORIZED`, reserva `CONFIRMED`, saldos `8/0/2`, 4 eventos com cadeia de `causationId`, Inbox e Outbox das três bases |
| `SagaFlowsIT` | E2E-02 estoque insuficiente | `CANCELLED` (`INSUFFICIENT_STOCK`), reserva `REJECTED`, saldos intactos, **nenhum** pagamento |
| `SagaFlowsIT` | E2E-03 pagamento recusado | Pagamento `DENIED`, reserva `RELEASED`, saldos devolvidos, pedido `CANCELLED` só depois de `inventory.released` |
| `SagaFlowsIT` | E2E-13 mesma `Idempotency-Key` | Um único pedido e uma única saga |
| `SagaResilienceIT` | E2E-09 concorrência pelo estoque | 6 compradores, 2 unidades: exatamente 2 confirmados, saldos `0/0/2` |
| `SagaResilienceIT` | E2E-10 resposta do provedor perdida | `UNKNOWN` → reconciliado por consulta (aprovado e recusado), uma única cobrança |
| `SagaResilienceIT` | Provedor indisponível | Reenvio com a mesma chave, sem recusa nem cobrança dupla |
| `SagaResilienceIT` | E2E-07 Payments parado | Pedido fica `PENDING` com estoque reservado e conclui quando o Payments volta |
| `ReliabilityIT` | Falha do PostgreSQL mais longa que o retry (E2E-12) | Evento na DLT; continua lá depois que o banco volta; portão de prontidão recusa o replay com o banco fora; replay auditado recupera **uma vez**; segundo replay e republicação duplicada sem efeito |
| `ReliabilityIT` | Evento inválido (E2E-16) | Fica na DLT como `MANUAL` e nunca é reprocessado |
| `ReliabilityIT` | Kafka fora (E2E-05) | Pedido aceito, evento preservado no outbox, saga conclui quando o broker volta |
| `ReliabilityIT` | MySQL fora por pouco tempo (E2E-12) | `503` durante a queda (não requisição pendurada); retry absorve, sem DLT |
| `ReliabilityIT` | Crash (`kill -9`) do Inventory e do Payments (E2E-07) | Retomam do estado gravado; `UNKNOWN` vira `AUTHORIZED` com uma única cobrança |
| `ReliabilityIT` | Inventory fora durante a compensação (E2E-11) | Pedido espera em `CANCELLATION_PENDING`; liberação aplicada uma vez quando o Inventory volta |
| `ReliabilityIT` | Os 8 consumer groups reconsumindo tudo (E2E-06) | Três sagas encerradas, grupos rebobinados com os serviços parados: estados, saldos, pagamentos, cobranças, outbox e Inbox idênticos |
| `ReliabilityIT` | Reentrega depois da retenção da Inbox (E2E-06) | O mesmo com a Inbox apagada: nada de negócio muda e toda linha nova da Inbox é `NO_OP` (as garantias de negócio bastam) |
| `ReliabilityIT` | Duas JVMs do Payments (E2E-19) | Mesmo consumer group e mesmo banco: 12 pedidos simultâneos, 1 pagamento e 1 cobrança por pedido |
| `SagaObservabilityIT` | Trace do pedido confirmado (Fase 6) | O mesmo `traceId` nos `traceparent` do outbox das três bases, na linha do pagamento e em cada registro Kafka (um único header); no Jaeger, spans dos três serviços numa única árvore conectada; o log JSON do Orders tem o `traceId` ao lado do `orderId` |
| `SagaObservabilityIT` | Rejeição e compensação no trace | Fluxo de estoque insuficiente e de pagamento recusado: `order.cancel-on-rejection`, `stock.release` (desfecho `RELEASED`), `order.begin-cancellation` e `order.complete-cancellation` no trace do pedido |
| `SagaObservabilityIT` | Pedidos concorrentes | Dois pedidos simultâneos têm traces distintos e nenhum span de um cita o outro |
| `SagaObservabilityIT` | Backend de traces fora | Com o Jaeger congelado, o pedido é confirmado, a reserva confirmada e há um único pagamento |
| `SagaObservabilityIT` | Métricas e cardinalidade | `/actuator/prometheus` dos três serviços, na porta de gerenciamento, com as métricas da saga; nenhum id de pedido, pagamento ou trace como label; `/actuator/env` responde 404; a porta da API responde 404 em `/actuator/prometheus` |

## Como executar

O módulo é o último do reactor porque usa os jars gerados pelos três serviços:

```bash
./mvnw verify
```

Para rodar só o E2E depois de um build:

```bash
./mvnw -pl e2e-tests verify
```

Requer Docker. O primeiro start dos containers e dos três serviços leva cerca de 1 minuto.
