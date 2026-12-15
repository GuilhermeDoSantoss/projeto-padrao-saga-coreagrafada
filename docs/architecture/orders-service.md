# Orders Service — arquitetura implementada

> **Registro da implementação.** Este documento descreve o serviço como ele foi entregue e preserva o contexto daquele momento (inclusive o que ainda não existia). Para o estado atual, veja o [README do módulo](../../orders-service/README.md), os [diagramas](diagrams.md) e as [máquinas de estado](state-machines.md).

> Descreve o **código que existe** no fim da Fase 2. Os consumers de `payments.*` e `inventory.*` são da Fase 4 e aparecem só como trabalho futuro. Decisões: [ADR-002](../adr/ADR-002-bounded-contexts-and-hexagonal.md), [ADR-005](../adr/ADR-005-transactional-outbox-polling.md), [ADR-008](../adr/ADR-008-state-machines-and-compensation.md), [ADR-013](../adr/ADR-013-event-contract-versioning.md). Evidências: [phase-2.md](../testing/evidence/phase-2.md).

## 1. Camadas e classes principais

```mermaid
flowchart LR
    subgraph infrastructure
        WEB["web<br/>OrderController<br/>ApiExceptionHandler"]
        PERS["persistence<br/>JpaOrderRepository<br/>JdbcIdempotencyKeyStore"]
        MSG["messaging<br/>OutboxOrderEventPublisher"]
        CFG["config<br/>OrdersConfiguration<br/>IdempotencyKeyPurgeJob"]
    end
    subgraph application
        UC["usecase<br/>PlaceOrderUseCase<br/>OrderPlacementTransactions<br/>GetOrderUseCase"]
        PORTS["port.out<br/>OrderRepository · IdempotencyKeyStore<br/>OrderEventOutbox · OrderIdGenerator"]
    end
    subgraph domain
        ORDER["order<br/>Order (aggregate)<br/>value objects · OrderStatus<br/>OrderPlaced · OrderConfirmed"]
    end
    subgraph messaging-support
        OUT["OutboxWriter<br/>OutboxRelay (+Scheduler)"]
    end
    WEB --> UC
    UC --> PORTS
    UC --> ORDER
    PERS -. implementa .-> PORTS
    MSG -. implementa .-> PORTS
    MSG --> OUT
    CFG --> UC
```

| Camada | Pode depender de | Verificado por |
|---|---|---|
| `domain` | Só `java..` | `HexagonalArchitectureTest.domainDependsOnlyOnTheJdk` |
| `application` | `domain` e `@Transactional` | `applicationUsesOnlyDomainJdkAndTransactionalAnnotation` |
| `domain` e `application` | Nunca `infrastructure` nem `messaging-support` | `innerLayersDoNotDependOnInfrastructureOrSharedMessaging` |
| `infrastructure.web` | Casos de uso; nunca persistência, mensageria, JPA ou JDBC | `webAdaptersReachPersistenceOnlyThroughUseCases` |

Os casos de uso são classes Java simples, declaradas como `@Bean` em `OrdersConfiguration`. A camada de aplicação não usa estereótipos do Spring.

## 2. Criação de um pedido (HTTP → MySQL → Kafka)

```mermaid
sequenceDiagram
    autonumber
    participant C as Cliente
    participant API as OrderController
    participant UC as PlaceOrderUseCase
    participant TX as OrderPlacementTransactions
    participant DB as MySQL orders_db
    participant R as OutboxRelay
    participant K as Kafka orders.created
    C->>API: POST /api/v1/orders (Idempotency-Key)
    API->>UC: PlaceOrderCommand (VOs validados)
    UC->>TX: findReplay (tx somente leitura)
    TX->>DB: SELECT order_idempotency_keys
    alt chave nova
        UC->>TX: create (1 transação)
        TX->>DB: INSERT orders (PENDING)
        TX->>DB: INSERT order_idempotency_keys
        TX->>DB: INSERT outbox_events (PENDING)
        DB-->>TX: COMMIT
        API-->>C: 201 Location, Idempotent-Replayed: false
    else mesma chave e mesmo payload
        API-->>C: 201 resposta original, Idempotent-Replayed: true
    else mesma chave e outro payload
        API-->>C: 409 IDEMPOTENCY_KEY_REUSED
    end
    loop a cada 500 ms (thread saga-outbox-relay)
        R->>DB: claim FOR UPDATE SKIP LOCKED → IN_FLIGHT, lease 60 s, attempts+1
        R->>K: send (key = orderId, headers event-id/event-type/schema-version)
        K-->>R: ack (acks=all, idempotence)
        R->>DB: UPDATE SENT WHERE lease_owner = me AND attempts = n
    end
```

**Concorrência na mesma chave:** a segunda transação bloqueia no índice da PK `idempotency_key` até a primeira terminar. Depois recebe *duplicate key*, a transação inteira (pedido e outbox) é desfeita, e a requisição é respondida como **replay** do vencedor, numa transação nova. Evidência: 10 requisições simultâneas resultam em 1 pedido e 1 evento (`OrderApiIT`).

## 3. Outbox relay — estados e garantias

```mermaid
stateDiagram-v2
    [*] --> PENDING: OutboxWriter.append (na transação de negócio)
    PENDING --> IN_FLIGHT: claim (SKIP LOCKED + lease + attempts+1)
    IN_FLIGHT --> SENT: ack do broker e fencing ok
    IN_FLIGHT --> PENDING: erro retriável → backoff (1 s … 60 s, jitter)
    IN_FLIGHT --> PARKED: erro do próprio registro (ex. RecordTooLarge) ou 10 falhas não classificadas
    IN_FLIGHT --> IN_FLIGHT: lease expirado → outro relay assume (mesmo eventId)
    SENT --> [*]
```

| Garantia | Mecanismo | Teste |
|---|---|---|
| Nenhum evento é perdido depois do commit | Pedido e outbox na mesma transação; `OutboxWriter` recusa execução fora de transação | `writerCommitsAndRollsBackTogether…`, `writerRefusesToRunOutsideATransaction` |
| `SENT` só com confirmação do broker | `markSent` depois de `future.get` | `keepsEventsPendingWhileTheBrokerIsDown…` (MySQL, PostgreSQL e serviço real) |
| Nenhum lock durante I/O de rede | Claim numa transação curta; envio fora dela | Leitura de `OutboxRelay.runOnce` |
| Relay "zumbi" não sobrescreve | `WHERE lease_owner = ? AND attempts = ?` (fencing) | `republishesWithTheSameEventIdAfterACrashAndFencesTheStaleRelay` |
| Ordem por pedido | `NOT EXISTS` de evento anterior não enviado do mesmo agregado; chave Kafka = `orderId` | `preservesPublicationOrderPerAggregate` |
| Relays concorrentes não duplicam | `FOR UPDATE SKIP LOCKED` | `concurrentRelaysNeverClaimTheSameEvent` (60 eventos, 2 relays) |
| Um claim só trava as linhas que devolve | Duas consultas na ordem do índice `(status, next_attempt_at)`; sem *filesort* | `aClaimLocksOnlyTheRowsItReturns` (MySQL e PostgreSQL) |
| O ciclo cabe no lease mesmo com o broker fora | Prazo começa antes dos envios; o lote para no 1º erro síncrono retriável | `aSynchronousSendFailureEndsTheCycleWithoutBlockingOnEveryRecord` |
| Indisponibilidade nunca estaciona eventos | Autenticação, autorização, versão e interrupção são retriáveis; só erros do registro vão para `PARKED` | `OutboxUnitTest.environmentProblemsAreRetriedNotParked` |
| O relay não para em silêncio nem continua em estado desconhecido | Falha operacional (`RuntimeException`): log e nova tentativa no próximo ciclo. Erro fatal da JVM (`Error`): log com stack trace, relay parado, health `outboxRelay` DOWN no grupo de *liveness* (o orquestrador reinicia o processo). Um lote cheio sem progresso espera o próximo ciclo. | `OutboxRelaySchedulerTest`, `OutboxRelayHealthIndicatorTest`, `OrderApiIT.livenessIncludesTheOutboxRelay` |
| Duplicata possível e identificável | Mesmo `eventId` em toda republicação (*at-least-once*) | Teste de crash do relay |
| Nada é descartado em silêncio | `PARKED` com `last_error`; nunca `DELETE` | `parksEventsThatCanNeverBePublished` |

**Tempos (orders-service):** `delivery.timeout.ms` 30 s < `send-timeout` do relay 40 s < lease 60 s. O producer reporta a própria falha antes de o relay desistir, e o relay finaliza antes de o lease expirar. `max.block.ms` 10 s limita a espera por metadados com o broker fora.

## 4. Mapa para a explicação em vídeo

| Conceito | Onde mostrar |
|---|---|
| Aggregate e máquina de estados | `orders-service/.../domain/order/Order.java` (`onPaymentAuthorized`, `onStockReleased`) e `OrderTest` (tabela parametrizada) |
| Idempotência HTTP | `PlaceOrderUseCase.execute`, `OrderPlacementTransactions`, `JdbcIdempotencyKeyStore.claim`, `0004-create-order-idempotency-keys.sql` (collation binária) |
| Transação pedido + outbox | `OrderPlacementTransactions.create` e `OutboxOrderEventPublisher` |
| Relay com lease e fencing | `messaging-support/.../outbox/OutboxRelay.java` (`claim`, `markSent`, `markFailed`) |
| Contrato do evento | `contracts/events/orders.created/v1.schema.json` e `OrdersCreatedContractTest` |
| Falha do broker e reinício | `OrderOutboxResilienceIT` |
| Erros RFC 9457 | `ApiExceptionHandler` e exemplos em [phase-2.md §3](../testing/evidence/phase-2.md#3-exemplos-reais-para-documentação-e-vídeo) |

## 5. Limitações conhecidas desta fase

- O Orders ainda **não consome** eventos: os pedidos ficam em `PENDING` até a Fase 4. As transições já existem e são testadas no domínio.
- A chave idempotente é **global**, porque não há autenticação na v1. Com identidade, a PK passa a ser `(principal, key)`.
- Desde a Fase 6, `traceparent` gravado no outbox e propagado; o `traceId` no Problem Details ainda não existe (PEND-F6-02).
- Swagger UI e `/v3/api-docs` ficam habilitados em qualquer ambiente até existirem os perfis (PEND-F1-01 e PEND-F2-03).
- Ordem por agregado: o relay publica no máximo **um** evento pendente por pedido em cada ciclo. Isso basta para o volume da v1 (≤ 2 eventos por pedido no Orders).
- A ordem por agregado usa o `created_at` gravado pela aplicação; relógios divergentes entre instâncias poderiam inverter eventos do mesmo pedido gravados quase ao mesmo tempo (não ocorre hoje: um evento por pedido).
- Um evento `PARKED` bloqueia os eventos seguintes do mesmo pedido até ser reenfileirado (*head-of-line*, intencional). O procedimento de reenfileiramento é da Fase 5 (PEND-F2-05).
- `OrderSnapshot` ainda não carrega `stalled_since`, e a entidade não tem `@Version`: as atualizações da Fase 4 precisam incluir os dois (ou lock pessimista, como prevê o blueprint) antes de alterar pedidos existentes (PEND-F2-08).
