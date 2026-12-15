# Inventory Service — arquitetura implementada

> **Registro da implementação.** Este documento descreve o serviço como ele foi entregue e preserva o contexto daquele momento (inclusive o que ainda não existia). Para o estado atual, veja o [README do módulo](../../inventory-service/README.md), os [diagramas](diagrams.md) e as [máquinas de estado](state-machines.md).

> Descreve o **código que existe** no fim da Fase 3. O Inventory já consome `orders.created`, `orders.confirmed` e `payments.denied`, mas **os produtores de `orders.confirmed` e `payments.denied` só existem a partir da Fase 4**: até lá, esses fluxos são exercitados com eventos publicados pelos testes (e manualmente no smoke). A saga completa ainda **não** roda de ponta a ponta.
> Decisões: [ADR-002](../adr/ADR-002-bounded-contexts-and-hexagonal.md), [ADR-005](../adr/ADR-005-transactional-outbox-polling.md), [ADR-006](../adr/ADR-006-transactional-inbox-idempotency.md), [ADR-007](../adr/ADR-007-inventory-concurrency-control.md), [ADR-013](../adr/ADR-013-event-contract-versioning.md), [ADR-014](../adr/ADR-014-timeouts-retries-reconciliation.md). Evidências: [phase-3.md](../testing/evidence/phase-3.md).

## 1. Camadas e classes principais

```mermaid
flowchart LR
    subgraph infrastructure
        WEB["web<br/>ProductController<br/>StockReservationController<br/>ApiExceptionHandler"]
        LST["messaging (entrada)<br/>InventoryEventListeners<br/>IncomingPayloads"]
        PUB["messaging (saída)<br/>OutboxInventoryEventPublisher<br/>JdbcProcessedEvents"]
        PERS["persistence (JDBC)<br/>JdbcStockLevelRepository<br/>JdbcStockReservationRepository<br/>JdbcProductRepository · JdbcStockAdjustmentStore<br/>JdbcInventoryViews"]
        CFG["config<br/>InventoryConfiguration<br/>KafkaConsumerConfiguration<br/>InboxPurgeJob"]
    end
    subgraph application
        UC["usecase<br/>ReserveStockUseCase<br/>ConfirmStockReservationUseCase<br/>ReleaseStockReservationUseCase<br/>(ReservationTransitions)<br/>CreateProductUseCase · AdjustStockUseCase<br/>CatalogQueries"]
        PORTS["port.out<br/>ProcessedEvents · InventoryEventOutbox<br/>ProductRepository · StockLevelRepository<br/>StockReservationRepository · StockAdjustmentStore<br/>InventoryViews · IdGenerator"]
    end
    subgraph domain
        DOM["product: Product, ProductName<br/>stock: StockLevel<br/>reservation: StockReservation,<br/>ReservationPolicy, TransitionResult<br/>shared: Money"]
    end
    subgraph messaging-support
        MS["JdbcInbox · EnvelopeReader<br/>DeadLetterErrorHandlers<br/>OutboxWriter · OutboxRelay"]
    end
    WEB --> UC
    LST --> UC
    UC --> PORTS
    UC --> DOM
    PERS -. implementa .-> PORTS
    PUB -. implementa .-> PORTS
    PUB --> MS
    LST --> MS
    CFG --> UC
    CFG --> MS
```

| Camada | Pode depender de | Verificado por |
|---|---|---|
| `domain` | Só `java..` | `HexagonalArchitectureTest.domainDependsOnlyOnTheJdk` |
| `application` | `domain` e `@Transactional` | `applicationUsesOnlyDomainJdkAndTransactionalAnnotation`, `useCasesDoNotDependOnFrameworkStereotypes` |
| `domain` e `application` | Nunca `infrastructure` nem `messaging-support` | `innerLayersDoNotDependOnInfrastructureOrSharedMessaging` |
| `infrastructure.web` e `infrastructure.messaging` | Nunca `infrastructure.persistence` (só via casos de uso) | `adaptersDoNotCallEachOther` |

As regras rodam **sem** `allowEmptyShould`: com as camadas preenchidas, um pacote vazio faz o teste falhar (PEND-F1-02 resolvida).

**Persistência em JDBC explícito (decisão da Fase 3).** O Inventory usa `JdbcClient`, sem JPA. Todo caminho de escrita trava linhas com `SELECT ... FOR UPDATE` e relê o estado depois do lock. Com um *persistence context* do JPA, uma entidade já carregada na mesma transação poderia ser devolvida **sem** ser relida depois do lock, e a decisão seria tomada sobre um estado antigo. O SQL de lock fica visível no adapter (`JdbcStockLevelRepository.lock`). É detalhe de implementação do ADR-007 (que fala em `PESSIMISTIC_WRITE`, o equivalente JPA do mesmo `FOR UPDATE`), registrado como nota no próprio ADR.

## 2. Reserva: `orders.created` → decisão durável

```mermaid
sequenceDiagram
    autonumber
    participant K as Kafka orders.created
    participant L as InventoryEventListeners
    participant UC as ReserveStockUseCase
    participant DB as PostgreSQL inventory_db
    participant R as OutboxRelay
    participant KO as Kafka inventory.*
    K->>L: registro (key = orderId)
    L->>L: EnvelopeReader + validate() (erro de contrato → DLT imediata)
    L->>UC: ReserveStockCommand (1 transação)
    UC->>DB: INSERT processed_messages (1ª instrução)
    alt duplicata (PK violada)
        DB-->>UC: duplicate key → rollback
        L-->>K: offset confirmado (no-op, contador inbox.duplicates)
    else entrega nova
        UC->>DB: SELECT products
        UC->>DB: SELECT stock_levels ... FOR UPDATE (lock_timeout 2s)
        UC->>DB: SELECT stock_reservations WHERE order_id (depois do lock)
        alt já existe decisão
            UC->>DB: UPDATE processed_messages SET outcome = NO_OP (ou ANOMALY)
        else ReservationPolicy aceita
            UC->>DB: UPDATE stock_levels (available -= q, reserved += q)
            UC->>DB: INSERT stock_reservations (RESERVED, snapshot de preço)
            UC->>DB: INSERT outbox_events (inventory.reserved)
        else ReservationPolicy rejeita
            UC->>DB: INSERT stock_reservations (REJECTED, motivo)
            UC->>DB: INSERT outbox_events (inventory.insufficient-stock)
        end
        DB-->>UC: COMMIT
        L-->>K: offset confirmado (AckMode RECORD, só depois do commit)
    end
    loop relay (thread saga-outbox-relay)
        R->>DB: claim FOR UPDATE SKIP LOCKED
        R->>KO: send (key = orderId, causationId = eventId de orders.created)
        R->>DB: SENT (com fencing)
    end
```

**Por que a consulta da decisão vem depois do lock.** Duas entregas do mesmo pedido com `eventId`s diferentes (por exemplo, um bug do produtor) passam pela Inbox. Com o lock em `stock_levels`, a segunda espera a primeira terminar e, em `READ COMMITTED`, a consulta seguinte já enxerga a decisão gravada: o resultado é `NO_OP`, sem tocar nos saldos. Uma consulta feita **antes** do lock não bastaria, e é exatamente a corrida do achado I1 da referência. Para produto inexistente não existe linha para travar: aí a barreira final é `UNIQUE(order_id)`. A perdedora recebe `ReservationAlreadyExistsException`, a transação é desfeita, e o *retry* do error handler encontra a decisão e termina em `NO_OP`.

## 3. Confirmação e compensação

```mermaid
sequenceDiagram
    autonumber
    participant K as Kafka orders.confirmed / payments.denied
    participant L as InventoryEventListeners
    participant T as ReservationTransitions
    participant DB as PostgreSQL inventory_db
    K->>L: registro
    L->>T: ReservationEventCommand
    T->>DB: INSERT processed_messages (1ª instrução)
    T->>DB: SELECT stock_reservations (leitura simples, só para achar o produto)
    alt reserva inexistente / outra reservationId / REJECTED / valor ≠ snapshot
        T-->>L: erro semântico → DLT imediata (nunca compensa)
    else
        T->>DB: SELECT stock_levels ... FOR UPDATE (1º lock)
        T->>DB: SELECT stock_reservations ... FOR UPDATE (2º lock, relê o estado)
        T->>T: confirm() / release() → APPLIED · NO_OP · ANOMALY
        opt APPLIED
            T->>DB: UPDATE stock_levels e stock_reservations
            T->>DB: INSERT outbox_events (inventory.released, só na liberação)
        end
        opt NO_OP ou ANOMALY
            T->>DB: UPDATE processed_messages SET outcome
        end
    end
```

| Estado atual | `orders.confirmed` | `payments.denied` |
|---|---|---|
| `RESERVED` | `CONFIRMED`: `reserved -= q`, `sold += q` | `RELEASED`: `reserved -= q`, `available += q`, `inventory.released` |
| `CONFIRMED` | `NO_OP` | **`ANOMALY`** (nunca libera depois do pivô), log ERROR, `saga.anomalies` |
| `RELEASED` | **`ANOMALY`** (nunca confirma estoque devolvido), log ERROR | `NO_OP` |
| `REJECTED` | erro semântico → DLT | erro semântico → DLT |
| sem decisão | erro semântico → DLT | erro semântico → DLT (ausência de informação **não** autoriza compensação) |
| `amountCents` de `payments.denied` ≠ total reservado | — | erro semântico → DLT (evidência inconsistente não autoriza compensação) |

A ordem dos locks é sempre `stock_levels` → `stock_reservations` (ADR-007), também na reserva. Como cada transação trava no máximo uma linha de cada tabela nessa ordem, não há ciclo de espera e, portanto, não há *deadlock* entre os fluxos.

## 4. Erros de consumo (blueprint §15)

| Categoria | Exemplos | Tratamento |
|---|---|---|
| Técnica | banco fora, `lock_timeout` (SQLSTATE 55P03 → `CannotAcquireLockException`), decisão concorrente (`ReservationAlreadyExistsException`) | retry bloqueante no lugar: 1s → 30s com jitter, 8 entregas no total (≈ 91s de espera); depois `<tópico>.inventory-service.dlt` |
| Contrato | JSON inválido, campo ausente, `schemaVersion` ≠ 1, enum desconhecido (`paymentType`, `reason`), chave Kafka ≠ `orderId`, `correlationId` ≠ `orderId`, produtor inesperado; também as exceções que o Spring Kafka nunca repete (desserialização, conversão) | DLT imediata, header `x-error-category: CONTRACT` |
| Semântica | reserva inexistente, `reservationId` ou valor divergente, decisão `REJECTED`, saldos corrompidos (`StockInvariantViolationException`) | DLT imediata, header `x-error-category: SEMANTIC` |

Se a própria DLT não puder ser escrita, o recoverer falha depois de uma pausa de 30s (evita girar sem parar), o offset **não** é confirmado e o registro é entregue de novo (`DeadLetterErrorHandlersIT.theOffsetIsNotCommittedWhileTheDeadLetterTopicCannotBeWritten`). O handler aplicado a cada container é verificado explicitamente (`InventoryEventFlowIT.everyListenerContainerUsesTheDeadLetterErrorHandler`). O replay manual da DLT é da Fase 5.

## 5. Garantias e onde estão provadas

| Garantia | Mecanismo | Teste |
|---|---|---|
| Sem overselling (INV-01) | Lock da linha + `StockLevel.reserve` + `CHECK` ≥ 0 | `StockConcurrencyIT.theLastUnitIsReservedExactlyOnceUnderContention` (12 threads, 1 unidade), `manyBuyersNeverOversellAScarceProduct` (20 threads) |
| Uma decisão por pedido (INV-03) | Inbox + consulta depois do lock + `UNIQUE(order_id)` | `concurrentDeliveriesOfTheSameEventProduceOneEffect` (8 entregas simultâneas), `differentEventsForTheSameOrderTakeOneDecisionEvenWithoutARowToLock` |
| Confirmado e liberado são exclusivos (INV-02) | Máquina de estados + lock da reserva + `CHECK` de timestamps | `confirmationAndCompensationRacingOnOneReservationApplyExactlyOne` (5 rodadas), `InventoryEventFlowIT.aConfirmedReservationIsNeverReleased` |
| Uma liberação por reserva (INV-04) | Transição só a partir de `RESERVED` + Inbox | `InventoryEventFlowIT.paymentsDeniedReleasesTheReservationExactlyOnce…` (mesmo evento 2×) |
| Evento repetido sem efeito repetido (INV-10) | Inbox `(consumer_name, event_id)` | `aDuplicatedOrdersCreatedHasNoSecondEffect`, `redeliveryAfterAConsumerRestartIsAbsorbedByTheInbox` |
| `reserved` = Σ reservas `RESERVED` (INV-13) | Toda movimentação na mesma transação da reserva | Verificado ao fim dos testes de concorrência (`assertReservedMatchesReservations`); a reconciliação periódica é da Fase 5 |
| Lock não fica preso para sempre | `lock_timeout=2s` na conexão | `aMovementWaitingLongerThanTheLockTimeoutFailsAsRetryableAndLeavesNoTrace` |
| Nenhum evento perdido com o broker fora | Decisão e outbox na mesma transação | `InventoryKafkaOutageIT` |
| A constraint é a última defesa | `CHECK`s e `UNIQUE` no PostgreSQL (inclusive: decisão rejeitada sem preço, timestamps só no estado terminal correspondente) | `InventorySchemaIT` (9 testes) |

## 6. Mapa para a explicação em vídeo

| Conceito | Onde mostrar |
|---|---|
| Aggregates e máquina de estados | `domain/reservation/StockReservation.java` (`confirm`, `release`) e `StockReservationTest` |
| Política de reserva | `domain/reservation/ReservationPolicy.java` |
| Saldos e invariantes | `domain/stock/StockLevel.java` e `0004-create-stock-levels.sql` |
| Lock pessimista e ordem dos locks | `JdbcStockLevelRepository.lock`, `ReservationTransitions.apply`, `ReserveStockUseCase.execute` |
| Inbox | `messaging-support/.../inbox/JdbcInbox.java` e `AbstractJdbcInboxIT.aConcurrentDuplicateWaitsForTheFirstDeliveryAndThenFails` |
| Outbox no Inventory | `OutboxInventoryEventPublisher` (causationId = evento consumido) |
| Concorrência real | `StockConcurrencyIT` |
| Erros e DLT | `KafkaConsumerConfiguration`, `DeadLetterErrorHandlers`, `InventoryEventFlowIT.aContractViolationGoesToTheDeadLetterTopic…` |
| Contratos | `contracts/events/inventory.*/v1.schema.json`, `InventoryEventContractTest`, `ConsumedEventContractTest` |
| Exemplos reais (HTTP, PostgreSQL, Kafka, DLT) | [phase-3.md §3](../testing/evidence/phase-3.md#3-exemplos-reais-para-documentação-e-vídeo) |

## 7. Limitações conhecidas desta fase

- **Payments não existe** (Fase 4): `inventory.reserved` é publicado, mas ninguém o consome ainda; `orders.confirmed` e `payments.denied` só chegam por testes. Os pedidos continuam `PENDING` no Orders, que ainda não consome `inventory.*`.
- **Sem reconciliação** de reservas `RESERVED` antigas nem verificação periódica de INV-13 (Fase 5). Reservas nunca expiram por tempo (D14).
- ~~Sem replay de DLT e sem métricas/alertas de DLT~~: resolvidos na Fase 5 (replay auditado pelo `ops-cli`) e na Fase 6 (`saga_dlt_records`, `saga_dlt_published_total`, alerta `DeadLetterRecordsRetained`, `/actuator/prometheus`).
- **Produto quente:** pedidos do mesmo produto são serializados no lock (risco R-01, aceito no ADR-007). Sob contenção forte, o `lock_timeout` de 2s vira retry, não erro de negócio.
- **Preço imutável e sem desativação por API** na v1: `PRODUCT_INACTIVE` existe no domínio e no contrato, mas só pode ser provocado direto no banco.
- **Ajustes de estoque sem autenticação** (como toda a API da v1) e sem expiração da chave: a linha em `stock_adjustments` é a trilha de auditoria.
- Uma linha corrompida manualmente no banco (que as `CHECK`s impedem) seria rejeitada pelo domínio ao ser lida com `DomainValidationException` e classificada como erro de contrato, embora o defeito esteja no dado e não na mensagem.
- Os headers da DLT carregam a mensagem e o stack trace da exceção (padrão do Spring Kafka). É aceitável para um tópico interno da demonstração, mas pode conter detalhes de SQL.
- O PostgreSQL guarda o envelope do outbox em `jsonb`, que reordena as chaves e normaliza espaços do JSON publicado. O conteúdo é o mesmo e os consumidores leem JSON por nome de campo, mas o texto publicado não é byte a byte igual ao serializado pela aplicação.
