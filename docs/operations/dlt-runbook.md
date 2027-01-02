# Runbook — confiabilidade, DLTs e reconciliação

> Como diagnosticar e recuperar a saga depois de falhas. Decisões: [ADR-014](../adr/ADR-014-timeouts-retries-reconciliation.md) (retries, DLT, reconciliação) e [ADR-017](../adr/ADR-017-dlt-replay-operations.md) (replay auditado). Evidências: [phase-5.md](../testing/evidence/phase-5.md).
> **Regra de ouro:** nada aqui muda o estado de negócio "por tempo". Um pedido parado não é cancelado, uma reserva antiga não é liberada e um pagamento `UNKNOWN` não vira `DENIED`. A recuperação acontece pelos eventos: entrega tardia ou replay de DLT.

## 1. Política real de retries (o que acontece quando um consumidor falha)

| Tipo de erro | Exemplos | Comportamento |
|---|---|---|
| Técnico (`TECHNICAL`) | Banco fora, `lock timeout`, timeout de socket, conexão recusada | Retry **bloqueante** na mesma partição: backoff 1 s → 2 → 4 → 8 → 16 → 30 → 30 s (jitter 0,5 s), **8 entregas, ~91 s**. Depois, DLT |
| Contrato (`CONTRACT`) | Envelope inválido, produtor errado, `schemaVersion` desconhecida, payload impossível | DLT na **primeira** falha, sem retry |
| Semântico (`SEMANTIC`) | Pedido ou reserva inexistente, reserva divergente, INV-13 violada, violação de CHECK/NOT NULL/chave estrangeira no banco (uma chave duplicada continua técnica: é a perdedora de uma inserção concorrente, resolvida pelo *retry*) | DLT na **primeira** falha, sem retry |

- **Os ~91 s são um limite de tentativas, não uma garantia de recuperação.** Se a causa durar mais, o evento fica na DLT, e o banco voltar **não** o reprocessa.
- **Os ~91 s são só a soma das esperas entre tentativas.** Com o banco parado, cada tentativa também espera o pool ou o `socketTimeout` antes de falhar: na demonstração com a política de produção, o evento chegou à DLT **171 s** depois do pedido ([phase-5.md §1](../testing/evidence/phase-5.md#1-a-lacuna-dos-91-s-demonstrada)).
- Se a própria publicação na DLT falhar, o offset não é confirmado e o registro volta depois de 30 s. Ele nunca é descartado em silêncio.
- Os números estão em `saga.messaging.consumer.retry.*` e são verificados por `DeadLetterErrorHandlersTest`. Os E2E usam 4 entregas, só para caber no tempo do teste.
- Toda conexão de banco tem **timeout de socket** (30 s) e validação de conexão de no máximo 2 s. Assim, um banco que para de responder vira erro técnico (retry, e depois DLT) no consumidor e `503` na API: em até 5 s quando a requisição espera vaga no pool, e em até cerca de 35 s quando a conexão congela no meio da consulta (`socketTimeout` de 30 s mais a espera do pool). Nunca é uma espera sem limite (F5-D01).

## 2. Inventário das 8 DLTs

Todas têm 1 partição e 14 dias de retenção, e são declaradas pelo serviço consumidor. Cada registro mantém key, value e headers originais, e ganha:
- os headers do Spring Kafka: `kafka_dlt-original-topic`, `-original-partition`, `-original-offset`, `-original-consumer-group`, `-exception-fqcn`, `-exception-cause-fqcn`, `-exception-message` e `-exception-stacktrace`;
- `x-error-category`;
- `x-replay-*`, se o registro já veio de um replay.

| DLT | Tópico original e evento | Consumer group | Serviço | Exceções semânticas próprias | Depois de um replay bem-sucedido |
|---|---|---|---|---|---|
| `inventory.insufficient-stock.orders-service.dlt` | `inventory.insufficient-stock` | `orders-service.inventory.insufficient-stock` | Orders | `OrderNotFoundException` | Pedido `CANCELLED` (`INSUFFICIENT_STOCK` ou `PRODUCT_UNAVAILABLE`) |
| `inventory.released.orders-service.dlt` | `inventory.released` | `orders-service.inventory.released` | Orders | `OrderNotFoundException` | Pedido `CANCELLED` (`PAYMENT_DENIED`) |
| `payments.authorized.orders-service.dlt` | `payments.authorized` | `orders-service.payments.authorized` | Orders | `OrderNotFoundException` | Pedido `CONFIRMED` e `orders.confirmed` |
| `payments.denied.orders-service.dlt` | `payments.denied` | `orders-service.payments.denied` | Orders | `OrderNotFoundException` | Pedido `CANCELLATION_PENDING` (ou `NO_OP`) |
| `orders.created.inventory-service.dlt` | `orders.created` | `inventory-service.orders.created` | Inventory | — | Reserva `RESERVED`/`REJECTED` e o evento de Inventory correspondente |
| `orders.confirmed.inventory-service.dlt` | `orders.confirmed` | `inventory-service.orders.confirmed` | Inventory | `ReservationNotFound`, `ReservationMismatch`, `ReservationNotEligible`, `StockInvariantViolation` | Reserva `CONFIRMED` (reservado → vendido) |
| `payments.denied.inventory-service.dlt` | `payments.denied` | `inventory-service.payments.denied` | Inventory | as mesmas | Reserva `RELEASED` e `inventory.released` |
| `inventory.reserved.payments-service.dlt` | `inventory.reserved` | `payments-service.inventory.reserved` | Payments | — | `Payment(PENDING)`; o worker segue |

Em todos os serviços, `InvalidEventException`, `DomainValidationException` e as exceções fatais padrão do Spring Kafka são `CONTRACT`. Todo o resto é `TECHNICAL`.

## 3. Recuperar mensagens de uma DLT

Pré-requisitos: stack no ar e jars construídos (`./mvnw -DskipTests package`).

1. **Ver o que está estacionado:**

```bash
scripts/ops-cli.sh inventory
```

```bash
scripts/ops-cli.sh list orders.created.inventory-service.dlt
```

   Para cada registro, a saída mostra: evento, `eventId`, origem (`tópico:partição:offset`), grupo, categoria, exceção, número de replays e a **decisão** (`ELIGIBLE`, `ALREADY_REPLAYED` ou `MANUAL`, com o motivo).

2. **Corrigir a causa.** A decisão `ELIGIBLE` só diz que a falha era transitória: confirme que ela passou (banco de volta, readiness `200`).
3. **Simular, sem efeito:**

```bash
scripts/ops-cli.sh replay orders.created.inventory-service.dlt --operator "$USER" --reason "postgres back" --dry-run
```

4. **Reprocessar com o portão de prontidão:**

```bash
scripts/ops-cli.sh replay orders.created.inventory-service.dlt --operator "$USER" --reason "postgres back" --ready-url "$(source scripts/lib.sh && management_url inventory-service /actuator/health/readiness)"
```

   O portão é obrigatório na publicação real: sem `--ready-url`, o comando recusa, a não ser que o operador escreva `--skip-ready-check`, e nesse caso imprime um aviso. Esquecer o portão não pode ser uma omissão silenciosa (auditoria de 2026-12-15, D6). No `--dry-run` nenhum dos dois é exigido.

   Use `--record <dlt>:<partição>:<offset>` (pode repetir) para escolher registros específicos.
5. **Acompanhar:** `CONSUMED` significa que o grupo passou do registro; `PARKED_AGAIN` significa que ele falhou de novo e voltou para a DLT com `x-replay-count` incrementado. Confira também o `inventory`: o replay chega a todos os grupos do tópico original, e outro serviço pode ter estacionado o evento na DLT dele.

```bash
scripts/ops-cli.sh status orders.created.inventory-service.dlt
```

6. **Replay em dúvida (`IN_DOUBT`):** acontece quando a execução morreu, ou a publicação teve *timeout*, entre o `STARTED` e a confirmação. Esse registro **não** é republicado às cegas. Sem nenhum outro replay em andamento:

```bash
scripts/ops-cli.sh resolve orders.created.inventory-service.dlt --operator "$USER" --reason "replay run interrupted"
```

   O comando procura no tópico original um registro com `x-replay-of` igual. Se achar, grava `REPLAYED`. Se não achar, grava `FAILED`, e o registro volta a ser elegível.
7. **Auditoria:** a trilha completa fica no tópico `saga.ops.dlt-replays` (365 dias), com operador, motivo, `STARTED`, `REPLAYED` e `FAILED`.

```bash
scripts/ops-cli.sh audit
```

A DLT é só de anexação (14 dias): um registro reprocessado **continua nela**, e `inventory` continua contando-o. O `list` mostra que ele já foi tratado (`ALREADY_REPLAYED`), e o `status` mostra o desfecho.

O que a ferramenta **não** faz:
- republicar um registro em dúvida sem antes resolvê-lo (passo 6);
- reprocessar `CONTRACT` ou `SEMANTIC` (`MANUAL`): é preciso investigar o produtor ou o dado, porque o evento falharia sempre;
- reprocessar um registro já reprocessado;
- reenviar para um tópico que não seja o que dá nome à DLT. O destino vem do cabeçalho `kafka_dlt-original-topic`, que qualquer produtor com escrita na DLT pode definir; se ele não bater com `<origem>.<serviço>.dlt`, a decisão é `MANUAL` (revisão final, achado F5);
- passar de 3 replays do mesmo evento;
- publicar sem operador e sem motivo.
- aceitar argumento que o comando não consome: uma opção digitada errado (`--recrod`, `--dryrun`) é recusada com código 1, antes de conectar ao cluster. Antes, ela era ignorada, e um `replay` de um registro virava o replay do tópico inteiro.

Um replay repetido é seguro de qualquer forma: a Inbox do consumidor descarta o mesmo `eventId`.

## 4. Evento `PARKED` no outbox

Um evento `PARKED` é um que o broker recusou de forma definitiva (por exemplo, registro grande demais ou nome de tópico inválido), ou que esgotou o limite de falhas **não classificadas** (10, contadas à parte das retriáveis em `unclassified_failures`). O relay não insiste.

**Tópico inexistente não vira `PARKED`.** É um erro retriável: o evento volta para `PENDING` com `last_error` = `UnknownTopicOrPartitionException` e é tentado de novo com *backoff*. Quem avisa é `OutboxPublishRetrying` e, depois, `OutboxEventsWaiting`. Cada serviço cria os tópicos que faltam ao iniciar: reinicie o serviço dono do tópico e o evento sai sozinho, sem `outbox-requeue.sh`.

**Atenção:** a publicação respeita a ordem por pedido. Enquanto um evento do agregado não está `SENT`, os eventos **seguintes do mesmo pedido** esperam atrás dele (`OutboxRelay`, condição *head of aggregate*). Um `inventory.reserved` parado em `PARKED` segura, por exemplo, o `inventory.released` da mesma reserva. É intencional (ADR-005), e o WARN de `PARKED` e o *gauge* `saga.outbox.events{status="PARKED"}` avisam. Tratar um `PARKED` é, portanto, urgente.

1. Veja `last_error` na tabela `outbox_events` do serviço.
2. Corrija a causa.
3. Reenfileire:

```bash
scripts/outbox-requeue.sh orders-service <event-id> "record size limit raised"
```

Só `PARKED` vira `PENDING`, com `attempts` e `unclassified_failures` zerados. O relay republica com o **mesmo** `eventId`, e quem já o processou descarta na Inbox.

## 5. Sinais da reconciliação local (o que olhar)

| Sinal | Onde | Significado | Ação |
|---|---|---|---|
| `saga.orders.stalled{status}` e WARN "Order … stalled … waiting for …" | Orders (a cada 1 min; marca `stalled_since` depois de 2 min) | Pedido `PENDING` ou `CANCELLATION_PENDING` sem evidência nova | Procurar o evento faltante nas DLTs (`ops-cli inventory`); o status **não** muda |
| `saga.inventory.reservations.aged` e WARN | Inventory (reserva `RESERVED` há mais de 10 min) | A saga não chegou a um desfecho de pagamento | Ver o pagamento (`GET /api/v1/payments?orderId=`) e as DLTs; **nunca** liberar por idade (D14) |
| `saga.inventory.invariant.violations` e ERROR "INV-13 violated" | Inventory | Saldos e reservas discordam: defeito | Investigar; não há correção automática |
| `saga.payments.unknown`, `saga.payments.manual.review` e WARN | Payments | Pagamento sem resposta definitiva; depois de 30 min, marcado para revisão | Consultar o provedor; o worker continua reconciliando, e **nunca** vira recusa sozinho |
| `saga.payments.overdue`, `saga.payments.expired.leases` e WARN | Payments | Worker parado ou que caiu no meio de uma tentativa | Ver se o serviço está vivo; o próximo worker retoma pela mesma chave |
| `saga.payments.provider.mismatches` e ERROR | Payments (confere cada decisão final uma vez, de forma incremental, só depois de 1 min do commit; depois de um restart, a última hora de novo) | Decisão final que o provedor não confirma, inclusive com **outro valor** | Defeito: investigar manualmente; nada é compensado nem cobrado de novo |
| `saga.payments.provider.unanswered` e WARN "… left the check window without any answer from the provider" | Payments | O provedor não respondeu à conferência; o pagamento é consultado de novo nas execuções seguintes | Se sair da janela sem resposta, conferir manualmente com o provedor |
| `last_error` = `UNCLASSIFIED_PROVIDER_FAILURE` (`GET /api/v1/payments?orderId=`) e alerta `PaymentProviderUnclassifiedFailure` | Payments | Falha do provedor que não é decisão nem *timeout*: pagamento em revisão manual | O detalhe (exceção) está só no log ERROR; nunca há segunda autorização |
| `last_error` = `PROVIDER_AMOUNT_MISMATCH`, `saga.payments.provider.amount.mismatches`, ERROR "Provider amount mismatch" e alerta `PaymentProviderAmountMismatch` | Payments | O provedor tem uma decisão registrada com **outro valor**: pagamento `UNKNOWN` em revisão manual | O log ERROR traz o pagamento e os dois valores; acertar com o provedor. Nada é decidido nem cobrado de novo sozinho |
| `saga.payments.provider.check.lag` e WARN "… left the check window unchecked" | Payments | A conferência das decisões finais não acompanha o volume; o que o WARN cita saiu da janela **sem** ser conferido | Aumentar `saga.payments.reconciliation.check-limit` ou `check-budget` e conferir o intervalo citado com o provedor |
| `saga.outbox.events{status}`, `saga.outbox.oldest.pending.age` e WARN de `PARKED` | Os três | Eventos esperando o broker | Kafka fora: esperar; `PARKED`: ver a seção 4 |
| `saga.dlt.records{topic}` e WARN "new record(s) parked" | Os três | Mensagem estacionada | Seção 3 |

Liveness e readiness **não** usam esses sinais. A readiness considera só o banco: com o Kafka fora, os serviços continuam aceitando comandos e o outbox guarda os eventos. A liveness considera o relay (`outboxRelay`) e os consumidores (`kafkaListeners`): um deles parado por erro fatal da JVM derruba a liveness, porque só um restart do processo o traz de volta.

## 6. Retenção e por que ela não abre brecha para efeito duplicado

| Dado | Retenção | Por que é segura |
|---|---|---|
| `outbox_events` `SENT` | 7 dias (purga em lotes a cada 1 h) | Linhas `SENT` não deduplicam nada: o consumidor deduplica na Inbox. `PENDING`, `IN_FLIGHT` e `PARKED` **nunca** são apagadas |
| DLTs | 14 dias | Janela para o replay |
| `processed_messages` (Inbox) | 30 dias (> 14 dias de DLT + margem) | Cobre o replay de um registro dentro da retenção da DLT. **Não é limite absoluto:** cada volta à DLT começa um novo prazo de 14 dias, e o Kafka apaga por segmento, então um registro pode durar um pouco mais que a retenção. Depois da purga da Inbox, quem impede o efeito duplicado são as decisões de negócio (linha abaixo) |
| Auditoria de replay | 365 dias | Rastreabilidade |
| Decisões de negócio (`UNIQUE(order_id)` em reservas e pagamentos, máquina de estados do pedido) | Para sempre | Mesmo um evento muito antigo, depois da purga da Inbox, cai em `NO_OP`/`ANOMALY` ou bate na constraint: nunca há segunda reserva, compensação ou cobrança |
