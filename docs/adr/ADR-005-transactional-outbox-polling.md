# ADR-005 — Transactional Outbox com Polling Publisher

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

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
3. Erros **retriáveis**: backoff exponencial com jitter e teto de 60s, **sem limite de tentativas**. Erros **não retriáveis**: `PARKED`. Erros **não classificados**: 10 tentativas e depois `PARKED`.
4. `PARKED` é visível (métrica e alerta) e reenfileirável por runbook. Nunca é apagado.
5. Purga apenas de `SENT` com mais de 7 dias.
6. `traceparent` e `tracestate` são gravados no momento do fato.
7. Ordem por aggregate: garantida pela causalidade dos fluxos da v1. Se surgirem eventos concorrentes do mesmo aggregate, entra uma coluna `aggregate_sequence`.
8. Implementação em módulo técnico compartilhado, se a D4 for aprovada.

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
