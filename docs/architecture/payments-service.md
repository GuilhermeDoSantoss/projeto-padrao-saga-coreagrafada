# Payments Service — arquitetura implementada

> **Registro da implementação.** Este documento descreve o serviço como ele foi entregue e preserva o contexto daquele momento (inclusive o que ainda não existia). Para o estado atual, veja o [README do módulo](../../payments-service/README.md), os [diagramas](diagrams.md) e as [máquinas de estado](state-machines.md).

> Descreve o **código que existe** no fim da Fase 4. O pagamento é **simulado**: nenhum dinheiro é movimentado, não há gateway, PIX ou cartão reais ([ADR-009](../adr/ADR-009-simulated-payment-provider.md)).
> Decisões: [ADR-002](../adr/ADR-002-bounded-contexts-and-hexagonal.md), [ADR-005](../adr/ADR-005-transactional-outbox-polling.md), [ADR-006](../adr/ADR-006-transactional-inbox-idempotency.md), [ADR-009](../adr/ADR-009-simulated-payment-provider.md), [ADR-014](../adr/ADR-014-timeouts-retries-reconciliation.md). Evidências: [phase-4.md](../testing/evidence/phase-4.md).

## 1. Camadas e classes principais

```mermaid
flowchart LR
    subgraph infrastructure
        WEB["web<br/>PaymentController<br/>ApiExceptionHandler"]
        LST["messaging (entrada)<br/>PaymentEventListeners<br/>InventoryReservedPayload"]
        PUB["messaging (saída)<br/>OutboxPaymentEventPublisher<br/>JdbcProcessedEvents"]
        PERS["persistence (JDBC)<br/>JdbcPaymentRepository<br/>JdbcPaymentAttemptLog<br/>JdbcPaymentViews"]
        PRV["provider<br/>SimulatedPaymentProvider<br/>SimulatorSettings"]
        CFG["config<br/>PaymentWorker (@Scheduled)<br/>PaymentsConfiguration<br/>KafkaConsumerConfiguration<br/>InboxPurgeJob"]
    end
    subgraph application
        UC["usecase<br/>RequestPaymentUseCase<br/>ProcessPaymentsUseCase<br/>PaymentAttemptTransactions<br/>UnknownRetryPolicy · PaymentQueries"]
        PORTS["port.out<br/>ProcessedEvents · PaymentRepository<br/>PaymentAttemptLog · PaymentEventOutbox<br/>PaymentProviderPort · PaymentViews"]
    end
    subgraph domain
        DOM["payment: Payment, PaymentStatus,<br/>PaymentDecision, ProviderOperation,<br/>Money, DenialReason, TransitionResult"]
    end
    WEB --> UC
    LST --> UC
    CFG --> UC
    UC --> PORTS
    UC --> DOM
    PERS -. implementa .-> PORTS
    PUB -. implementa .-> PORTS
    PRV -. implementa .-> PORTS
```

| Camada | Pode depender de | Verificado por |
|---|---|---|
| `domain` | Só Java | `HexagonalArchitectureTest` (5 regras) |
| `application` | `domain` e Spring TX (`@Transactional`) | `HexagonalArchitectureTest` |
| `infrastructure` | Tudo | — |

O `messaging-support` continua só com infraestrutura genérica (outbox, inbox, envelope, DLT). Nenhuma regra de pagamento entrou nele.

## 2. Máquina de estados do `Payment`

```mermaid
stateDiagram-v2
    [*] --> PENDING: inventory.reserved (consumer)
    PENDING --> PROCESSING: claim do worker (AUTHORIZE)
    PROCESSING --> AUTHORIZED: provedor aprovou
    PROCESSING --> DENIED: provedor recusou (definitivo)
    PROCESSING --> UNKNOWN: timeout, falha de rede, provedor fora
    UNKNOWN --> PROCESSING: nova tentativa (RECONCILE)
    PROCESSING --> PROCESSING: lease expirado, outro worker retoma (RECONCILE)
    AUTHORIZED --> [*]
    DENIED --> [*]
```

| Regra | Onde é garantida |
|---|---|
| Um pagamento por pedido | `UNIQUE(order_id)` + `PaymentAlreadyRequestedException` no `RequestPaymentUseCase` |
| `AUTHORIZED` e `DENIED` são finais e exclusivos; decisão contraditória lança exceção | `Payment.decide` + CHECKs `ck_payments_*` (0003) |
| `UNKNOWN` **não** é recusa; não existe prazo que transforme `UNKNOWN` em `DENIED` | `Payment.markUnknown`; `UnknownRetryPolicy` só sinaliza revisão manual (30 min) |
| Valor autorizado = valor reservado (centavos, BRL) | `InventoryReservedPayload.validate()` (total = unitário × quantidade) e `Money` |
| Mesma chave no provedor em todas as tentativas | `provider_idempotency_key = paymentId`, `UNIQUE`; o simulador recusa a mesma chave com outro valor |
| Só a tentativa que tem o claim grava o resultado; decisão final nunca é sobrescrita | Domínio + lock de linha + `UPDATE ... WHERE attempt_count = ? AND status = 'PROCESSING'` (defesa em profundidade) |

## 3. Processamento em duas etapas (ADR-009, D12)

```mermaid
sequenceDiagram
    autonumber
    participant K as Kafka
    participant L as PaymentEventListeners
    participant DB as MySQL payments_db
    participant W as PaymentWorker
    participant P as Provedor simulado
    K->>L: inventory.reserved
    L->>DB: TX1: inbox + Payment(PENDING)
    Note over L,DB: commit e offset, sem chamada externa
    W->>DB: TX2: claim (FOR UPDATE SKIP LOCKED) → PROCESSING, lease, attempt_count+1
    Note over W,P: nenhuma transação aberta durante a chamada
    W->>P: authorize(chave = paymentId) ou status(chave)
    P-->>W: aprovado / recusado / sem resposta
    W->>DB: TX3: fencing por attempt_count → AUTHORIZED / DENIED (+ outbox) ou UNKNOWN (+ próxima tentativa)
    Note over DB,K: o relay publica payments.authorized ou payments.denied
```

| Falha | O que acontece | Teste |
|---|---|---|
| Crash depois da TX1 | O pagamento fica `PENDING` e é processado no próximo ciclo | `PaymentWorkerIT` (worker desligado: o pagamento espera em `PENDING` até o ciclo seguinte); E2E-07 (Payments parado) |
| Crash depois da resposta do provedor, antes da TX3 | O lease expira, outro worker faz `RECONCILE`: consulta o status pela mesma chave e aplica a decisão já registrada | `PaymentWorkerIT.aCrashAfterTheProviderAnsweredIsReconciledWithoutASecondAuthorization` |
| Timeout | `UNKNOWN`; a próxima tentativa consulta o status antes de qualquer reenvio | `PaymentFlowIT.aLostApprovalBecomesUnknown…`, `aLostDeclineIsRecoveredAsADenial…` |
| Provedor fora (nada registrado) | `UNKNOWN`; a consulta responde `NOT_FOUND` e só então a autorização é reenviada **com a mesma chave** | `PaymentFlowIT.anUnavailableProviderLeavesThePaymentUnknownUntilItAnswers` |
| Dois workers no mesmo pagamento | `SKIP LOCKED` no claim; o worker com lease vencido é descartado (`FENCED`). Se a resposta atrasada **contradiz** a decisão final, vira `CONTRADICTED`: descartada, com log ERROR e `saga.anomalies` | `PaymentWorkerIT.concurrentWorkersNeverProcessTheSamePaymentTwice`, `aWorkerWhoseLeaseExpiredIsFencedOut` |
| Lote maior que o lease | Antes de cada chamada, o worker confere se o lease ainda vale; se não, pula a chamada (`LEASE_EXPIRED`) e outro worker reconcilia | `PaymentWorkerIT.anAttemptWhoseLeaseRanOutIsNotSentToTheProvider` |
| Falha inesperada de um item do lote | Os outros itens seguem; o item fica com o claim até o lease vencer, e a primeira falha é relançada no fim do ciclo (log com stack trace) | `PaymentUseCasesTest.anUnexpectedFailureOfOneAttemptDoesNotHoldBackTheRestOfTheBatch` |
| Fluxo contínuo de pagamentos novos | Os abandonados (lease vencido) vêm primeiro; depois `PENDING` e `UNKNOWN` numa fila só, por `next_attempt_at`, então `UNKNOWN` nunca fica sem vez | `PaymentWorkerIT.unknownPaymentsAreNotStarvedByAStreamOfNewOnes` |
| `inventory.reserved` duplicado | A inbox descarta; `UNIQUE(order_id)` protege mesmo depois da purga | `PaymentFlowIT.aDuplicatedRequestCreatesOnePaymentAndOneEvent` |
| Valor inconsistente | Erro de contrato: DLT, nenhum pagamento | `PaymentFlowIT.anInconsistentAmountIsAContractErrorAndNoPaymentIsStarted` |

## 4. Provedor simulado

Determinístico, sem aleatoriedade (`SimulatedPaymentProvider`). Guarda as transações em `sim_provider_transactions`, na mesma base, em transação própria (`REQUIRES_NEW`), o que permite a consulta de status depois de uma resposta perdida.

| Entrada | Resultado |
|---|---|
| PIX | Aprovado |
| CREDIT_CARD até R$ 1.000,00 | Aprovado |
| CREDIT_CARD acima de R$ 1.000,00 | Recusado (`AMOUNT_LIMIT_EXCEEDED`) |
| `customerId` com prefixo `sim-decline-` | Recusado (`CARD_DECLINED`) |
| `sim-timeout-` | Aprovado, mas a resposta se perde |
| `sim-timeout-decline-` | Recusado, mas a resposta se perde |
| `sim-unavailable-` | As 2 primeiras chamadas falham sem registro |
| `sim-bug-` | Aprova e registra, depois falha com uma exceção não classificada: o pagamento vai para `UNKNOWN` com revisão manual e é reconciliado pela mesma chave, sem segunda cobrança (PEND-AUD-01) |

Os prefixos `sim-*` só valem com `saga.payments.simulator.scenarios-enabled=true`, que existe apenas nos perfis `demo` (`application-demo.yml`) e `test` (só no classpath de teste). A configuração base deixa `false`. Se a propriedade for ligada sem um desses perfis (por exemplo, por uma variável de ambiente esquecida), o serviço **não sobe** (`PaymentsConfiguration.requireScenariosOnlyInDemoOrTest`, `SimulatorProfileGuardTest`). O Swagger também fica desligado fora do `demo` (PEND-F1-01, PEND-F2-03).

## 5. Integração com Orders e Inventory

| Evento | Produtor | Consumidores | Efeito |
|---|---|---|---|
| `inventory.reserved` | Inventory | Payments | `Payment(PENDING)` |
| `payments.authorized` | Payments | Orders | `PENDING → CONFIRMED` + `orders.confirmed` |
| `payments.denied` | Payments | Orders, Inventory | Orders: `CANCELLATION_PENDING`; Inventory: libera a reserva e publica `inventory.released` |
| `inventory.released` | Inventory | Orders | `CANCELLED` (`PAYMENT_DENIED`) |

`payments.denied` só sai de uma recusa definitiva do provedor. Timeout ou falha de rede nunca geram `payments.denied` nem compensação.

## 6. Mapa para a explicação em vídeo

| Tema | Mostrar |
|---|---|
| Por que duas etapas | `RequestPaymentUseCase` (TX1) e `ProcessPaymentsUseCase.callProvider` (sem transação) |
| Lease e fencing | `JdbcPaymentRepository.lockClaimable`, `PaymentAttemptTransactions.finish` (`FENCED`) |
| `UNKNOWN` não é recusa | `Payment.markUnknown`, teste `aLostApprovalBecomesUnknown…` e o E2E `e2e10LostApprovalStaysUnknown…` |
| Idempotência no provedor | `sim_provider_transactions.idempotency_key` = `paymentId` |
| Histórico auditável | `GET /api/v1/payments?orderId=` com a lista de tentativas (`payment_attempts`) |

## 7. Limitações conhecidas desta fase

- **Revisão manual de `UNKNOWN`:** o pagamento é sinalizado depois de 30 min (`requires_manual_review`), mas ainda não há painel nem runbook. Fase 5.
- **Replay da DLT** `inventory.reserved.payments-service.dlt`: a DLT existe, o procedimento de replay não. Fase 5 (PEND-F3-03).
- **Métricas** (`saga.anomalies`, `inbox.duplicates`, pagamentos `UNKNOWN`, tentativas e provider) expostas em `/actuator/prometheus` desde a Fase 6, com o worker continuando o trace do pedido (`payments.traceparent`).
- **Provedor e pagamentos na mesma base:** é uma simplificação da simulação. Um provedor real é um sistema externo com sua própria API de consulta de status.
