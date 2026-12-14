# ADR-014 — Timeouts, retries, DLT e reconciliação

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
Falhas técnicas, de contrato e de negócio exigem tratamentos diferentes. Na referência, consumers pulam mensagens com falha (achado O1), não há DLQ e não há reconciliação.

## Problema
Como recuperar falhas sem loops infinitos descontrolados, sem perder mensagens e sem criar um orquestrador disfarçado?

## Decisão
1. **Classificação de erros no consumer:**
   - **negócio** (não é erro): evento de resultado, `NO_OP` ou `ANOMALY`;
   - **técnico recuperável**: retry **bloqueante** (`DefaultErrorHandler`), backoff exponencial de 1s a 30s com jitter, até 8 tentativas (cerca de 3 min), depois DLT;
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
