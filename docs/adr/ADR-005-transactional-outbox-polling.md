# ADR-005 — Transactional Outbox com Polling Publisher

**Status:** Aceito (aprovado em 2026-12-14) · Implementado no Orders (Fase 2) · **Data:** 2026-12-14

## Contexto
Gravar no banco e publicar no Kafka são duas operações sem transação comum. Esse é o problema de *dual write*.

## Problema
Como garantir que toda mudança de negócio confirmada gere o evento correspondente, sem perda e sem publicar eventos de mudanças desfeitas?

## Decisão
1. A mudança de negócio e a linha em `outbox_events` (`id` = `eventId`) são gravadas **na mesma transação local**, nos três serviços.
2. **Polling Publisher** a cada 500 ms, com lote de 50:
   - **claim** em transação curta (`FOR UPDATE SKIP LOCKED`, `IN_FLIGHT` e lease de 60s);
   - **publicação fora da transação** (`delivery.timeout.ms` de 30s, menor que o lease);
   - **finalização condicional** `WHERE id=? AND status='IN_FLIGHT' AND attempts=?`, que funciona como *fencing*.
3. Erros **retriáveis**: backoff exponencial com jitter e teto de 60s, **sem limite de tentativas**. Erros **não retriáveis**: `PARKED`. Erros **não classificados**: 10 falhas **não classificadas** e depois `PARKED` (contadas em `unclassified_failures`, separadas de `attempts`; ver a nota da revisão final).
4. `PARKED` é visível (métrica e alerta) e reenfileirável por runbook. Nunca é apagado.
5. Purga apenas de `SENT` com mais de 7 dias.
6. `traceparent` e `tracestate` são gravados no momento do fato.
7. Ordem por aggregate: garantida pela causalidade dos fluxos da v1. Se surgirem eventos concorrentes do mesmo aggregate, entra uma coluna `aggregate_sequence`.
8. Implementação em módulo técnico compartilhado, se a D4 for aprovada.

## Implementação (Fase 2, 2026-12-14)

O que o código faz hoje e onde difere do texto da decisão. A decisão continua válida; os itens abaixo refinam ou adiam partes dela.

| Item da decisão | Implementação | Estado |
|---|---|---|
| 1. Mesma transação | `OutboxWriter.append` falha se não houver transação ativa | ✅ Validado (MySQL e PostgreSQL) |
| 2. Polling, claim e publicação fora da transação | `OutboxRelay` e `OutboxRelayScheduler` no `messaging-support`. No Orders: `delivery.timeout.ms` 30 s < `send-timeout` do relay 40 s < lease 60 s, e `max.block.ms` 10 s. | ✅ Validado |
| 2. Claim (refinado na revisão da Fase 2) | **Duas consultas ordenadas pelo índice** `(status, next_attempt_at)`: leases expirados e eventos vencidos. A versão anterior (`OR` + `ORDER BY created_at`) fazia *filesort* no MySQL, que travava **todas** as linhas elegíveis antes do `LIMIT`; um relay concorrente não achava nada. | ✅ Validado (`aClaimLocksOnlyTheRowsItReturns`, falhava no MySQL antes da correção) |
| 2. Orçamento do ciclo (refinado) | O prazo `send-timeout` começa **antes** dos envios, e o lote para no primeiro erro síncrono retriável (ex.: sem metadados do broker). Antes, 50 registros × `max.block.ms` podiam passar do lease e causar publicação duplicada por dois relays. | ✅ Validado (`aSynchronousSendFailureEndsTheCycleWithoutBlockingOnEveryRecord`) |
| 2. Fencing | **Refinado:** a finalização exige `status='IN_FLIGHT' AND lease_owner=? AND attempts=?`. O `lease_owner` torna explícito qual relay detém o lease. | ✅ Validado (teste de relay antigo) |
| 3. Classificação e backoff | `PublishFailureClassifier`. **Refinado:** `PARKED` só para problemas **do registro** (tamanho, serialização, nome de tópico inválido). Autenticação, **autorização**, versão incompatível e interrupção agora são retriáveis: afetam todos os registros, e estacioná-los estacionaria o backlog inteiro (o blueprint §12.1 listava autorização como não retriável; esta é a mudança registrada). Backoff `min(1 s × 2^n + jitter, 60 s)`, agora respeitando o teto. | ✅ Validado |
| 2. Agendador (revisão da Fase 2) | `RuntimeException` num ciclo: log e nova tentativa. `Error` da JVM: log com stack trace, relay parado (o erro é repropagado, sem `catch (Throwable)`), health `outboxRelay` DOWN; o Orders inclui esse componente no grupo de *liveness*. Um lote cheio sem progresso espera o próximo ciclo em vez de girar. | ✅ Validado (`OutboxRelaySchedulerTest`, inclusive com teste de mutação) |
| 4. `PARKED` visível e reenfileirável | Visível com `last_error`; *gauge* `saga_outbox_events{status="PARKED"}` e alerta `OutboxEventParked` (Fase 6); reenfileiramento por `scripts/outbox-requeue.sh` (Fase 5) | ✅ |
| 5. Purga de `SENT` | **Adiada** para a Fase 5 (PEND-F2-04) | ⚪ |
| 6. `traceparent` | Desde a Fase 6, `OutboxWriter` grava o contexto do span ativo e o relay publica num span filho dele, com um único header `traceparent` ([ADR-010](ADR-010-distributed-observability.md)) | ✅ |
| 7. Ordem por aggregate | O claim ignora um evento enquanto houver evento anterior não enviado do mesmo `aggregate_id` (`NOT EXISTS`), além da chave Kafka = `orderId`. **Limites:** a ordem segue o `created_at` do relógio de quem gravou, então instâncias com relógios divergentes poderiam inverter eventos do mesmo agregado gravados quase juntos (não ocorre na Fase 2: um evento por pedido). Um evento `PARKED` bloqueia os eventos seguintes do mesmo agregado até ser reenfileirado (*head-of-line*), o que é intencional para não publicar fora de ordem. `aggregate_sequence` fica para quando houver eventos concorrentes do mesmo agregado. | ✅ Validado (com limites documentados) |
| 8. Módulo compartilhado | D4 aprovada; implementado no `messaging-support`, sem domínio (ArchUnit) | ✅ |

Evidências: [phase-2.md](../testing/evidence/phase-2.md) e [orders-service.md §3](../architecture/orders-service.md#3-outbox-relay--estados-e-garantias).

## Alternativas consideradas
- **CDC com Debezium**: latência menor e sem polling, mas acrescenta Kafka Connect e Debezium (muita memória para 4 GB) e mais operação. Fica como evolução.
- **Publicar direto no Kafka depois do commit**: perde o evento se o processo cair entre o commit e o envio.
- **Kafka transactions + "chained" transaction manager**: não é atômico de verdade com o banco (*best effort 1PC*).
- **Relay em uma única transação longa** (como no Inventory da referência): segura locks durante I/O de rede.

## Consequências
- (+) Nenhuma perda de evento depois do commit, e as APIs continuam funcionando com o Kafka fora.
- (−) Pode haver duplicatas (por exemplo, *ack* recebido e queda antes de marcar `SENT`), então os consumidores precisam ser idempotentes.
- (−) A latência adicional é de até um intervalo de polling por salto.
- (−) Escrita extra no banco e uma tabela que cresce, mitigada pela purga.

## Trade-offs
Escolhemos simplicidade operacional (polling) em vez de latência mínima (CDC).

## Riscos
- Lease mal dimensionado gerando publicação concorrente: mitigado pela relação entre `delivery.timeout.ms` e lease e pelos consumidores idempotentes.
- A tabela de outbox virar gargalo em volume alto, como aponta fidelissauro.dev/cqrs. Irrelevante na escala da demo.

## Reavaliar quando
A vazão exigir latência abaixo do intervalo de polling, ou o polling pesar no banco: aí avaliar Debezium.

## Referências
fidelissauro.dev/saga-pattern ("Problemas de Dual Write", "Outbox Pattern e CDC"); fidelissauro.dev/cqrs ("Pattern de Dual-Write", "Outbox Pattern").

## Nota de implementação (Fase 5, 2026-12-15)
- **Item 5 (purga de `SENT`), PEND-F2-04:** `OutboxMaintenance.purgeSentBefore` apaga, em lotes de 500 a cada 1 h, só linhas `SENT` com `published_at` anterior à retenção (`saga.messaging.outbox.maintenance.sent-retention`, 7 dias). `PENDING`, `IN_FLIGHT` e `PARKED` nunca são apagadas; o teste `thePurgeDeletesOnlyOldSentRowsAndNeverAnUnpublishedOrParkedEvent` roda em MySQL e PostgreSQL. A purga não enfraquece a deduplicação: quem deduplica é a Inbox do consumidor (ADR-006), não o outbox do produtor.
- **Item 4 (`PARKED` reenfileirável), PEND-F2-05:** `scripts/outbox-requeue.sh <serviço> <event-id> "<motivo>"` muda só uma linha `PARKED` para `PENDING`, com o motivo validado e registrado em `last_error`. O relay republica com o **mesmo** `eventId`. Procedimento em [dlt-runbook.md §4](../operations/dlt-runbook.md#4-evento-parked-no-outbox).
- **Sinais:** *gauges* `saga.outbox.events{status}` e `saga.outbox.oldest.pending.age`, e WARN quando houver `PARKED`. A exposição por Prometheus e os alertas ficam na Fase 6.

## Nota da revisão final (2026-12-15)

- **Limite das falhas não classificadas (achado M1):** o relay comparava o limite com `attempts`, que também conta falhas retriáveis e retomadas de *lease*. Depois de uma queda do broker de poucos minutos, a primeira falha não classificada (um *producer* fechado, por exemplo) já estacionava o evento como `PARKED`. Pela regra de ordem por agregado, isso bloqueava os eventos seguintes do mesmo pedido até a intervenção de um operador.
  - A coluna `unclassified_failures` (migrations orders 0007, inventory 0008, payments 0009) conta só as falhas não classificadas, e é ela que o limite compara.
  - O `scripts/outbox-requeue.sh` zera a coluna junto com `attempts`.
  - Teste: `AbstractOutboxRelayIT.anUnclassifiedFailureAfterALongOutageIsRetriedUntilItsOwnLimit`, em MySQL e PostgreSQL. Ele falhava antes da correção.
- **E2E-15 de ponta a ponta:** `ReliabilityIT.aRelayThatDiedAfterTheBrokerAckRepublishesAndTheSagaIgnoresTheDuplicate` deixa a linha do outbox no estado exato de um relay morto depois do *ack* e antes do `SENT`: `IN_FLIGHT`, *lease* de outro dono vencido, evento já no Kafka. O relay vivo republica com o mesmo `eventId`, e a Inbox descarta a duplicata. Nenhum ponto de falha injetável foi adicionado ao código de produção.
