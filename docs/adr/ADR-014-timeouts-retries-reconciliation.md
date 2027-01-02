# ADR-014 — Timeouts, retries, DLT e reconciliação

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
Falhas técnicas, de contrato e de negócio exigem tratamentos diferentes. Na referência, consumers pulam mensagens com falha (achado O1), não há DLQ e não há reconciliação.

## Problema
Como recuperar falhas sem loops infinitos descontrolados, sem perder mensagens e sem criar um orquestrador disfarçado?

## Decisão
1. **Classificação de erros no consumer:**
   - **negócio** (não é erro): evento de resultado, `NO_OP` ou `ANOMALY`;
   - **técnico recuperável**: retry **bloqueante** (`DefaultErrorHandler`), backoff exponencial de 1s a 30s com jitter, até 8 tentativas (cerca de 1,5 min de espera; a estimativa original de "3 min" estava errada, ver nota da Fase 3), depois DLT;
   - **contrato** ou **semântico impossível**: sem retry, DLT imediata.
2. **DLT** por assinatura (`<tópico>.<serviço>.dlt`), com headers de origem e `x-error-category`. Se a publicação na DLT falhar, o offset não é confirmado. Replay por script idempotente (Fase 5). DLT **não** significa compensação.
3. **Relay:** retriável sem limite, com teto de 60s; não retriável vai para `PARKED` (ADR-005).
4. **Timeouts por etapa** (padrões locais e configuráveis): provedor 2s; *lock* 2s; publicação 30s; saga "parada" a partir de 2 min.
5. **Reconciliação local** em cada serviço, só sobre o próprio estado:
   - Orders marca `PENDING` e `CANCELLATION_PENDING` antigos (`stalled_since`) e **não muda o estado**;
   - Inventory marca `RESERVED` antigo, **não libera**, e verifica INV-13;
   - Payments processa `PENDING`, `PROCESSING` com lease expirado e `UNKNOWN` com backoff de 5s a 5 min, e marca revisão manual após 30 min;
   - todos expõem gauges de outbox (idade, `PARKED`) e contadores de DLT.
6. **Prazo excedido nunca gera cancelamento irreversível automático.**

## Alternativas consideradas
- **Retry não bloqueante (`@RetryableTopic`):** quebra a ordem por chave e cria vários tópicos de retry.
- **Retry infinito no consumer:** não pula mensagens, mas para a partição indefinidamente e contraria o prompt. Fica como D13, com a opção de "pausar o container" no lugar da DLT.
- **Timeout que cancela o pedido:** viola INV-09 e pode cancelar um pedido pago.
- **Reconciliação central:** seria um orquestrador disfarçado.

## Consequências
- (+) Nenhuma perda silenciosa, falhas visíveis e recuperação automática do que é transitório.
- (−) Em falha longa de banco, mensagens válidas vão para a DLT e exigem replay (procedimento documentado).
- (−) Sagas podem ficar paradas à espera de intervenção (com visibilidade).

## Trade-offs
Escolhemos segurança (nunca decidir sem evidência) em vez de conclusão automática.

## Riscos
Esquecer mensagens na DLT. Mitigação: alerta para `dlt_messages_total` acima de 0 e runbook.

## Reavaliar quando
O volume de DLT em indisponibilidades se mostrar operacionalmente caro: aí considerar pausar o container (D13) ou um *circuit breaker* de consumo.

## Referências
fidelissauro.dev/mensageria-eventos-streaming (DLQ como post-mortem e monitoramento do volume de DLQ); fidelissauro.dev/saga-pattern ("Mecanismos de Reinicialização de Saga").

## Nota de implementação (Fase 3, 2026-12-14)
Os itens 1 e 2 (classificação no consumer e DLT) foram implementados na Fase 3, antes do previsto (Fase 5), porque sem eles o `DefaultErrorHandler` padrão do Spring Kafka registraria o erro em log e **descartaria** a mensagem depois de 10 tentativas, ou seja, perda silenciosa (o achado O1 da referência).
- `DeadLetterErrorHandlers` (`messaging-support`): `ExponentialBackOff` de 1s a 30s com jitter de 500ms e **8 entregas no total** (7 retries), `DeadLetterPublishingRecoverer` para `<tópico>.<serviço>.dlt` com o header `x-error-category` (`TECHNICAL`, `CONTRACT` ou `SEMANTIC`) e `failIfSendResultIsError`, de modo que uma falha ao escrever a DLT não confirma o offset.
- Cada serviço declara as próprias DLTs (1 partição, 14 dias) e informa quais exceções são de contrato ou semânticas (no Inventory: `KafkaConsumerConfiguration`).
- **Correção de estimativa:** 8 entregas com backoff de 1s a 30s somam 1+2+4+8+16+30+30 = 91s de espera (cerca de 1,5 min, mais o jitter), não "3 min" como dizia o texto original. A política aprovada (8 entregas, teto de 30s) não mudou. Consequência registrada: uma indisponibilidade do banco maior que ~1,5 min manda para a DLT os registros que estavam em retry; o replay (Fase 5) é seguro por causa da idempotência.
- **Falha ao escrever a DLT:** o registro volta, mas só depois de uma pausa igual ao `max-interval` (30s). Sem ela, um erro classificado (que não tem backoff) com a DLT recusando a escrita faria o consumer girar sem parar, abrindo uma transação por volta.
- Continuam na Fase 5: replay da DLT, reconciliações, `dlt_messages_total` e alertas.
- **Evidência:** `DeadLetterErrorHandlersIT` (Kafka real sem auto-criação de tópicos) e `InventoryEventFlowIT` (DLT de contrato e semântica no serviço).

## Nota de implementação (Fase 4, 2026-12-14)
- **Consumers do Orders e do Payments** usam a mesma política da Fase 3 (`DeadLetterErrorHandlers`): 4 DLTs no Orders (`<tópico>.orders-service.dlt`) e 1 no Payments (`inventory.reserved.payments-service.dlt`). Contrato: `InvalidEventException` e `DomainValidationException`. Semântico: pedido inexistente (`OrderNotFoundException`) no Orders.
- **Lock no MySQL:** `innodb_lock_wait_timeout = 2` por conexão no Orders e no Payments (item 4, "*lock* 2s"). O erro 1205 vira `CannotAcquireLockException` (`sql-error-codes.xml`) e é retentado como erro técnico.
- **Reconciliação do Payments (item 5):** implementada na Fase 4 porque é parte do pagamento seguro, não um extra. `PENDING`, `PROCESSING` com lease vencido e `UNKNOWN` vencido são retomados pelo worker; `UNKNOWN` usa 5s → 5 min e é sinalizado para revisão manual depois de 30 min, **sem** mudar de estado.
- **Continuam na Fase 5:** reconciliação do Orders (`stalled_since`) e do Inventory (reservas antigas), replay das DLTs, painel e runbook de revisão manual, métricas e alertas.

## Nota de implementação (Fase 5, 2026-12-15)
- **Os ~91 s são um limite de tentativas, não garantia de recuperação.** Isso foi demonstrado em `ReliabilityIT.anOutageLongerThanTheRetryBudget…`: com o PostgreSQL congelado além do limite, o `orders.created` vai para a DLT e **continua lá** depois que o banco volta. A recuperação é o replay manual e auditado ([ADR-017](ADR-017-dlt-replay-operations.md)). A política de retry **não** foi alterada nem aumentada. Na demonstração com a política de produção (`scripts/demo-long-outage.sh`), o evento chegou à DLT 171 s depois do pedido: os 91 s são só as esperas entre tentativas, e cada tentativa também espera o banco antes de falhar.
- **Limites de tempo nas conexões de banco (F5-D01):** sem `socketTimeout`, uma leitura presa numa partição de rede (pacotes perdidos) não tem limite, e a conexão fica presa até o *keepalive* do sistema. Agora: `socketTimeout` 30 s (MySQL e PostgreSQL, configurável) e `connectTimeout` 5 s. A execução do `ReliabilityIT` mostrou um segundo problema: com o banco congelado (`docker pause`), o `POST` respondia `503`, mas só depois de cerca de 10 s (validação da conexão com o padrão de 5 s do Hikari, mais 5 s de espera do pool), no limite do *timeout* de um cliente típico. O `validation-timeout` passou para 2 s. O limite real depende de onde a requisição está quando o banco congela: esperando vaga no pool, recebe `503` em até 5 s (`connection-timeout`); se já tem uma conexão e a consulta congela no meio, o limite é o `socketTimeout` mais a espera do pool, **até cerca de 35 s em produção** (no E2E, com `socketTimeout` de 5 s, foi observado cerca de 10 s). É limitado, mas não é rápido: baixar o `socketTimeout` exige cuidado com migrations longas, e fica para uma decisão com medida de capacidade (PEND-F2-06).
- **Reconciliação local (itens de reconciliação):** jobs por serviço que **só diagnosticam**. Orders marca `stalled_since` (sem mudar o status), Inventory aponta reservas antigas e verifica INV-13 (sem liberar estoque), e Payments conta `UNKNOWN`, revisão manual, atrasos, *leases* vencidos e divergências com o provedor (sem mudar nada). Sinais e ações em [dlt-runbook.md §5](../operations/dlt-runbook.md#5-sinais-da-reconciliação-local-o-que-olhar). Nenhum job cancela, compensa ou recusa por tempo (D14 e a regra financeira de `UNKNOWN`).
- **Entregues na Fase 6:** exposição das métricas por Prometheus, alertas (`OrdersStalled`, `PaymentsUnknown`, `PaymentsManualReview`, `ReconciliationFailing`, `DeadLetterRecordsRetained`) e painéis ([observability.md](../operations/observability.md)).

## Nota da revisão final (2026-12-15)

- **Violação de integridade é `SEMANTIC` (achado L3):** um CHECK, NOT NULL ou chave estrangeira violado num consumidor é determinístico. Antes, era retentado durante todo o *backoff* (cerca de 91 s bloqueando a partição) e ia para a DLT como `TECHNICAL`, que o `ops-cli` oferece para replay.
  - O `DeadLetterErrorHandlers` classifica `DataIntegrityViolationException` como `SEMANTIC` por padrão. A exceção é a `DuplicateKeyException`: ela é a perdedora de uma inserção concorrente, que o *retry* resolve (`ReservationAlreadyExistsException` do Inventory).
  - Teste: `DeadLetterErrorHandlersIT.anIntegrityViolationIsSemanticAtOnceButADuplicateKeyIsRetried`, com broker real.
- **Conferência incremental com o provedor (PEND-F5-01):** antes, a reconciliação do Payments consultava a cada minuto todos os finalizados da última hora e lia sempre os 200 mais antigos. Com mais de 200 finalizados numa hora, os mais novos **nunca** eram conferidos.
  - Agora ela lê em ordem `(finalized_at, id)` a partir de um *checkpoint* em memória (paginação *keyset*, índice da migration payments 0008) e confere cada pagamento **uma vez**. Um pagamento que o provedor não respondeu fica à parte e é consultado de novo nas execuções seguintes, sem segurar os demais ([ADR-009](ADR-009-simulated-payment-provider.md), achado A-F4).
  - Depois de um restart, a última janela é conferida mais uma vez. Uma divergência continua no relatório e no *gauge* enquanto o pagamento estiver dentro da janela.
- **Reconciliação do Orders sem bloquear consumidores (achado M2):** a consulta única `status IN (...) ORDER BY updated_at ... FOR UPDATE` não usava o índice para a ordem. Medido no MySQL 8.4.13 com 3.000 pedidos: devolvia 100 linhas e travava **2.881** até o commit.
  - Agora os candidatos são lidos sem *lock*, com uma consulta por status ordenada pelo índice. Cada pedido é travado por id com `SKIP LOCKED`, reconferido e marcado numa transação curta.
