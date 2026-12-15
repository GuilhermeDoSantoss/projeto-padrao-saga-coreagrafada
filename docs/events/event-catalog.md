# Catálogo de Eventos — Saga Commerce

> Status: **Aceito (Fase 0, aprovado em 2026-12-14)**. Contratos materializados como JSON Schema em [`contracts/events/`](../../contracts/README.md): os 7 eventos da saga: `orders.created` (Fase 2), os três eventos do Inventory (Fase 3), `orders.confirmed`, `payments.authorized` e `payments.denied` (produtores na Fase 4). Todos validados contra a mensagem real produzida e na cadeia de ponta a ponta (`e2e-tests`).
> Decisões relacionadas: ADR-004 (Kafka), ADR-006 (Inbox), ADR-008 (máquina de estados), ADR-013 (versionamento de contratos).

## 1. Princípios

1. **Eventos são fatos no passado** ("aconteceu"), não comandos. Nenhum serviço envia uma ordem para outro.
2. **Formato**: JSON UTF-8, com envelope comum e `payload` específico de cada evento. Não usaremos Schema Registry na v1 (ADR-013).
3. **Chave Kafka**: o `orderId` em formato canônico de UUID, em **todos** os sete tópicos. Assim, os eventos de um mesmo pedido ficam sempre na mesma partição de cada tópico.
4. **Não existe ordem entre tópicos.** Os consumidores tratam qualquer intercalação possível por meio de máquinas de estado (seção 6).
5. **Entrega at-least-once.** Duplicatas são normais. Todo consumidor que altera estado usa Inbox (ADR-006).
6. **Identificadores** são UUIDv7 (RFC 9562) em formato canônico (`xxxxxxxx-xxxx-7xxx-...`).
7. **Datas** em ISO-8601 UTC com `Z`, com até 6 casas decimais (microssegundos): o relógio dos serviços (`MicrosecondClock`) trunca para microssegundos, a precisão de `DATETIME(6)` e `timestamptz`. Os schemas exigem apenas o `Z`; consumidores não podem supor um número fixo de casas (correção da auditoria de 2026-12-15, D5).
8. **Dinheiro** em `long` (centavos) com `currency` ISO-4217. Na v1 a moeda é sempre `BRL`.

## 2. Envelope

```json
{
  "eventId": "0193b8a0-5f2e-7c41-9a0e-3f5c2d7e8a11",
  "eventType": "inventory.reserved",
  "schemaVersion": 1,
  "producer": "inventory-service",
  "aggregateType": "StockReservation",
  "aggregateId": "0193b8a0-5e10-7b22-8d4f-1a2b3c4d5e6f",
  "correlationId": "0193b8a0-4a01-7e33-b1c2-aa00bb11cc22",
  "causationId": "0193b8a0-4b77-7f10-9c3d-0e1f2a3b4c5d",
  "occurredAt": "2026-12-14T18:00:00.123Z",
  "payload": { }
}
```

| Campo | Obrigatório | Semântica |
|---|---|---|
| `eventId` | sim | Identidade **desta ocorrência**. É igual ao `id` da linha na outbox, então uma republicação mantém o mesmo `eventId`. É a chave de deduplicação da Inbox. |
| `eventType` | sim | Nome do tópico de origem (por exemplo, `orders.created`). |
| `schemaVersion` | sim | Versão **major** do contrato do payload (inteiro ≥ 1). |
| `producer` | sim | Serviço que emitiu o evento (`orders-service`, `inventory-service` ou `payments-service`). |
| `aggregateType` / `aggregateId` | sim | Entidade do produtor que mudou: `Order`, `StockReservation` ou `Payment`. |
| `correlationId` | sim | Identidade do **fluxo de negócio** (saga). Na v1, uma saga por pedido, então **`correlationId` = `orderId`**. O campo continua separado para permitir mais de uma saga por pedido no futuro (por exemplo, cancelamento iniciado pelo cliente). |
| `causationId` | sim, exceto em `orders.created` | `eventId` do evento que causou este. Em `orders.created`, a causa é uma requisição HTTP, então o valor é `null`. |
| `occurredAt` | sim | Momento do fato no relógio do produtor. **Não** serve para ordenar eventos entre serviços. |
| `payload` | sim | Específico de cada evento (seção 4). |

O `traceId` **não** faz parte do envelope. Ele vem no header W3C `traceparent` e pertence à observabilidade, não ao negócio. Um *replay* manual pode gerar um trace novo e manter os mesmos `eventId` e `correlationId`.

### 2.1. Headers Kafka

| Header | Origem | Uso |
|---|---|---|
| `traceparent`, `tracestate` | Gravados na outbox no momento do fato e reaplicados pelo relay | Propagação W3C Trace Context |
| `event-id`, `event-type`, `schema-version` | Cópia dos campos do envelope | Roteamento, DLT e ferramentas sem desserializar o corpo. O corpo continua sendo a fonte de verdade. |

## 3. Tópicos

| Tópico | Produtor | Consumer groups | Partições | Retenção |
|---|---|---|---|---|
| `orders.created` | orders | `inventory-service.orders.created` | 3 | 7 dias |
| `orders.confirmed` | orders | `inventory-service.orders.confirmed` | 3 | 7 dias |
| `inventory.reserved` | inventory | `payments-service.inventory.reserved` | 3 | 7 dias |
| `inventory.insufficient-stock` | inventory | `orders-service.inventory.insufficient-stock` | 3 | 7 dias |
| `inventory.released` | inventory | `orders-service.inventory.released` | 3 | 7 dias |
| `payments.authorized` | payments | `orders-service.payments.authorized` | 3 | 7 dias |
| `payments.denied` | payments | `inventory-service.payments.denied`, `orders-service.payments.denied` | 3 | 7 dias |

**Diferença em relação à referência:** o Orders também consome `payments.denied` (ADR-008).

**Convenções:**
- **Consumer group** por assinatura: `<serviço>.<tópico>`. O mesmo valor é usado como `consumer_name` na Inbox.
- **DLT** por assinatura: `<tópico>.<serviço>.dlt` (por exemplo, `payments.denied.inventory-service.dlt`). São 8 DLTs, cada uma com 1 partição e retenção de 14 dias. As 3 do Inventory existem desde a Fase 3; cada registro leva os headers de origem do Spring Kafka (`kafka_dlt-original-topic`, partição, offset, exceção) e `x-error-category` (`TECHNICAL`, `CONTRACT` ou `SEMANTIC`).
- **Criação de tópicos**: declarada pelo dono, via beans `NewTopic` do Spring Kafka. O produtor declara os tópicos principais, e o consumidor declara a sua DLT. A auto-criação no broker fica **desligada** (ADR-004).
- **Local**: replication factor 1 e `min.insync.replicas=1`. Essa configuração **não** oferece alta disponibilidade.

## 4. Eventos

Notação dos tipos: `uuid` (string canônica), `long`, `int`, `string`, `enum`, `instant` (ISO-8601 UTC).

### 4.1. `orders.created` (v1)

- **Gatilho**: `POST /api/v1/orders` aceito e persistido.
- **Aggregate**: `Order`.

| Campo | Tipo | Obrig. | Observação |
|---|---|---|---|
| `orderId` | uuid | sim | |
| `customerId` | string (3–64, `[A-Za-z0-9._-]`) | sim | Identificador de demonstração, sem autenticação na v1. |
| `productId` | uuid | sim | |
| `quantity` | int (1–100) | sim | |
| `paymentType` | enum `PIX` \| `CREDIT_CARD` | sim | O Inventory repassa esse valor ao Payments (ver 7.1). |

- **Consumidor**: Inventory, com `ReserveStock`.
- **Idempotência**: Inbox (`inventory-service.orders.created`, `eventId`) e `UNIQUE(stock_reservations.order_id)`.
- **Efeito local**: cria uma decisão de reserva (`RESERVED` ou `REJECTED`) e atualiza os saldos quando reserva.
- **Eventos resultantes**: `inventory.reserved` ou `inventory.insufficient-stock`.
- **Falhas esperadas**: banco indisponível ou timeout de lock (retry e depois DLT), payload inválido (DLT imediata).

### 4.2. `inventory.reserved` (v1)

- **Gatilho**: reserva criada com sucesso.
- **Aggregate**: `StockReservation`.

| Campo | Tipo | Obrig. | Observação |
|---|---|---|---|
| `orderId` | uuid | sim | |
| `reservationId` | uuid | sim | |
| `productId` | uuid | sim | |
| `quantity` | int | sim | |
| `unitPriceCents` | long > 0 | sim | **Snapshot** do preço no momento da reserva. |
| `totalAmountCents` | long > 0 | sim | Igual a `unitPriceCents × quantity`. O consumidor valida essa conta. |
| `currency` | string ISO-4217 | sim | Sempre `BRL` na v1. |
| `customerId` | string | sim | Repassado de `orders.created`. |
| `paymentType` | enum | sim | Repassado de `orders.created`. |

- **Consumidor**: Payments, com `RegisterPaymentRequest`.
- **Idempotência**: Inbox e `UNIQUE(payments.order_id)`.
- **Efeito local**: cria um `Payment` em `PENDING`. A chamada ao provedor acontece **fora** da transação do consumer (ADR-009).
- **Eventos resultantes**: mais tarde, `payments.authorized` ou `payments.denied`.
- **Falhas esperadas**: `totalAmountCents` inconsistente é violação de contrato e vai para a DLT.

### 4.3. `inventory.insufficient-stock` (v1)

- **Gatilho**: a reserva foi rejeitada. Nenhum saldo foi alterado.
- **Aggregate**: `StockReservation` (decisão `REJECTED`).

| Campo | Tipo | Obrig. | Observação |
|---|---|---|---|
| `orderId` | uuid | sim | |
| `reservationId` | uuid | sim | Identificador da decisão `REJECTED`. |
| `productId` | uuid | sim | |
| `requestedQuantity` | int | sim | |
| `reason` | enum `INSUFFICIENT_STOCK` \| `PRODUCT_NOT_FOUND` \| `PRODUCT_INACTIVE` | sim | O nome do tópico foi mantido por paridade com a referência. Na prática, ele representa "reserva rejeitada" (ver 7.2). |

- **Consumidor**: Orders, com `CancelOrder` (sem compensação, porque não existe reserva ativa).
- **Idempotência**: Inbox e transição guardada (`PENDING → CANCELLED`).
- **Efeito local**: o pedido vai para `CANCELLED` com motivo `INSUFFICIENT_STOCK` ou `PRODUCT_UNAVAILABLE`.
- **Evento resultante**: nenhum.

### 4.4. `payments.authorized` (v1)

- **Gatilho**: o provedor confirmou a autorização (resposta definitiva).
- **Aggregate**: `Payment`.

| Campo | Tipo | Obrig. |
|---|---|---|
| `orderId` | uuid | sim |
| `paymentId` | uuid | sim |
| `reservationId` | uuid | sim |
| `amountCents` | long | sim |
| `currency` | string | sim |
| `paymentType` | enum | sim |

- **Consumidor**: Orders, com `ConfirmOrder`.
- **Idempotência**: Inbox e transição guardada (`PENDING → CONFIRMED`).
- **Efeito local**: o pedido vai para `CONFIRMED`, e o valor total fica registrado.
- **Evento resultante**: `orders.confirmed`.
- **Anomalia**: se o pedido estiver `CANCELLED` ou `CANCELLATION_PENDING`, a transição é rejeitada. A Inbox registra `ANOMALY` e são emitidos log ERROR e a métrica `saga_anomalies_total`. O estado não muda (E2E-17).

### 4.5. `payments.denied` (v1)

- **Gatilho**: o provedor recusou de forma **definitiva** (decisão de negócio). Timeouts **nunca** geram este evento.
- **Aggregate**: `Payment`.

| Campo | Tipo | Obrig. | Observação |
|---|---|---|---|
| `orderId` | uuid | sim | |
| `paymentId` | uuid | sim | |
| `reservationId` | uuid | sim | Referência para a compensação. |
| `amountCents` | long | sim | |
| `currency` | string | sim | |
| `reason` | enum `CARD_DECLINED` \| `AMOUNT_LIMIT_EXCEEDED` | sim | Lista extensível (ver evolução, seção 8). |

- **Consumidores**:
  - Inventory: `ReleaseStock` (compensação). Libera a reserva `RESERVED → RELEASED` e emite `inventory.released`.
  - Orders: `BeginOrderCancellation`. Transição `PENDING → CANCELLATION_PENDING`. Se já estiver `CANCELLED`, é no-op.
- **Idempotência**: Inbox de cada consumer group e transições guardadas.
- **Anomalia no Inventory**: reserva `CONFIRMED` gera `ANOMALY`, sem liberar estoque. Reserva inexistente, `reservationId` diferente da decisão do pedido ou `amountCents`/`currency` diferentes do total reservado são erros semânticos e vão para a DLT: evidência inconsistente nunca autoriza compensação.

### 4.6. `inventory.released` (v1)

- **Gatilho**: a compensação foi aplicada (estoque devolvido exatamente uma vez).
- **Aggregate**: `StockReservation`.

| Campo | Tipo | Obrig. | Observação |
|---|---|---|---|
| `orderId` | uuid | sim | |
| `reservationId` | uuid | sim | |
| `productId` | uuid | sim | |
| `quantity` | int | sim | |
| `releaseReason` | enum `PAYMENT_DENIED` | sim | Único motivo na v1. |
| `paymentId` | uuid | sim | Evidência causal: liga a liberação à recusa. O `causationId` do envelope é o `eventId` de `payments.denied`. |

- **Consumidor**: Orders, com `CompleteOrderCancellation`.
- **Idempotência**: Inbox e transição guardada.
- **Efeito local**: o pedido vai para `CANCELLED` (motivo `PAYMENT_DENIED`), seja a partir de `CANCELLATION_PENDING`, seja **a partir de `PENDING`** quando chega antes de `payments.denied` (seção 6).
- **Evento resultante**: nenhum.

### 4.7. `orders.confirmed` (v1)

- **Gatilho**: o pedido foi confirmado.
- **Aggregate**: `Order`.

| Campo | Tipo | Obrig. |
|---|---|---|
| `orderId` | uuid | sim |
| `reservationId` | uuid | sim |
| `paymentId` | uuid | sim |

- **Consumidor**: Inventory, com `ConfirmReservation` (`RESERVED → CONFIRMED`, `reserved -= q`, `sold += q`).
- **Idempotência**: Inbox e transição guardada.
- **Anomalia**: reserva `RELEASED` gera `ANOMALY`, sem alterar o estado.
- **Evento resultante**: nenhum.

## 5. Matriz produtor × consumidor × efeito

| Evento | Consumidor | Estado esperado | Transição | Saída |
|---|---|---|---|---|
| `orders.created` | Inventory | sem decisão | → `RESERVED` ou `REJECTED` | `inventory.reserved` ou `inventory.insufficient-stock` |
| `inventory.reserved` | Payments | sem payment | → `PENDING` (o worker processa depois) | depois: `payments.authorized` ou `payments.denied` |
| `inventory.insufficient-stock` | Orders | `PENDING` | → `CANCELLED` | — |
| `payments.authorized` | Orders | `PENDING` | → `CONFIRMED` | `orders.confirmed` |
| `payments.denied` | Orders | `PENDING` | → `CANCELLATION_PENDING` | — |
| `payments.denied` | Inventory | `RESERVED` | → `RELEASED` | `inventory.released` |
| `inventory.released` | Orders | `CANCELLATION_PENDING` ou `PENDING` | → `CANCELLED` | — |
| `orders.confirmed` | Inventory | `RESERVED` | → `CONFIRMED` | — |

## 6. Intercalações entre tópicos (Orders)

`payments.denied` é entregue a dois consumer groups independentes. Por isso, o Orders pode receber `inventory.released` **antes** de `payments.denied`.

| Ordem de chegada | Resultado |
|---|---|
| `denied` → `released` | `PENDING → CANCELLATION_PENDING → CANCELLED` |
| `released` → `denied` | `PENDING → CANCELLED` (o `released` já traz `paymentId` e `releaseReason = PAYMENT_DENIED` como evidência). Depois, `denied` é **no-op**. |
| `denied` repetido | no-op (Inbox) |

**Condição que autoriza o cancelamento definitivo após pagamento negado:** existe evidência durável de compensação, ou seja, `inventory.released` processado para esse `orderId`, com `reservationId` e `paymentId` coerentes. `payments.denied` sozinho nunca leva a `CANCELLED`.

## 7. Trade-offs de contrato conhecidos

### 7.1. Inventory repassa dados de pagamento

O Payments precisa de `customerId` e `paymentType`, que nascem no Orders. Na coreografia linear, o Inventory repassa esses campos em `inventory.reserved`. A alternativa seria o Payments também consumir `orders.created` e correlacionar dois eventos, o que exigiria estado de espera e mais complexidade. **Decisão**: aceitar o repasse e registrar o acoplamento de contrato.

### 7.2. Nome do tópico `inventory.insufficient-stock`

O tópico cobre também `PRODUCT_NOT_FOUND` e `PRODUCT_INACTIVE`. Renomear para `inventory.reservation-rejected` seria semanticamente melhor, mas quebraria a paridade com a referência. **Decisão**: manter o nome e tipar o `reason`. A renomeação fica registrada como evolução possível.

## 8. Evolução de contrato (resumo do ADR-013)

| Mudança | Compatível? | Procedimento |
|---|---|---|
| Adicionar campo opcional | sim | Mantém o `schemaVersion`. Consumidores ignoram campos desconhecidos. |
| Adicionar valor de enum | **não** para consumidores estritos | Consumidores mapeiam valores desconhecidos para um tratamento seguro (por exemplo, `reason` desconhecido é registrado como `UNKNOWN_REASON`) **ou** a mudança vira breaking. Na v1, valores desconhecidos em campos que decidem transição são tratados como violação de contrato e vão para a DLT. |
| Remover ou renomear campo, mudar tipo ou semântica | não | Novo `schemaVersion` com *expand/contract*: consumidores passam a aceitar N e N+1, o produtor migra e só então N é removido. |
| `schemaVersion` maior que o suportado | — | Rejeição controlada com envio para a DLT, sem efeito colateral. |

**Testes de contrato**: produtores validam o JSON gerado contra `contracts/events/<tópico>/v<N>.schema.json`. Consumidores validam *fixtures* (incluindo campos extras e versões futuras) contra o próprio desserializador.
