# ADR-009 — Provedor de pagamento simulado

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
Não haverá movimentação real de dinheiro. Mesmo assim, o projeto precisa demonstrar timeout, resposta perdida, indisponibilidade, reentrega e reconciliação de forma determinística.

## Problema
Como simular um provedor externo de modo realista e testável, sem manter transação aberta durante a chamada?

## Decisão
1. **Porta `PaymentProviderPort`** com `authorize(req{idempotencyKey,...})` e `status(idempotencyKey)`.
2. **Adapter `SimulatedPaymentProvider`** in-process, com **estado próprio e durável** (`sim_provider_transactions`) gravado em transação separada. Ele representa o "lado do provedor" e sobrevive a reinícios.
3. **Idempotência no provedor:** a mesma chave devolve o mesmo resultado e não cria nova cobrança. `provider_idempotency_key = paymentId`.
4. **Processamento em duas etapas:**
   - o consumer de `inventory.reserved` grava apenas Inbox e `Payment(PENDING)`;
   - um **worker** (polling a cada 1s, D12) faz claim com lease, chama o provedor **sem transação aberta**, grava `payment_attempts` e finaliza com resultado e outbox em transação curta e condicional.
5. **Resultados:** aprovado → `AUTHORIZED`; recusa definitiva → `DENIED`; timeout, erro técnico ou lease expirado → `UNKNOWN`, depois reconciliação (consulta status; `NOT_FOUND` → reenvio com a mesma chave). Revisão manual após 30 min.
6. **Regras de negócio da demo** (configuráveis): `CREDIT_CARD` acima do limite (por exemplo, R$ 1.000,00) → `DENIED (AMOUNT_LIMIT_EXCEEDED)`; `PIX` → aprovado.
7. **Injeção de falhas** (D11), apenas nos perfis `demo` e `test`, selecionada pelo prefixo do `customerId`:
   - `sim-decline-*` → `DENIED (CARD_DECLINED)`;
   - `sim-timeout-*` → o provedor **registra a aprovação** e lança timeout (resposta perdida);
   - `sim-unavailable-*` → as N primeiras chamadas falham **sem registro**, depois aprova.
   - `sim-bug-*` → aprova e registra, depois a chamada falha com uma exceção **não classificada** (revisão final, PEND-AUD-01).
8. Nenhum resultado aleatório nos testes automatizados.

## Alternativas consideradas
- **Simulador em container separado** (WireMock ou stub HTTP): mais realista na rede, mas é mais um container em 4 GB.
- **Simulador em memória**: perde o estado ao reiniciar, e o teste de resposta perdida deixa de fazer sentido.
- **Decisão síncrona dentro do consumer** (como na referência): não modela incerteza.
- **Valores mágicos (como cartões de teste)**: possível, mas o `customerId` deixa a demo mais legível.

## Consequências
- (+) Demonstra incerteza real (INV-09), sem cobrança duplicada e com recuperação automática.
- (−) Mais estados e um worker a mais.
- (−) A latência inclui o intervalo de polling do worker.
- (−) A tabela do simulador mora no mesmo banco, o que é aceitável só porque está claramente identificada como "sistema externo simulado".

## Trade-offs
Mais complexidade no Payments em troca de semântica correta de incerteza.

## Riscos
Provedores reais diferem na semântica de idempotência e de consulta de status. Esta é uma limitação documentada: um adapter real precisaria de contrato específico.

## Reavaliar quando
Houver integração com um provedor real (sandbox).

## Nota de implementação (Fase 4, 2026-12-14)
A decisão foi implementada sem mudança de direção. Detalhes e diagramas: [payments-service.md](../architecture/payments-service.md).
- **Itens 1 a 5:** `PaymentProviderPort` (`authorize`, `status`), `SimulatedPaymentProvider` com `sim_provider_transactions` gravada em transação própria (`REQUIRES_NEW`), `provider_idempotency_key = paymentId` (`UNIQUE`), consumer que só grava Inbox + `Payment(PENDING)`, e worker (`PaymentWorker` → `ProcessPaymentsUseCase`) com claim `FOR UPDATE SKIP LOCKED`, lease de 30s, chamada ao provedor fora de transação e finalização com *fencing* por `attempt_count`.
- **Item 7, um cenário a mais:** `sim-timeout-decline-*` (recusa registrada e resposta perdida). Ele prova o caminho simétrico ao `sim-timeout-*`: uma resposta perdida de **recusa** também é recuperada por consulta e só então compensa, nunca é tratada como aprovação nem como recusa sem evidência.
- **Item 7, perfis:** os prefixos só valem com `saga.payments.simulator.scenarios-enabled=true`, definido apenas em `application-demo.yml` e no `application-test.yml` do classpath de teste (nunca empacotado). Ligar a propriedade fora desses perfis impede a inicialização do serviço.
- **Revisão independente (achados R4-02, R4-03, R4-07, R4-08 e R4-10):** o claim deixou de priorizar `PENDING` sobre `UNKNOWN` (fila única por `next_attempt_at`, para não deixar `UNKNOWN` sem vez); o worker não chama o provedor se o lease do item já venceu e isola a falha de um item do resto do lote; as gravações exigem o estado e o `attempt_count` esperados no próprio `UPDATE`; uma resposta atrasada que contradiz a decisão final é reportada como anomalia; e o simulador recusa a mesma chave com outro valor, como um provedor real.
- **Timeout do provedor (ADR-014, item 4):** o simulador roda no mesmo processo e não tem latência de rede, então o "timeout de 2s" é representado pela exceção de chamada incerta (`ProviderCallException`). Um adapter HTTP real precisaria configurar o timeout do cliente.
- **Evidência:** `PaymentFlowIT` (9), `PaymentWorkerIT` (4), `PaymentTest` e `PaymentUseCasesTest`, e de ponta a ponta `SagaResilienceIT` (`e2e10…`, provedor indisponível) — ver [phase-4.md](../testing/evidence/phase-4.md).

## Nota da revisão final (2026-12-15)

- **Falha não classificada do provedor (PEND-AUD-01):** antes, uma exceção que não fosse `ProviderCallException` (um defeito, uma resposta inesperada) escapava do worker. O pagamento ficava `PROCESSING` e era retomado a cada *lease* de 30 s, para sempre, sem *backoff* e sem revisão manual.
  - Como o provedor pode ter decidido antes de falhar, o resultado agora é `AttemptResult.Failed`: o pagamento vai para `UNKNOWN` (nunca `DENIED`) e é **marcado para revisão manual na hora**.
  - Ele segue o *backoff* de qualquer `UNKNOWN` e é reconciliado pela consulta de status com a **mesma chave**, então nunca há segunda autorização.
  - O critério P7-01 pedia "no máximo N retomadas, depois revisão manual". A correção é mais estrita: nenhuma retomada antes da revisão, e *backoff* exponencial em vez de uma tentativa por *lease*.
  - Testes: `PaymentUseCasesTest` (dois falhavam antes) e `PaymentFlowIT` com o cenário `sim-bug-`.
- **Lote do worker (achado F5):** uma falha ao gravar o resultado de um *attempt* fazia o worker perder o resumo dos outros, inclusive o contador `saga.anomalies` de um `CONTRADICTED`. A falha agora é uma `AttemptsFailedException` que carrega os *attempts* concluídos.
- **Attempt pulado por *lease* vencido (achado F9):** agora é fechado como `FENCED`, com o motivo no detalhe, em vez de ficar com `result` nulo.

## Nota da revisão final, PR 2 (2026-12-15)

- **Valor na consulta de status (achado A-F3):** a consulta ao provedor devolve também o valor que ele registrou.
  - Na reconciliação de um `UNKNOWN`, uma decisão gravada com **outro valor** nunca é aceita. O pagamento vira `Failed(PROVIDER_AMOUNT_MISMATCH)` e vai para revisão manual.
  - A reconciliação de decisões finais reporta os dois valores.
  - Antes, um pagamento autorizado com outro valor passaria como confirmado.
- **Checkpoint da conferência (achado A-F4):** só lê pagamentos finalizados há mais de `settle-lag` (padrão 1 min), para que uma decisão com commit tardio não fique para trás.
  - Um pagamento que o provedor não responde é consultado de novo nas execuções seguintes, sem segurar o *checkpoint*.
  - Ele é reportado (`saga.payments.provider.unanswered`, WARN) quando sai da janela de conferência.
- **Mensagens sanitizadas (achado A-F2):** o `last_error` público usa códigos estáveis; o detalhe fica só no log.
- **Alerta:** `PaymentProviderUnclassifiedFailure` (`docs/operations/slos.md`).

## Nota da auditoria final (2026-12-31)

- **Divergência de valor sem aviso (achado C-1):** a consulta que descobre outro valor **dá certo**, então não gera `outcome="FAILED"`, e o alerta acima nunca disparava para ela. O log também não trazia os dois valores.
  - Agora a porta `ProviderAnomalies` registra a divergência: log ERROR com o pagamento e os dois valores, contador `saga.payments.provider.amount.mismatches` e alerta `PaymentProviderAmountMismatch`.
- **Conferência das decisões finais (achados C-2 e C-3):**
  - Uma exceção inesperada do provedor conta como "sem resposta"; antes, ela abortava a execução inteira e congelava os *gauges*.
  - O limite por execução passou de 200 para 2.000, com um orçamento de tempo (`check-budget`, 30 s). Com 200, o que passava de ~3 pagamentos/s saía da janela sem conferência e sem aviso.
  - Pagamentos sem resposta usam no máximo metade do limite e do tempo, para um provedor que só expira em algumas chaves não parar a conferência das outras. O atraso aparece no *gauge* `saga.payments.provider.check.lag`, e um WARN cita o que sair da janela sem ser conferido.
- **Referência do provedor (achado C-5):** `providerReference` é validada no domínio (1 a 64 caracteres). Uma referência maior que a coluna prenderia o pagamento em `PROCESSING`.
