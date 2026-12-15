# Diagramas — Saga Commerce

> Status: **Aceito (Fase 0, aprovado em 2026-12-14)**. Diagramas de desenho em Mermaid; serão revisados contra o código real na Fase 7. Os diagramas **do código como implementado** ficam nos documentos de cada serviço: [orders-service.md](orders-service.md) (Fase 2), [inventory-service.md](inventory-service.md) (Fase 3) e [payments-service.md](payments-service.md) (Fase 4).
> **Conferência da Fase 4:** as sequências 4 a 7 (fluxos A, B, C e resposta perdida) foram comparadas com o código e são as que os testes de ponta a ponta exercitam (`e2e-tests`: `SagaFlowsIT`, `SagaResilienceIT`). Uma diferença de detalhe: no fluxo C, o `CANCELLATION_PENDING` grava `paymentOutcome = DENIED` e o `paymentId`; o `CANCELLED` só vem com o `inventory.released`.

## 1. C4 — Contexto

```mermaid
flowchart LR
    client["Cliente da API<br/>(integrador / script de demo)"]
    admin["Administrador de catálogo"]
    ops["Operador / SRE"]
    sc["Saga Commerce<br/>Processamento distribuído de pedidos"]
    psp["Payment Provider<br/>(simulado, sem dinheiro real)"]

    client -- "cria e consulta pedidos (HTTP/JSON)" --> sc
    admin -- "cadastra produtos e ajusta estoque" --> sc
    ops -- "investiga traces, logs, métricas e DLTs" --> sc
    sc -- "autoriza / consulta pagamento" --> psp
```

## 2. C4 — Containers

```mermaid
flowchart TB
    client["Cliente HTTP"]

    subgraph saga["Saga Commerce"]
        orders["orders-service<br/>Java 21 / Spring Boot<br/>:8081"]
        inventory["inventory-service<br/>Java 21 / Spring Boot<br/>:8082"]
        payments["payments-service<br/>Java 21 / Spring Boot<br/>:8083 (health/ops)"]
        kafka[("Apache Kafka (KRaft)<br/>7 tópicos + 8 DLTs")]
        mysqlO[("MySQL<br/>orders_db")]
        pg[("PostgreSQL<br/>inventory_db")]
        mysqlP[("MySQL<br/>payments_db")]
        sim["Payment Provider Simulator<br/>(adapter in-process, estado próprio)"]
    end

    subgraph obs["Observabilidade (perfil opcional)"]
        otel["OTel Collector"]
        jaeger["Jaeger"]
        loki["Loki"]
        prom["Prometheus"]
        grafana["Grafana"]
    end

    client -- "REST /api/v1/orders" --> orders
    client -- "REST /api/v1/products" --> inventory
    orders -- "outbox relay → publish" --> kafka
    inventory -- "outbox relay → publish" --> kafka
    payments -- "outbox relay → publish" --> kafka
    kafka -- "consume" --> orders
    kafka -- "consume" --> inventory
    kafka -- "consume" --> payments
    orders --- mysqlO
    inventory --- pg
    payments --- mysqlP
    payments -- "porta PaymentProvider" --> sim
    orders & inventory & payments -- "OTLP traces/logs" --> otel
    otel --> jaeger
    otel --> loki
    prom -- "scrape /actuator/prometheus" --> orders & inventory & payments
    grafana --> jaeger & loki & prom
```

> `orders_db` e `payments_db` podem morar na mesma **instância** MySQL no perfil local de baixa memória, com databases e usuários separados (decisão pendente D3, ADR-003). Nunca há acesso cruzado.

## 3. Arquitetura interna (igual nos três serviços)

```mermaid
flowchart LR
    subgraph infra_in["infrastructure (driving adapters)"]
        rest["REST Controller"]
        listener["Kafka Listener"]
        sched["Schedulers<br/>(relay, worker, reconciliação)"]
    end
    subgraph app["application"]
        uc["Use cases<br/>(transação local)"]
        ports["Ports de saída<br/>(interfaces)"]
    end
    subgraph domain["domain (sem frameworks)"]
        agg["Aggregates / VOs<br/>máquina de estados<br/>invariantes"]
    end
    subgraph infra_out["infrastructure (driven adapters)"]
        jpa["Persistência JPA/JDBC"]
        outbox["Outbox writer"]
        inbox["Inbox"]
        prov["Provider adapter (payments)"]
    end
    rest --> uc
    listener --> uc
    sched --> uc
    uc --> agg
    uc --> ports
    jpa -. implementa .-> ports
    outbox -. implementa .-> ports
    inbox -. implementa .-> ports
    prov -. implementa .-> ports
```

## 4. Sequência — Fluxo A (happy path)

```mermaid
sequenceDiagram
    autonumber
    participant C as Cliente
    participant O as Orders
    participant K as Kafka
    participant I as Inventory
    participant P as Payments
    participant S as Provider (sim)

    C->>O: POST /api/v1/orders (Idempotency-Key)
    O->>O: TX: idempotency + Order(PENDING) + outbox(orders.created)
    O-->>C: 201 {orderId, PENDING} + Location
    O->>K: relay publica orders.created (key=orderId)
    K->>I: orders.created
    I->>I: TX: inbox + lock stock + Reservation(RESERVED) + outbox(inventory.reserved)
    I->>K: relay publica inventory.reserved
    K->>P: inventory.reserved
    P->>P: TX: inbox + Payment(PENDING)
    P->>P: worker: TX curta claim → PROCESSING
    P->>S: authorize(idempotencyKey=paymentId) [sem TX aberta]
    S-->>P: AUTHORIZED
    P->>P: TX: AUTHORIZED + outbox(payments.authorized)
    P->>K: relay publica payments.authorized
    K->>O: payments.authorized
    O->>O: TX: inbox + lock order + CONFIRMED + outbox(orders.confirmed)
    O->>K: relay publica orders.confirmed
    K->>I: orders.confirmed
    I->>I: TX: inbox + RESERVED→CONFIRMED (reserved-=q, sold+=q)
```

## 5. Sequência — Fluxo B (estoque insuficiente)

```mermaid
sequenceDiagram
    autonumber
    participant C as Cliente
    participant O as Orders
    participant K as Kafka
    participant I as Inventory
    C->>O: POST /api/v1/orders
    O-->>C: 201 PENDING
    O->>K: orders.created
    K->>I: orders.created
    I->>I: TX: inbox + lock stock + Reservation(REJECTED, INSUFFICIENT_STOCK) + outbox
    Note over I: saldos inalterados
    I->>K: inventory.insufficient-stock
    K->>O: inventory.insufficient-stock
    O->>O: TX: inbox + PENDING→CANCELLED (INSUFFICIENT_STOCK)
```

## 6. Sequência — Fluxo C (pagamento negado, com chegada fora de ordem)

```mermaid
sequenceDiagram
    autonumber
    participant O as Orders
    participant K as Kafka
    participant I as Inventory
    participant P as Payments
    Note over O,P: pedido PENDING, reserva RESERVED
    P->>P: provider recusa → TX: DENIED + outbox(payments.denied)
    P->>K: payments.denied
    par grupo inventory-service.payments.denied
        K->>I: payments.denied
        I->>I: TX: inbox + RESERVED→RELEASED (available+=q) + outbox(inventory.released)
        I->>K: inventory.released
    and grupo orders-service.payments.denied
        K->>O: payments.denied
        O->>O: TX: PENDING→CANCELLATION_PENDING
    end
    K->>O: inventory.released
    O->>O: TX: CANCELLATION_PENDING→CANCELLED (PAYMENT_DENIED)
    Note over O: Se released chegar antes de denied:<br/>PENDING→CANCELLED e o denied posterior vira no-op
```

## 7. Sequência — Recuperação de pagamento com resposta perdida (E2E-10)

```mermaid
sequenceDiagram
    autonumber
    participant W as Payments worker
    participant DB as payments_db
    participant S as Provider (sim)
    W->>DB: claim PENDING→PROCESSING (attempt=1)
    W->>S: authorize(key=paymentId)
    S->>S: registra AUTHORIZED
    S--xW: timeout (resposta perdida)
    W->>DB: PROCESSING→UNKNOWN (next_attempt_at=+5s)
    Note over W: payments.denied NÃO é emitido
    W->>DB: claim UNKNOWN→PROCESSING (attempt=2)
    W->>S: getStatus(key=paymentId)
    S-->>W: AUTHORIZED (mesma transação lógica)
    W->>DB: TX: AUTHORIZED + outbox(payments.authorized)
```

## 8. Sequência — Falha prolongada → DLT → replay auditado (Fase 5, E2E-12)

Reproduz `ReliabilityIT.anOutageLongerThanTheRetryBudgetParksTheEventAndTheAuditedReplayRecoversItOnce`. Classes: `DeadLetterErrorHandlers` (retry e DLT), `DltReplayer`, `ReplayPolicy`, `ReplayAuditLog`, `ReadinessCheck` (`ops-cli`).

```mermaid
sequenceDiagram
    autonumber
    participant K as Kafka orders.created
    participant I as Inventory (consumer)
    participant PG as PostgreSQL
    participant DLT as orders.created.inventory-service.dlt
    participant Op as Operador (ops-cli)
    participant A as saga.ops.dlt-replays
    K->>I: orders.created (eventId E)
    loop 8 entregas, ~91 s (1→2→4→8→16→30→30 s)
        I->>PG: TX inbox + reserva
        PG--xI: socket timeout (banco congelado)
    end
    I->>DLT: registro original + kafka_dlt-* + x-error-category=TECHNICAL
    Note over I,K: offset confirmado: a partição não fica bloqueada
    Note over PG: banco volta — nada é reprocessado sozinho
    Op->>DLT: list → ELIGIBLE (TECHNICAL, 0 replays)
    Op->>I: GET /actuator/health/readiness → 200
    Op->>A: STARTED (operador, motivo)
    Op->>K: mesmo key/value (eventId E) + x-replay-of, x-replay-count=1
    Op->>A: REPLAYED (orders.created:p:o)
    K->>I: orders.created (eventId E)
    I->>PG: TX inbox(E) + reserva + outbox(inventory.reserved)
    Op->>DLT: status → CONSUMED
    Op->>K: novo replay? → SKIPPED_ALREADY_REPLAYED (nada publicado)
    K->>I: republicação duplicada de E
    I->>PG: inbox(E) já existe → descartado, sem efeito
```

## 9. Reconciliação local — diagnostica, não decide (Fase 5)

Sem orquestrador e sem chamadas entre serviços: cada job lê só o próprio banco (o Payments também consulta o próprio provedor). Classes: `OrderReconciliationJob`/`ReconcileStalledOrdersUseCase`, `InventoryReconciliationJob`/`ReconcileInventoryUseCase`, `PaymentReconciliationJob`/`ReconcilePaymentsUseCase`.

```mermaid
flowchart LR
    subgraph Orders
        O1[PENDING ou CANCELLATION_PENDING<br/>sem evidência há 2 min] --> O2[marca stalled_since<br/>status NÃO muda]
        O2 --> O3[gauge saga.orders.stalled + WARN<br/>→ procurar o evento nas DLTs]
    end
    subgraph Inventory
        I1[RESERVED há 10 min] --> I2[gauge + WARN<br/>estoque NÃO é liberado - D14]
        I3[saldos x reservas] --> I4[INV-13 violada → ERROR<br/>sem correção automática]
    end
    subgraph Payments
        P1[UNKNOWN / revisão manual 30 min] --> P2[gauges + WARN<br/>nunca vira DENIED]
        P3[decisões finais novas<br/>desde o checkpoint] --> P4[consulta ao provedor<br/>com a mesma chave]
        P4 --> P5[divergência → ERROR + gauge<br/>nada é cobrado nem compensado]
    end
    DLT[(8 DLTs)] -.->|replay manual auditado| Orders
    DLT -.-> Inventory
    DLT -.-> Payments
```

## 10. Observabilidade — instrumentação, coleta e exportação (Fase 6)

Como implementado ([ADR-010](../adr/ADR-010-distributed-observability.md), [guia](../operations/observability.md)). As setas pontilhadas são telemetria: nenhuma decisão de negócio depende delas.

```mermaid
flowchart LR
    subgraph Svc["Cada serviço (Spring Boot)"]
        direction TB
        A["Adapters: HTTP, listeners Kafka,<br/>worker de pagamento, relay do outbox"]
        OBS["Micrometer Observation<br/>saga.step · payment.provider · saga.reconciliation"]
        TR["Micrometer Tracing → OTel SDK<br/>(W3C traceparent)"]
        MDC["Logback JSON + MDC<br/>traceId · orderId · eventId"]
        REG["Registry Prometheus<br/>/actuator/prometheus"]
        A --> OBS
        OBS --> TR
        OBS --> REG
        TR --> MDC
    end
    TR -. "OTLP/HTTP (lote assíncrono)" .-> COL["OpenTelemetry Collector"]
    MDC -. "OTLP/HTTP (appender OTel)" .-> COL
    COL -. traces .-> JAE["Jaeger"]
    COL -. logs .-> LOKI["Loki"]
    PROM["Prometheus<br/>+ 14 regras de alerta"] -. "scrape 15 s" .-> REG
    GRAF["Grafana<br/>4 dashboards"] --> PROM
    GRAF --> LOKI
    GRAF --> JAE
```

## 11. Observabilidade — um pedido, um trace, três serviços (Fase 6)

O contexto viaja **com o fato**: na linha do outbox (as três bases), no header Kafka e na linha do pagamento. Por isso o relay (outra thread), o worker (outra thread ou instância) e um restart não quebram o trace.

```mermaid
sequenceDiagram
    autonumber
    actor C as Cliente
    participant O as Orders
    participant K as Kafka
    participant I as Inventory
    participant P as Payments
    C->>O: POST /api/v1/orders (span raiz)
    O->>O: order.create → outbox_events.traceparent (mesma transação)
    O-->>K: relay: span "outbox publish" filho do traceparent gravado → orders.created (header traceparent)
    K-->>I: consumer span filho do header
    I->>I: stock.reserve → outbox_events.traceparent
    I-->>K: outbox publish → inventory.reserved
    K-->>P: consumer span
    P->>P: payment.request → payments.traceparent
    P->>P: worker: "payment attempt" filho de payments.traceparent → payment provider authorize
    P-->>K: outbox publish → payments.authorized
    K-->>O: order.confirm → outbox publish → orders.confirmed
    K-->>I: stock.confirm
    Note over O,P: Jaeger mostra a árvore inteira, o Loki filtra os logs pelo trace_id e o Prometheus mede sem nenhum id como label
```
