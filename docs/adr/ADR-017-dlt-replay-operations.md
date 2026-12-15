# ADR-017 — Recuperação de mensagens estacionadas nas DLTs (replay auditado)

**Status:** Aceito (Fase 5, 2026-12-15; detalha o item 2 do [ADR-014](ADR-014-timeouts-retries-reconciliation.md), que previa "replay por script idempotente") · **Data:** 2026-12-15

## Contexto
Cada consumidor tenta de novo um erro técnico em memória, com backoff de 1 s a 30 s e 8 entregas (~91 s), e depois publica a mensagem em `<tópico>.<serviço>.dlt` (ADR-014). Esse tempo é um **limite de tentativas, não uma garantia de recuperação**:
- se o banco ficar fora por mais de ~91 s, o evento termina na DLT;
- quando o banco volta, **nada o reprocessa sozinho**;
- o pedido fica `PENDING` para sempre.

Isso foi observado de verdade no `ReliabilityIT`: o PostgreSQL foi congelado, o `orders.created` foi para a DLT e continuou lá depois que o banco voltou.

## Problema
Como devolver ao fluxo uma mensagem estacionada, depois que a causa foi corrigida, sem:
- duplicar efeitos (reserva, cobrança, compensação);
- entrar em loop de replay;
- reprocessar mensagens que nunca vão passar;
- expor uma porta administrativa sem autenticação?

## Decisão
1. **Ferramenta de operador `ops-cli`** (módulo Maven próprio, Java puro com `kafka-clients`):
   - comandos `inventory`, `list`, `replay` (com `--dry-run`), `status` e `audit`;
   - fala só com o Kafka, sem endpoint HTTP e sem código dos serviços;
   - o controle de acesso é o mesmo do broker (na v1, a rede local, ADR-015).
2. **Replay preserva a identidade do evento:**
   - republica no tópico original o mesmo `key` (`orderId`: a mesma partição enquanto o número de partições do tópico não mudar; todos os eventos da saga têm key) e o mesmo `value` (mesmos `eventId`, `correlationId`, `causationId` e `schemaVersion`), com os headers originais;
   - remove os diagnósticos `kafka_dlt-*` e `x-error-category` e os `x-replay-*` de um replay anterior (que são regravados);
   - acrescenta `x-replay-of` (coordenadas na DLT), `x-replay-count`, `x-replayed-by` e `x-replayed-at`.
3. **Elegibilidade:**
   - só `TECHNICAL` com tópico de origem conhecido entra em replay;
   - `CONTRACT` e `SEMANTIC` falham sempre do mesmo jeito: ficam para investigação manual e **nunca** são reprocessados pela ferramenta.
4. **Sem loop:**
   - um registro já reprocessado (segundo a auditoria) não é reprocessado de novo;
   - um evento que volta para a DLT carrega `x-replay-count`; a partir de 3 replays vira manual.
5. **Portão de prontidão:** `--ready-url` exige `200` da readiness do serviço consumidor antes de publicar. "Sem resposta" também conta como "não pronto".
6. **Auditoria durável** no tópico `saga.ops.dlt-replays` (1 partição, 365 dias):
   - `STARTED` antes de publicar e `REPLAYED` depois do ack do broker. `FAILED` só quando o broker recusou o registro de forma definitiva (por exemplo, registro grande demais ou sem autorização), ou seja, quando ele certamente não foi gravado;
   - *timeout* ou erro retriável na publicação, ou falha ao gravar o `REPLAYED`, deixam o `STARTED` sem desfecho: o registro fica **em dúvida** (`IN_DOUBT`), e não `FAILED`, porque a publicação pode ter acontecido;
   - toda linha registra operador e motivo, que são obrigatórios;
   - um `STARTED` sem desfecho fica "em dúvida" e não é reprocessado às cegas. O comando `resolve` procura no tópico original um registro com `x-replay-of` igual: se achar, grava `REPLAYED`; se não, grava `FAILED`, e o registro volta a ser elegível;
   - antes de cada `STARTED` a auditoria é relida, o que reduz (mas não elimina) a janela de dois operadores reprocessando o mesmo registro ao mesmo tempo. Se isso acontecer, a Inbox descarta a segunda cópia.
7. **Acompanhamento:** `status` informa, para cada replay, se ele foi:
   - `CONSUMED`: o grupo original confirmou o offset depois do registro;
   - `PARKED_AGAIN`: um novo registro na DLT tem `x-replay-of` igual a ele;
   - `WAITING`, `IN_DOUBT` ou `FAILED`.
8. **A idempotência continua sendo do consumidor.** A Inbox deduplica por `eventId`, e as constraints de negócio (`UNIQUE(order_id)` de reservas e pagamentos, máquinas de estado) protegem mesmo depois da purga da Inbox. Por isso um replay repetido, ou um replay que também chega a outro grupo do mesmo tópico (por exemplo, `payments.denied` é lido por Orders e Inventory), não produz efeito duplicado.

## Alternativas consideradas
- **Replay automático agendado:** transforma a DLT num retry infinito e esconde falhas permanentes. Rejeitado.
- **Endpoint administrativo HTTP nos serviços:** exigiria autenticação e autorização, que a v1 não tem (ADR-015). Rejeitado nesta fase.
- **Tópicos de retry não bloqueantes do Spring Kafka** (`@RetryableTopic`): mudam a ordem por pedido e multiplicam tópicos. Não resolvem o caso "o banco voltou depois do último retry". Rejeitado.
- **Aumentar o número de tentativas:** só adia o problema e segura a partição por mais tempo. Rejeitado (a política de 8 entregas não muda).
- **Script de shell com `kafka-console-*`:** não preserva headers binários com segurança nem audita. Rejeitado.

## Consequências
- (+) O caminho "falha prolongada → DLT → correção → replay → saga concluída" fica **provado** (`ReliabilityIT`), com efeito único e trilha de auditoria.
- (+) Mensagens inválidas ficam disponíveis para análise, sem loop.
- (−) A recuperação depois da DLT é **manual** (operador), por desenho. O sistema não a declara automática.
- (−) O evento reprocessado chega depois de eventos mais novos do mesmo pedido. As máquinas de estado já tratam chegadas fora de ordem (`NO_OP` e `ANOMALY`).

## Riscos
- Um operador que ignore o portão de prontidão manda o evento de volta para a DLT. Ele volta como `PARKED_AGAIN`, com `x-replay-count` incrementado, e o limite de 3 encerra o ciclo.
- Sem autenticação no broker (v1), quem alcança o Kafka pode usar a ferramenta. Em produção, seriam necessárias ACLs/SASL e um usuário próprio para operação.

## Reavaliar quando
Houver autenticação na plataforma (endpoint administrativo protegido), volume que exija replay em lote com taxa limitada, ou um Schema Registry.

## Referências
[ADR-006](ADR-006-transactional-inbox-idempotency.md) · [ADR-014](ADR-014-timeouts-retries-reconciliation.md) · [ADR-015](ADR-015-security-and-isolation.md) · [Runbook das DLTs](../operations/dlt-runbook.md) · `ops-cli/` · `e2e-tests/.../ReliabilityIT.java`

## Nota da revisão independente (Fase 5, 2026-12-15)
A revisão encontrou um caminho em que um replay publicado podia ser auditado como `FAILED` (*timeout* da espera, ou falha ao gravar o `REPLAYED` dentro do mesmo `try`) e, portanto, voltar a ser elegível. Isso foi corrigido com o desfecho `IN_DOUBT` e o comando `resolve`, com testes em `DltReplayerIT.aReplayLeftInDoubtIsNeverRepublishedBlindlyAndIsSettledFromTheOriginalTopic`. Mesmo antes da correção, não havia efeito de negócio duplicado: a Inbox e as constraints de negócio absorvem a cópia.

**Riscos residuais aceitos:**
- O replay chega a **todos** os grupos do tópico original. Um `payments.denied` reprocessado também chega ao Inventory, que o descarta pela Inbox; se ele falhar ali, o registro estaciona na DLT do Inventory, e o `status` da DLT de origem não mostra isso. Por isso o `inventory` deve ser conferido depois de um replay.
- O tópico de auditoria tem fator de replicação 1 (o ambiente tem um broker). Se ele se perder, todo registro parece nunca reprocessado; a Inbox continua impedindo o efeito duplicado.
- Em `status`, um registro que volta para a DLT entre a leitura da DLT e a dos offsets pode aparecer como `CONSUMED` por uma execução. A execução seguinte mostra `PARKED_AGAIN`.

## Nota da revisão final, PR 2 (2026-12-15)

- **Destino do replay validado (achado A-F5):** o tópico de destino vinha só do cabeçalho `kafka_dlt-original-topic`, que qualquer produtor com escrita na DLT pode definir.
  - A política agora exige que esse cabeçalho seja o tópico que dá nome à DLT (`<origem>.<serviço>.dlt`). Uma divergência vai para tratamento manual e nunca é reenviada.
  - Teste: `ReplayPolicyTest.aForgedOriginHeaderCannotRedirectTheReplayToAnotherTopic`.
- **Fronteira da ferramenta (achado D1):** `OpsCliArchitectureTest` restringe o `ops-cli` ao JDK, ao cliente Kafka, ao Jackson e ao SLF4J, sem `java.sql` e sem código dos serviços. Assim, todo replay passa pelo tópico, pela Inbox e pelo caso de uso.
