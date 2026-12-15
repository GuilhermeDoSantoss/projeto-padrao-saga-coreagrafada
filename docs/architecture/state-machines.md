# Máquinas de Estado — Saga Commerce

> Status: **Aceito (Fase 0, aprovado em 2026-12-14)**. Decisão base: ADR-008.
> Regra geral: toda transição é validada **no domínio** e protegida por **lock de linha** na transação local. Repetir uma transição que já chegou ao estado de destino é **no-op idempotente**. Uma transição que cruza para um estado terminal diferente é **anomalia**: rejeitada, registrada e sem efeito.

## 1. Order (orders-service)

```mermaid
stateDiagram-v2
    [*] --> PENDING: POST /api/v1/orders
    PENDING --> CONFIRMED: payments.authorized
    PENDING --> CANCELLED: inventory.insufficient-stock
    PENDING --> CANCELLATION_PENDING: payments.denied
    PENDING --> CANCELLED: inventory.released (chegou antes de payments.denied)
    CANCELLATION_PENDING --> CANCELLED: inventory.released
    CONFIRMED --> [*]
    CANCELLED --> [*]
```

| Estado atual | Evento | Resultado | Observação |
|---|---|---|---|
| `PENDING` | `payments.authorized` | `CONFIRMED` + outbox `orders.confirmed` | Registra `paymentId`, `reservationId`, `totalAmountCents` e `paymentOutcome = AUTHORIZED`. |
| `PENDING` | `inventory.insufficient-stock` | `CANCELLED` | Motivo `INSUFFICIENT_STOCK` ou `PRODUCT_UNAVAILABLE`. Não há compensação porque nenhuma reserva foi criada. |
| `PENDING` | `payments.denied` | `CANCELLATION_PENDING` | `paymentOutcome = DENIED`. Fica aguardando a evidência da compensação. |
| `PENDING` | `inventory.released` | `CANCELLED` | O `released` traz `paymentId` e `releaseReason`. Registra `stockReleasedAt` e `paymentOutcome = DENIED`. |
| `CANCELLATION_PENDING` | `inventory.released` | `CANCELLED` | |
| `CANCELLATION_PENDING` | `payments.denied` | no-op | |
| `CANCELLED` | `payments.denied` / `inventory.released` (mesmo `paymentId` **e** mesmo `reservationId`) | no-op | Chegadas tardias ou repetidas do **mesmo** desfecho. |
| `CANCELLED` por reserva rejeitada | `inventory.insufficient-stock` | no-op | Repetição da mesma recusa. |
| `CANCELLED` por pagamento recusado | `inventory.insufficient-stock` | **ANOMALIA** | Houve reserva (que foi liberada); "sem estoque" contradiz o histórico (auditoria de 2026-12-15, D2). |
| `CANCELLED` por reserva rejeitada | `payments.denied` / `inventory.released` | **ANOMALIA** | Sem reserva não pode haver pagamento nem liberação (Fase 4, achado R4-05 da revisão). |
| `CONFIRMED` | `payments.authorized` | no-op | Só para o **mesmo** `paymentId` e o **mesmo** `reservationId`; outro pagamento ou outra reserva é **ANOMALIA** (auditoria de 2026-12-15, D3). |
| `CANCELLATION_PENDING` / `CANCELLED` | `payments.denied` / `inventory.released` de **outro** `paymentId` ou de **outra** reserva | **ANOMALIA** | A evidência precisa nomear o pagamento e a reserva já registrados (Fase 4; a reserva também em todo repetido desde a auditoria de 2026-12-15, D3). |
| `CANCELLATION_PENDING` | `inventory.insufficient-stock` | **ANOMALIA** | Uma recusa de pagamento implica que existia reserva. |
| `CANCELLED` / `CANCELLATION_PENDING` | `payments.authorized` | **ANOMALIA** | O estado não muda. Gera `saga_anomalies_total` e log ERROR (E2E-17). |
| `CONFIRMED` | `payments.denied` / `inventory.released` / `inventory.insufficient-stock` | **ANOMALIA** | O estado não muda. |

**Invariantes protegidas também por CHECK no MySQL** (defesa em profundidade):
- `status = 'CONFIRMED'` ⇒ `payment_outcome = 'AUTHORIZED'`, `payment_id` e `total_amount_cents` presentes (invariante 6) e, desde a Fase 4, `reservation_id` presente (`ck_orders_confirmed_reservation`).
- `payment_outcome = 'DENIED'` ⇒ `payment_id IS NOT NULL` (`ck_orders_denied_has_payment`, Fase 4).
- `status = 'CANCELLED'` ⇒ `cancellation_reason IS NOT NULL`.
- `status = 'CANCELLED' AND cancellation_reason = 'PAYMENT_DENIED'` ⇒ `stock_released_at IS NOT NULL` (invariante 7).

**Concorrência (Fase 4)**: cada evento é aplicado sob `SELECT ... FOR UPDATE` na linha do pedido, então dois eventos do mesmo pedido são decididos um depois do outro, cada um sobre o último estado confirmado (`OrderTransitions`, `JpaOrderRepository.lockById`). O `stalled_since` não é reescrito pelas transições.

**Falhas operacionais**: não existe um estado `FAILED`. Um pedido parado além do prazo continua no estado de negócio atual (`PENDING` ou `CANCELLATION_PENDING`) e recebe a marcação `stalled_since`, mais uma métrica, por obra da reconciliação local. Assim, um pagamento desconhecido não é tratado como recusa, e a saga pode concluir normalmente quando o evento atrasado chegar.

## 2. StockReservation (inventory-service)

```mermaid
stateDiagram-v2
    [*] --> RESERVED: orders.created (estoque suficiente)
    [*] --> REJECTED: orders.created (insuficiente / produto inexistente / inativo)
    RESERVED --> CONFIRMED: orders.confirmed
    RESERVED --> RELEASED: payments.denied
    CONFIRMED --> [*]
    RELEASED --> [*]
    REJECTED --> [*]
```

| Transição | Efeito nos saldos (`stock_levels`) | Evento |
|---|---|---|
| criar `RESERVED(q)` | `available -= q`, `reserved += q` | `inventory.reserved` |
| criar `REJECTED` | nenhum | `inventory.insufficient-stock` |
| `RESERVED → CONFIRMED` | `reserved -= q`, `sold += q` | — |
| `RESERVED → RELEASED` | `reserved -= q`, `available += q` | `inventory.released` |
| `CONFIRMED → RELEASED` | **proibido (ANOMALIA)** | — |
| `RELEASED → CONFIRMED` | **proibido (ANOMALIA)** | — |
| qualquer transição a partir de `REJECTED` | proibido: `payments.denied` ou `orders.confirmed` para uma reserva rejeitada é erro semântico e vai para a DLT | — |
| criar uma segunda decisão para o mesmo `orderId` | nunca é tomada: `UNIQUE(order_id)` barra a escrita. Mesmo produto e quantidade: `NO_OP` (repetição). Produto ou quantidade diferentes: `ANOMALY` (defeito do produtor), sem efeito nos saldos (`ReserveStockUseCase`) | — |

**Por que existe o estado `REJECTED`?** A decisão de rejeição fica registrada como fato durável. Se um `orders.created` for reprocessado depois que a Inbox já purgou o registro, o `UNIQUE(order_id)` impede que um pedido já cancelado ganhe uma reserva. Sem isso, um estoque reabastecido poderia reservar, e depois cobrar, um pedido cancelado.

## 3. Payment (payments-service)

```mermaid
stateDiagram-v2
    [*] --> PENDING: inventory.reserved
    PENDING --> PROCESSING: worker faz claim (lease)
    PROCESSING --> AUTHORIZED: provedor aprova (definitivo)
    PROCESSING --> DENIED: provedor recusa (definitivo)
    PROCESSING --> UNKNOWN: timeout / erro técnico
    PROCESSING --> PROCESSING: lease expirado, outro worker retoma (reconciliação)
    UNKNOWN --> PROCESSING: reconciliação (consulta status ou reenvio com mesma chave)
    AUTHORIZED --> [*]
    DENIED --> [*]
```

| Situação | Ação |
|---|---|
| Resposta definitiva de aprovação | `AUTHORIZED` + outbox `payments.authorized`, na mesma transação |
| Resposta definitiva de recusa | `DENIED` + outbox `payments.denied`, na mesma transação |
| Timeout, 5xx ou conexão recusada | `UNKNOWN` com `next_attempt_at` em backoff. **Nunca** gera `payments.denied`. |
| Crash do worker (lease expirado) | Outro worker faz novo claim do pagamento ainda `PROCESSING`, como reconciliação (consulta antes de reenviar). O worker antigo, se voltar, é descartado (`FENCED`). Implementação da Fase 4: não passa por `UNKNOWN`, porque nada foi decidido. |
| Reconciliação de `UNKNOWN` | 1) consulta o status no provedor com a mesma `provider_idempotency_key`; 2) se encontrado, aplica o resultado; 3) se o provedor responder `NOT_FOUND`, reenvia a autorização com **a mesma chave** (o provedor deduplica); 4) se o provedor estiver indisponível, aplica novo backoff. |
| `UNKNOWN` acima do limite (30 min, padrão local) | `requires_manual_review = true`, métrica e log WARN. Continua `UNKNOWN`, porque não decidimos sem evidência. |

**Regra transacional**: nenhuma chamada ao provedor acontece com transação de banco aberta. O claim e a finalização são transações curtas e condicionais (`WHERE id = ? AND attempt_count = ?`), o que funciona como *fencing* contra workers com lease expirado.

## 4. OutboxEvent (os três serviços)

```mermaid
stateDiagram-v2
    [*] --> PENDING: gravado junto com a mudança de negócio
    PENDING --> IN_FLIGHT: claim (FOR UPDATE SKIP LOCKED + lease)
    IN_FLIGHT --> SENT: broker confirmou (acks=all)
    IN_FLIGHT --> PENDING: erro retriável (backoff, sem limite de tentativas, teto 60s)
    IN_FLIGHT --> PARKED: erro do próprio registro / tentativas esgotadas p/ erro não classificado
    IN_FLIGHT --> IN_FLIGHT: lease expirado → novo claim (attempts+1)
    PARKED --> PENDING: re-enfileiramento manual (runbook)
    SENT --> [*]: purga após retenção
```

- `PARKED` **não descarta** o evento: ele fica visível em métrica e log e pode ser reenfileirado (invariante 11).
- Uma indisponibilidade do Kafka **não** leva a `PARKED`. O evento continua `PENDING` com backoff até o broker voltar.

## 5. Inbox (resultado do processamento)

| `outcome` | Significado |
|---|---|
| `APPLIED` | O evento causou uma transição. |
| `NO_OP` | O evento era válido, mas o estado já refletia o fato (repetição de negócio ou chegada tardia). |
| `ANOMALY` | O evento contradiz um estado terminal (ou repete uma decisão com dados diferentes). Foi aceito pela Inbox sem efeito e gerou a métrica `saga_anomalies_total`. |

Duplicatas de `eventId` **não** geram uma linha nova: o insert falha na PK, a transação é desfeita e o offset é confirmado.

Nem toda contradição vira `ANOMALY`. Quando o evento não pode ser aplicado e também não pode ser registrado como fato sem efeito, o consumidor lança um erro `SEMANTIC` e o registro vai para a DLT na primeira falha (runbook [dlt-runbook.md](../operations/dlt-runbook.md)). No Inventory, esses casos são `payments.denied` ou `orders.confirmed` para uma reserva `REJECTED`, uma reserva de outro pedido e um valor divergente (§2). A transação é desfeita, então a Inbox não guarda linha para esses eventos.
