# ADR-006 — Inbox transacional e idempotência

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
Com entrega at-least-once, duplicatas e reentregas são comportamento normal. Na referência, o Inventory deduplica consultando a outbox **antes** do lock, o que deixa uma corrida capaz de duplicar reservas (achado I1).

## Problema
Como garantir que eventos repetidos não produzam efeitos repetidos, mesmo com concorrência, reinícios e purga de registros?

## Decisão
Três camadas:
1. **Inbox** `processed_messages` com PK `(consumer_name, event_id)`. O insert é a **primeira** instrução da transação do consumer. Uma violação da PK desfaz a transação, confirma o offset e conta como duplicata.
2. **Constraints de negócio**: `UNIQUE(stock_reservations.order_id)` (incluindo decisões `REJECTED`), `UNIQUE(payments.order_id)` e `UNIQUE(provider_idempotency_key)`.
3. **Transições guardadas** com lock de linha: o resultado é `APPLIED`, `NO_OP` ou `ANOMALY`.

Retenção da Inbox de 30 dias, maior que a soma da retenção da DLT (14 dias) com a margem de replay.

A **idempotência HTTP** é durável no banco (tabela de chaves com fingerprint), na mesma transação do pedido. Repetição devolve o mesmo recurso, e payload diferente devolve `409 Conflict` com código `IDEMPOTENCY_KEY_REUSED` (D6, aprovada).

## Alternativas consideradas
- **`exists()` seguido de insert**: tem corrida (a referência mostra).
- **Deduplicação pela outbox** (como na referência): acopla a idempotência à retenção da outbox (achado I4).
- **Só constraints de negócio**: não cobrem consumidores sem efeito único natural, e geram exceções no lugar de no-ops.
- **Redis para idempotência**: não é durável nem transacional com o banco (ADR-012).

## Consequências
- (+) Deduplicação atômica com o efeito, robusta a concorrência, e funciona igual em MySQL e PostgreSQL.
- (+) Mesmo depois da purga da Inbox, as invariantes continuam valendo.
- (−) Um insert a mais por mensagem, e uma tabela que precisa de purga.

## Trade-offs
Escolhemos defesa em profundidade (três camadas) em vez do mínimo de escrita.

## Riscos
O `consumer_name` mudar entre versões, o que faria tudo ser reprocessado. Mitigação: nome igual ao consumer group, definido em constante e coberto por teste.

## Reavaliar quando
Houver consumidores sem estado (puramente reativos), que podem dispensar a Inbox.

## Nota de implementação (Fase 3, 2026-12-14)
- A Inbox é genérica e fica no `messaging-support` (`JdbcInbox`), como previa o blueprint §12.3. Ela grava `APPLIED` como primeira instrução da transação e lança `DuplicateMessageException` na violação da PK; o serviço traduz para a exceção da sua camada de aplicação (`DuplicateEventException`), a transação é desfeita e o listener confirma o offset sem efeito (contador `inbox.duplicates`).
- `consumer_name` = consumer group `inventory-service.<tópico>`, definido como constante única no listener (`InventoryEventListeners`), que é usada tanto no `@KafkaListener(groupId)` quanto na Inbox.
- Retenção de 30 dias com purga em lotes (`InboxPurgeJob`); a configuração recusa retenção menor ou igual aos 14 dias da DLT.
- **Evidência:** `AbstractJdbcInboxIT` (MySQL e PostgreSQL, incluindo a segunda entrega bloqueada na PK até a primeira terminar), `StockConcurrencyIT.concurrentDeliveriesOfTheSameEventProduceOneEffect` (regressão do achado I1) e `InventoryEventFlowIT.redeliveryAfterAConsumerRestartIsAbsorbedByTheInbox`.
