# Saga Commerce — Blueprint da Fase 0

> **Status:** aprovado com ajustes em 2026-12-14 (seção 28). Este documento não contém código de aplicação.
> **Data:** 2026-12-14.
> **Documentos complementares:** [análise da referência](reference-analysis.md) · [catálogo de eventos](../events/event-catalog.md) · [máquinas de estado](state-machines.md) · [diagramas](diagrams.md) · [ADRs](../adr/README.md) · [estratégia de testes](../testing/test-strategy.md) · [infraestrutura e capacidade](../operations/infrastructure-and-capacity.md) · [fontes consultadas](../references.md)

---

## 1. Executive Summary

O Saga Commerce é uma plataforma demonstrativa de processamento distribuído de pedidos. São três microsserviços Java 21 com Spring Boot (Orders, Inventory e Payments), cada um com banco próprio, coordenados por uma **Saga coreografada** sobre **Apache Kafka**. A publicação de eventos usa **Transactional Outbox** com polling, e o consumo usa **Inbox transacional**.

O desenho parte da referência `vsouzx/choreography-saga-pattern` e corrige riscos encontrados no código dela. Os dois críticos são reserva duplicada por corrida na verificação de idempotência e liberação de estoque sem checar o status da reserva. As principais escolhas próprias:

1. **Máquinas de estado guardadas** em todos os aggregates, com no-op para repetição e `ANOMALY` para contradição.
2. **Decisão de reserva durável** (`RESERVED` ou `REJECTED`) com `UNIQUE(order_id)`. A idempotência de negócio não depende da retenção da Inbox nem da Outbox.
3. **Orders também consome `payments.denied`** para representar `CANCELLATION_PENDING`. O cancelamento definitivo só acontece com evidência de compensação (`inventory.released`).
4. **Pagamento em duas etapas transacionais**, com a chamada ao provedor fora da transação. Existem o estado `UNKNOWN`, uma chave idempotente estável e reconciliação. Timeout nunca vira recusa.
5. **Relay com lease e fencing**. Uma indisponibilidade do Kafka nunca descarta nem "estaciona" eventos.
6. **Reconciliação local por serviço**, sem orquestrador disfarçado.
7. **Infraestrutura enxuta** para um notebook com 4 GB de RAM e sem AVX: Kafka em KRaft, perfis de Docker Compose e observabilidade opcional.

As **15 decisões foram aprovadas em 2026-12-14**, com ajustes em D2 (análise de licença, ADR-016), D4 (aprovação condicional) e D6 (409). Ver seção 28.

---

## 2. Product Vision

### 2.1. Problema de negócio

Um e-commerce precisa confirmar pedidos apenas quando há estoque reservado **e** pagamento autorizado. Esses dados pertencem a domínios com bancos independentes, então não existe transação ACID global. Sem coordenação explícita, surgem pedidos confirmados sem estoque, estoque preso em pedidos cancelados, cobranças duplicadas e eventos perdidos.

### 2.2. Personas

| Persona | Necessidade | Como o sistema atende |
|---|---|---|
| **Cliente da API** (front-end, integrador, script de demo) | Criar um pedido sem duplicar e saber em que estado ele está | `POST` idempotente, `201` imediato e `GET` com estado explícito, inclusive intermediário |
| **Administrador de catálogo** | Cadastrar produto e preço e ajustar estoque com segurança | API mínima de catálogo com ajustes idempotentes e auditados |
| **Operador / SRE** | Descobrir por que um pedido não concluiu | Trace por pedido, logs correlacionados, métricas de saga e outbox, DLTs e marcação de sagas paradas |
| **Avaliador técnico** (recrutador, tech lead, comunidade) | Avaliar decisões de engenharia | ADRs, invariantes testadas, demonstrações de falha e README honesto sobre limitações |
| **Mantenedor** (o próprio autor) | Evoluir sem regressões | Hexagonal, testes em pirâmide e contratos versionados |

### 2.3. Proposta de valor

Demonstrar, com evidências executáveis, que dá para manter **consistência de negócio** entre serviços com **consistência eventual controlada**: estados intermediários visíveis, compensações exatamente uma vez e recuperação de falhas técnicas sem intervenção, salvo quando não há evidência suficiente para decidir.

### 2.4. Métricas de produto (definições)

| Métrica | Definição | Fonte |
|---|---|---|
| Pedidos iniciados | `count(orders.created)` | Orders, contador `saga_orders_started_total` |
| Pedidos confirmados / cancelados | contagem de transições para estado terminal, com rótulo `reason` | Orders, `saga_orders_finished_total{outcome,reason}` |
| Taxa de conclusão | confirmados / (confirmados + cancelados) em uma janela | derivada |
| Taxa de recusa por estoque | cancelados com `reason ∈ {INSUFFICIENT_STOCK, PRODUCT_UNAVAILABLE}` / terminais | derivada |
| Taxa de recusa por pagamento | cancelados com `reason = PAYMENT_DENIED` / terminais | derivada |
| Duração da saga (p50 e p95) | `terminal_at − created_at`, ambos no relógio do Orders | histograma `saga_duration_seconds{outcome}` |
| Compensações | liberações aplicadas | Inventory, `inventory_compensations_total{result}` |
| Compensações pendentes | pedidos em `CANCELLATION_PENDING` | gauge no Orders |
| Sagas não resolvidas no prazo | pedidos com `stalled_since` marcado, por estado | gauge `saga_stalled_orders{state}` |
| Reprocessamento | duplicatas detectadas pela Inbox; replays de DLT | `inbox_duplicates_total{consumer}`, `dlt_replays_total` |
| Erros operacionais | erros de consumo por categoria; eventos `PARKED` | `consumer_errors_total{consumer,category}`, `outbox_parked_events` |
| Latência outbox → publicação | `published_at − created_at` | histograma `outbox_publish_lag_seconds{service}` |

**Critérios de aceitação propostos para o ambiente de demonstração.** Não são metas de produção. Os valores serão confirmados ou ajustados com a baseline medida na Fase 4:

1. Com todos os serviços saudáveis, 100% de um lote de 50 pedidos de demonstração chegam a um estado terminal.
2. Zero violações de invariantes no lote: a query de reconciliação de estoque retorna 0 linhas e não há anomalias.
3. Depois que o Kafka volta, `outbox_oldest_pending_age_seconds` retorna a 0 sem intervenção manual.
4. Nenhum evento `payments.denied` é emitido em cenários de timeout.
5. O p95 de `saga_duration_seconds` é **registrado e publicado** no README com a descrição da máquina. Não fixamos um número antes de medir.

---

## 3. Functional Requirements

| ID | Requisito |
|---|---|
| FR-01 | Criar pedido via `POST /api/v1/orders` com `Idempotency-Key`, um produto, quantidade de 1 a 100 e `paymentType ∈ {PIX, CREDIT_CARD}` (D5). |
| FR-02 | Responder `201` com `orderId`, `status = PENDING` e `Location`, sem aguardar a saga. |
| FR-03 | Consultar pedido via `GET /api/v1/orders/{orderId}` e exibir o estado persistido, inclusive intermediário. |
| FR-04 | Repetir a mesma requisição com a mesma chave devolve o mesmo recurso. A mesma chave com payload diferente é rejeitada sem efeito. |
| FR-05 | Cadastrar produtos com preço em centavos, consultar e listar produtos e consultar estoque. |
| FR-06 | Ajustar estoque (somar ou remover disponível) de forma idempotente e auditada. |
| FR-07 | Reservar estoque ao receber `orders.created`, sem overselling. |
| FR-08 | Rejeitar a reserva por estoque insuficiente, produto inexistente ou produto inativo. |
| FR-09 | Processar pagamento simulado após `inventory.reserved`, sem API pública de início de pagamento. |
| FR-10 | Confirmar o pedido após `payments.authorized` e confirmar a reserva após `orders.confirmed`. |
| FR-11 | Após `payments.denied`, liberar a reserva exatamente uma vez e cancelar o pedido só depois da liberação. |
| FR-12 | Expor leitura operacional de reservas por pedido (Inventory) e de pagamento por pedido (Payments). |
| FR-13 | Reconciliar estados parados em cada serviço, dentro do próprio domínio. |

## 4. Non-Functional Requirements

| ID | Categoria | Requisito |
|---|---|---|
| NFR-01 | Consistência | As 12 invariantes da seção 8.4 valem sob duplicatas, reentregas, concorrência e reinícios. |
| NFR-02 | Durabilidade | Nenhum evento gravado na outbox é descartado silenciosamente. |
| NFR-03 | Entrega | At-least-once ponta a ponta, com efeitos idempotentes. Não prometemos exactly-once. |
| NFR-04 | Recuperação | Falhas transitórias (Kafka, banco, provedor) se resolvem sem intervenção manual. Falhas permanentes ficam diagnosticáveis: DLT, `PARKED`, `requires_manual_review`. |
| NFR-05 | Observabilidade | Trace ponta a ponta por pedido. Logs com `traceId`, `correlationId`, `orderId` e `eventId`. Métricas da seção 2.4. |
| NFR-06 | Segurança | Sem segredos versionados. Portas apenas em `127.0.0.1`. Usuários de banco separados por serviço. Erros sanitizados. |
| NFR-07 | Recursos | O perfil `core` mais **um** serviço roda em 4 GB de RAM. A stack completa é documentada para máquinas com 8 GB ou mais (estimativa a validar na Fase 1). |
| NFR-08 | Compatibilidade | Sem dependência obrigatória que exija AVX. |
| NFR-09 | Manutenibilidade | Domínio sem frameworks, regra verificada por ArchUnit. Contratos versionados. |
| NFR-10 | Reprodutibilidade | Versões fixadas (sem tag `latest`). Build Maven reproduzível. README executável. |

## 5. Scope and Out of Scope

**Escopo da v1:** três serviços; um produto por pedido; preço definido pelo Inventory; pagamento simulado determinístico; os sete tópicos e oito DLTs; outbox, inbox e reconciliação; observabilidade com OTel, Jaeger, Loki, Prometheus e Grafana; Docker Compose em perfis; testes unitários, de integração, de contrato e E2E; documentação e roteiro de vídeo.

**Fora do escopo da v1:**
- Frontend; autenticação e autorização reais; multi-tenant.
- Pagamento real, gateway ou adquirente; boleto (D5); estorno e chargeback.
- Carrinho com vários itens; frete; cupons; impostos; múltiplas moedas.
- Cancelamento iniciado pelo cliente; expiração automática de reserva (D14).
- Notificações (webhook, SSE, e-mail).
- Quarto serviço de catálogo ou pricing; API Gateway; CQRS com modelo de leitura separado; Event Sourcing; Debezium; Redis (D7); Schema Registry.
- Alta disponibilidade do Kafka e dos bancos.
- Orquestração (Temporal, Camunda etc.), reservada para o projeto comparativo futuro.

---

## 6. Architecture Blueprint

### 6.1. Estilo

Microsserviços orientados a eventos, coordenados por **Saga coreografada**. Cada serviço reage a fatos publicados por outros e publica novos fatos depois de concluir a própria transação local. O Orders é **dono do estado do pedido**, mas **não emite comandos**: ele nunca diz ao Inventory ou ao Payments o que fazer.

**Classificação das transações da saga** (vocabulário de Chris Richardson, *Microservices Patterns*; os termos não vêm dos artigos do Workbook consultados):

| Passo | Tipo | Compensação |
|---|---|---|
| Criar pedido (`PENDING`) | compensável | cancelar pedido |
| Reservar estoque | compensável | liberar reserva |
| **Autorizar pagamento** | **pivô**: depois dele, a saga só avança | — |
| Confirmar pedido | retriável | — |
| Confirmar reserva | retriável | — |

A **recusa** de pagamento é o ponto de decisão do caminho de compensação. Depois de `payments.authorized`, só existem passos retriáveis, e nenhuma compensação é necessária ou permitida.

### 6.2. Comunicação

- Cliente → Orders e Cliente → Inventory (administração): REST síncrono.
- Entre serviços: **somente Kafka**. Não há HTTP síncrono no fluxo da saga.
- Payments → provedor simulado: porta `PaymentProviderPort` com adapter in-process (ADR-009).

### 6.3. Stack (versões verificadas no Maven Central em 2026-12-14)

| Componente | Versão proposta | Observação |
|---|---|---|
| Java | 21 LTS | Baseline obrigatória. Java 25 LTS como evolução futura. |
| Spring Boot | **4.2.0** (lançado em 2026-11-19), D1 aprovada | Compatibilidade verificada nos artefatos: springdoc 3.3.0 foi compilado contra o Boot 4.2.0; o BOM gerencia Spring Kafka 4.2.0, Testcontainers 2.0.5, JUnit Jupiter 6.1.3, Mockito 5.24.0, Jackson 3.1.8, Micrometer 1.18.0 e Micrometer Tracing 1.8.0. A execução real fica na Fase 1. |
| Spring Kafka / kafka-clients | 4.2.0 / 4.4.0 (gerenciados pelo BOM do Boot) | |
| Broker Kafka | `apache/kafka:4.3.2` (imagem JVM), KRaft | Último patch da linha 4.3, que é madura; clientes 4.4.0 são compatíveis com brokers 4.x. A 4.4.0 do broker foi lançada há pouco e não foi escolhida só por ser a mais nova. **Evitar `apache/kafka-native`** (ver risco R-15). |
| MySQL | `mysql:8.4.13` (linha LTS 8.4) | Tag confirmada no registry. |
| PostgreSQL | `postgres:18.7` | Tag confirmada no registry. A imagem 18 usa `/var/lib/postgresql` como volume. |
| Liquibase | 5.0.4 (gerenciado pelo BOM do Boot 4.2.0) | Licença FSL-1.1-ALv2 analisada no [ADR-016](../adr/ADR-016-liquibase-license.md). Telemetria desligada (`spring.liquibase.analytics-enabled=false`). |
| Testcontainers | 2.0.5 | |
| springdoc-openapi | 3.3.0 | |
| ArchUnit | `archunit` 1.5.1 (núcleo, teste) | Regras de dependência hexagonal. Usamos o núcleo dentro de testes JUnit comuns, sem o engine `archunit-junit5`, para não depender da compatibilidade dele com o JUnit 6. |
| Awaitility | 4.3.0 (gerenciado pelo BOM) | Sincronização sem `sleep`. Preferimos a versão testada pelo BOM em vez da 4.4.0. |
| Observabilidade | Micrometer Tracing (bridge OTel) + exportador OTLP; OTel Collector; Jaeger v2; Loki 3; Prometheus; Grafana | ADR-010 |

**Avaliadas e não incluídas na v1:** Redis (ADR-012); Resilience4j, porque o provedor é in-process e o timeout simples basta, sem justificativa para circuit breaker; Spring Security (seção 19); Debezium (ADR-005); biblioteca de ULID ou UUIDv7, porque um gerador próprio de cerca de 30 linhas é testado e fica atrás de uma porta (ADR-003).
**Servidor web:** Tomcat (padrão). Segundo meu conhecimento, o Spring Boot 4 removeu o suporte a Undertow. Isso será confirmado na Fase 1.
**Kafka UI:** perfil `tools`, opcional. A imagem será avaliada na Fase 1, priorizando o fork mantido (`kafbat/kafka-ui`), também a confirmar.

### 6.4. Organização do repositório (proposta)

```text
projeto-padrao-saga-coreagrafada/        # repositório atual (vazio antes da Fase 0)
├── pom.xml                              # parent: herda spring-boot-starter-parent, centraliza versões/plugins
├── mvnw, .mvn/                          # Maven Wrapper
├── README.md, .gitignore, .env.example, .editorconfig
├── .github/workflows/                   # ci.yml (rápido) + integration.yml (Docker)
├── messaging-support/                   # D4 — módulo técnico (outbox/inbox/envelope), SEM domínio
├── orders-service/
├── inventory-service/
├── payments-service/
├── e2e-tests/                           # Fase 4 — caixa-preta, roda em CI / máquina ≥ 8 GB
├── contracts/events/<tópico>/v1.schema.json
├── infrastructure/
│   ├── docker/compose.yaml              # perfis core | observability | tools
│   ├── docker/mysql/, docker/postgres/  # init de databases/usuários (sem schema; schema = Liquibase)
│   └── observability/                   # collector, loki, prometheus, grafana provisioning/dashboards
├── docs/{architecture,adr,events,testing,operations}/
└── scripts/                             # up/down por perfil, seed de demo, replay de DLT, requeue de PARKED
```

A estrutura sugerida no prompt foi mantida, com três ajustes: `contracts/` para os JSON Schemas, `e2e-tests/` como módulo separado e `messaging-support/` condicionado à D4. **Não** há módulo compartilhado de domínio, entidades ou repositories.

### 6.5. Pacotes internos (todos os serviços)

```text
<base-package>.<servico>            # D10: ex. io.github.<usuario>.sagacommerce.orders
├── domain/                         # aggregates, VOs, políticas, exceções, eventos de domínio — Java puro
├── application/
│   ├── usecase/                    # casos de uso (classes concretas; transação local)
│   └── port/out/                   # interfaces: repositórios, outbox, inbox, provider, clock, id generator
└── infrastructure/
    ├── adapter/in/web/             # controllers, DTOs, ProblemDetails
    ├── adapter/in/messaging/       # Kafka listeners (finos), mapeamento envelope → comando
    ├── adapter/out/persistence/    # entidades JPA, repositórios, mapeadores
    ├── adapter/out/messaging/      # outbox writer, relay (ou via messaging-support)
    ├── adapter/out/provider/       # (payments) simulador
    ├── scheduling/                 # relay, worker, reconciliação, purga
    └── config/                     # beans, Kafka, observabilidade
```

**Ports de entrada:** controllers e listeners chamam diretamente as classes de caso de uso. Não criamos uma interface por caso de uso, porque ela não acrescentaria inversão de dependência real. **Ports de saída** são interfaces na camada de aplicação, implementadas na infraestrutura.

**Transações:** a camada de aplicação pode usar **apenas** `@Transactional` do Spring. É uma concessão pragmática, documentada e verificada por ArchUnit. O domínio não importa nada de Spring, JPA, Jackson ou Kafka.

**Entidades JPA ≠ aggregates de domínio:** os adapters de persistência fazem o mapeamento. É mais código, mas evita que anotações e *lazy loading* vazem para o domínio.

---

## 7. Service Responsibilities

| Serviço | É dono de | Publica | Consome | Não faz |
|---|---|---|---|---|
| **orders-service** | Pedido, estado da saga do ponto de vista do cliente, idempotência HTTP | `orders.created`, `orders.confirmed` | `inventory.insufficient-stock`, `inventory.released`, `payments.authorized`, `payments.denied` | Não decide estoque nem pagamento. Não manda comandos. Não cancela por timeout. |
| **inventory-service** | Catálogo, preço, saldos, reservas e decisões de reserva | `inventory.reserved`, `inventory.insufficient-stock`, `inventory.released` | `orders.created`, `orders.confirmed`, `payments.denied` | Não libera reserva por tempo (D14). Não conhece o estado do pedido. |
| **payments-service** | Pagamento, tentativas, integração com o provedor e reconciliação de pagamento | `payments.authorized`, `payments.denied` | `inventory.reserved` | Sem API pública de início. Nunca transforma timeout em recusa. |

---

## 8. Domain Model

### 8.1. Orders

- **Aggregate `Order`**: `OrderId`, `CustomerId`, `ProductId`, `Quantity`, `PaymentType`, `OrderStatus`, `CancellationReason?`, `PaymentOutcome?`, `PaymentId?`, `Money totalAmount?`, `stockReleasedAt?`, timestamps e `stalledSince?`.
  - Métodos de domínio: `place(...)`, `onPaymentAuthorized(...)`, `onPaymentDenied(...)`, `onStockReleased(...)`, `onReservationRejected(...)`. Cada um retorna `TransitionResult = APPLIED | NO_OP | ANOMALY` e registra eventos de domínio (`OrderPlaced`, `OrderConfirmed`).
- **VOs:** `OrderId` (UUIDv7), `CustomerId` (regex `[A-Za-z0-9._-]{3,64}`), `ProductId`, `Quantity` (1..100), `Money(long cents, Currency)` com `multiplyExact`, `IdempotencyKey` (`[A-Za-z0-9_-]{8,128}`), `RequestFingerprint` (SHA-256 da forma canônica).
- **Casos de uso:** `PlaceOrder`, `GetOrder`, `ConfirmOrder` (authorized), `BeginOrderCancellation` (denied), `CompleteOrderCancellation` (released), `CancelOrderOnRejectedReservation` (insufficient-stock), `FlagStalledOrders` (reconciliação).

### 8.2. Inventory

- **Aggregate `Product`**: `ProductId`, `name`, `Money unitPrice`, `active`. O preço é imutável na v1, sem endpoint de alteração.
- **Aggregate `StockLevel`** (1:1 com Product, linha que recebe o lock): `available`, `reserved`, `sold`. Métodos `reserve(q)`, `confirm(q)`, `release(q)`, `adjust(delta)`.
- **Aggregate `StockReservation`**: `ReservationId`, `OrderId` (único), `ProductId`, `quantity`, snapshots `unitPrice` e `totalAmount`, `status`, `rejectionReason?`. Métodos `confirm()` e `release()` retornam `TransitionResult`.
- **Domain service `ReservationPolicy`**: decide `RESERVED` ou `REJECTED` a partir de `Product?` e `StockLevel?`.
- **Casos de uso:** `CreateProduct`, `ListProducts`, `GetProductStock`, `AdjustStock`, `ReserveStock`, `ConfirmStockReservation`, `ReleaseStockReservation`, `GetReservationByOrder`, `FlagStaleReservations`, `VerifyStockInvariants`.

### 8.3. Payments

- **Aggregate `Payment`**: `PaymentId`, `OrderId` (único), `ReservationId`, `CustomerId`, `Money amount`, `PaymentType`, `PaymentStatus`, `denialReason?`, `ProviderIdempotencyKey` (igual a `paymentId`, estável), `attemptCount`, `nextAttemptAt`, `requiresManualReview`.
- **Entidade `PaymentAttempt`** (filha, para auditoria): número, operação (`AUTHORIZE` | `STATUS_QUERY`), resultado e duração.
- **Port `PaymentProviderPort`**: `authorize(AuthorizationRequest)` e `status(idempotencyKey)`. Retorna `Approved | Declined(reason) | NotFound` e lança `ProviderTimeout` e `ProviderUnavailable`.
- **Casos de uso:** `RegisterPaymentRequest` (consumer), `ProcessPayment` (worker), `ReconcilePayment` (worker, para `UNKNOWN`), `GetPaymentByOrder`.

### 8.4. Invariantes (formalizadas; cada uma tem teste associado na [estratégia de testes](../testing/test-strategy.md))

| # | Invariante | Mecanismos |
|---|---|---|
| INV-01 | `available ≥ 0`, `reserved ≥ 0`, `sold ≥ 0` | `StockLevel` (domínio) + `CHECK` (PostgreSQL) + lock de linha |
| INV-02 | Uma reserva nunca é `CONFIRMED` e `RELEASED` ao mesmo tempo, nem transita entre esses dois estados | máquina de estados + `status` único |
| INV-03 | No máximo uma decisão de reserva por pedido | `UNIQUE(stock_reservations.order_id)` + Inbox |
| INV-04 | No máximo uma liberação por reserva | transição apenas a partir de `RESERVED` + lock da reserva |
| INV-05 | No máximo uma autorização lógica por pedido | `UNIQUE(payments.order_id)` + chave idempotente estável no provedor |
| INV-06 | `CONFIRMED` ⇒ pagamento autorizado | domínio + `CHECK` (MySQL) |
| INV-07 | `CANCELLED` por `PAYMENT_DENIED` ⇒ liberação registrada | domínio + `CHECK` (MySQL) |
| INV-08 | Pedido cancelado não volta a ser confirmado | máquina de estados (`ANOMALY`) |
| INV-09 | Timeout ou erro técnico nunca gera `payments.denied` | estado `UNKNOWN` + reconciliação |
| INV-10 | Evento repetido não produz efeito repetido | Inbox (PK) + transições guardadas + constraints |
| INV-11 | Evento na outbox nunca é descartado em silêncio | `PARKED` visível, sem `DELETE` de não enviados, métrica e alerta |
| INV-12 | Falha permanente gera estado diagnosticável | DLT, `PARKED`, `stalled_since`, `requires_manual_review` |
| INV-13 *(derivada)* | Para cada produto, `reserved = Σ quantity` das reservas `RESERVED` | verificada pela reconciliação do Inventory (métrica `stock_invariant_violations`, que deve ser 0) |
| INV-14 | `CANCELLATION_PENDING` ⇒ pagamento `DENIED` com `payment_id` e `reservation_id` (adicionada na revisão final, achado D2) | domínio + `CHECK` (MySQL, migration orders 0008) |

---

## 9. State Machines

Detalhadas em [state-machines.md](state-machines.md). Resumo:

- **Order:** `PENDING → {CONFIRMED | CANCELLATION_PENDING | CANCELLED}`; `CANCELLATION_PENDING → CANCELLED`. Os estados terminais são `CONFIRMED` e `CANCELLED`.
- **StockReservation:** criada como `RESERVED` ou `REJECTED`; `RESERVED → {CONFIRMED | RELEASED}`.
- **Payment:** `PENDING → PROCESSING → {AUTHORIZED | DENIED | UNKNOWN}`; `UNKNOWN → PROCESSING`.
- **Outbox:** `PENDING → IN_FLIGHT → {SENT | PENDING (retry) | PARKED}`.

**Definição de conclusão:**
- **Conclusão de negócio:** o pedido chega a `CONFIRMED` ou `CANCELLED`. É o que a métrica de duração mede.
- **Liquidação completa:** a reserva também chega a um estado terminal. Entre `orders.confirmed` publicado e consumido, existe uma janela legítima com pedido `CONFIRMED` e reserva ainda `RESERVED`. O estoque continua contado como `reserved`, nunca como disponível.

---

## 10. Event Catalog

Detalhado em [event-catalog.md](../events/event-catalog.md): envelope, headers, payload dos sete eventos, matriz produtor × consumidor, intercalações e trade-offs de contrato.

## 11. Kafka Topic Design

| Decisão | Valor | Justificativa |
|---|---|---|
| Partições (principais) | **3** | Permitem demonstrar dois consumidores concorrentes (E2E-19) e o paralelismo por chave. Na comparação com 1 partição, o custo de memória no broker local é desprezível. |
| Chave | `orderId` | Ordem por pedido dentro de cada tópico. Não existe ordem entre tópicos. |
| Replication factor | 1 (local) | Um único broker. **Não** é alta disponibilidade. Em produção seriam pelo menos RF 3 e `min.insync.replicas=2`. |
| Retenção | 7 dias (principais), 14 dias (DLT) | A janela de replay precisa ser menor ou igual à retenção da Inbox (30 dias). |
| Consumer group | `<serviço>.<tópico>` | Lag por assinatura, rebalance isolado e o mesmo valor serve de nome na Inbox. |
| Produtor | `acks=all`, `enable.idempotence=true`, `max.in.flight.requests.per.connection ≤ 5`, `delivery.timeout.ms=30s` | Sem duplicata interna do produtor e com ordem por partição preservada. |
| Consumidor | `enable.auto.commit=false`, AckMode `RECORD`, `auto.offset.reset=earliest`, `isolation.level=read_committed` (inócuo sem transações, mas explícito) | O offset só é confirmado depois do commit no banco. |
| Criação de tópicos | Beans `NewTopic` pelo dono; auto-criação no broker desligada | Evita tópicos criados por erro de digitação e mantém a propriedade do tópico com o serviço dono (D9). |
| Protocolo de rebalance | Avaliar `group.protocol=consumer` (KIP-848) na Fase 1 | Menos interrupção em rebalanceamentos. Disponível nos clientes Kafka 4.x, compatibilidade a confirmar. |
| Kafka transactions / EOS | **Não usadas** | O destino dos efeitos é o banco, não o Kafka. Outbox + Inbox resolvem o problema. EOS não cobre efeitos em banco. |
| Indisponibilidade do broker | Escritas de negócio continuam (outbox acumula). Consumo para e retoma do último offset confirmado. | O alerta é a idade do evento pendente mais antigo. |

---

## 12. Outbox/Inbox Design

### 12.1. Outbox (os três serviços; ADR-005)

**Tabela `outbox_events`:** `id` (= `eventId`, UUIDv7), `aggregate_type`, `aggregate_id`, `event_type`, `topic`, `message_key`, `schema_version`, `payload` (JSON ou jsonb, envelope completo), `correlation_id`, `causation_id`, `traceparent`, `tracestate`, `status`, `attempts`, `next_attempt_at`, `lease_owner`, `lease_until`, `last_error` (truncado em 1000 caracteres, sanitizado), `created_at`, `published_at`.

Índice de claim: `(status, next_attempt_at)`. No PostgreSQL será índice parcial `WHERE status IN ('PENDING','IN_FLIGHT')`. No MySQL será um índice composto comum, porque o MySQL não tem índice parcial.

**Algoritmo do relay** (polling a cada 500 ms, lote de 50):
1. **Claim**, em transação curta:
   ```sql
   SELECT id FROM outbox_events
    WHERE (status = 'PENDING' AND next_attempt_at <= :now)
       OR (status = 'IN_FLIGHT' AND lease_until < :now)
    ORDER BY created_at
    LIMIT :batch
    FOR UPDATE SKIP LOCKED;
   UPDATE outbox_events
      SET status='IN_FLIGHT', lease_owner=:instance, lease_until=:now + 60s, attempts = attempts + 1
    WHERE id IN (:ids);
   COMMIT;
   ```
   `FOR UPDATE SKIP LOCKED` existe no MySQL 8+ e no PostgreSQL 9.5+. O `:now` vem da aplicação, por portabilidade e testabilidade.
2. **Publicação fora da transação:** envia o lote em ordem e aguarda os *futures* (`delivery.timeout.ms` de 30s, menor que o lease de 60s).
3. **Finalização condicional (fencing):**
   ```sql
   UPDATE outbox_events SET status='SENT', published_at=:now, lease_owner=NULL
    WHERE id=:id AND status='IN_FLIGHT' AND attempts=:claimedAttempts;
   ```
   Zero linhas afetadas significa que o lease foi perdido: o resultado é apenas registrado em log, e o evento pode ser publicado de novo, o que os consumidores toleram.
4. **Falha:**
   - **Retriável** (timeout, rede, broker indisponível): volta para `PENDING` com `next_attempt_at = now + min(1s × 2^attempts + jitter, 60s)`, **sem limite** de tentativas. Essa é a política "sem descarte durante indisponibilidade".
   - **Não retriável** (registro grande demais, serialização, tópico inválido): `PARKED`. *Revisão da Fase 2:* autorização (e autenticação ou versão incompatível) passou a ser **retriável**, porque afeta todos os registros e estacionaria o backlog inteiro; ver [ADR-005 §Implementação](../adr/ADR-005-transactional-outbox-polling.md#implementação-fase-2-2026-12-14).
   - **Não classificada:** até 10 tentativas e depois `PARKED`.
5. **Purga:** registros `SENT` com mais de 7 dias são apagados em lotes. Registros `PENDING`, `IN_FLIGHT` e `PARKED` **nunca** são purgados.

**Ordenação por aggregate:** na v1, cada serviço emite eventos de um mesmo pedido apenas em sequência causal. Exemplo: `orders.confirmed` só existe depois que `orders.created` percorreu toda a saga. Por isso, a ordem de `created_at` e a causalidade bastam, mesmo com mais de um relay. Se surgir um fluxo com eventos concorrentes do mesmo aggregate, adicionaremos `aggregate_sequence` e publicação "somente o primeiro pendente por aggregate". Isso fica registrado no ADR-005.

**Rastreamento:** `traceparent` e `tracestate` são capturados do span ativo no momento do fato e reaplicados pelo relay (seção 18).

### 12.2. Inbox (ADR-006)

**Tabela `processed_messages`:** PK `(consumer_name, event_id)`, `event_type`, `order_id`, `outcome` (`APPLIED`, `NO_OP` ou `ANOMALY`), `processed_at`. Índice em `processed_at` para a purga.

**Unidade transacional do consumer:**
1. Inicia a transação.
2. `INSERT` na Inbox, via JDBC explícito, como primeira instrução.
   - Violação de PK significa duplicata: a transação é desfeita, o offset é confirmado e `inbox_duplicates_total` é incrementado. Funciona igual no MySQL e no PostgreSQL: no PostgreSQL a violação aborta a transação, mas nada mais precisava ser feito nela.
   - Entregas concorrentes do mesmo evento: a segunda bloqueia no índice único até o commit da primeira e então falha como duplicata.
3. Lock da linha do aggregate (`SELECT ... FOR UPDATE`), aplicação da transição de domínio, atualização do `outcome`.
4. Gravação na outbox, se houver evento de saída.
5. `COMMIT`.
6. O listener retorna e o Spring Kafka confirma o offset (AckMode `RECORD`).

**Retenção:** 30 dias, maior ou igual à retenção da DLT (14 dias) somada a uma margem de replay. Mesmo depois da purga, as constraints de negócio (INV-03 e INV-05) e as transições guardadas impedem efeitos repetidos. A Inbox é a primeira barreira, não a única.

### 12.3. Módulo técnico compartilhado (D4, aprovada com condições)

**Decisão:** aprovado desde que contenha apenas infraestrutura genérica. Se a abstração ficar complexa demais, voltamos para implementações locais. Na Fase 1 ele contém só a declaração padronizada de tópicos e o health indicator do Kafka. Outbox e inbox entram na Fase 2.

**Escopo previsto:** extrair `messaging-support` com `EventEnvelope`, `OutboxWriter`, `OutboxRelay` (claim, publicação, fencing, backoff), `InboxGuard`, configuração base do Kafka (serializers, error handler, DLT) e utilitários de trace.

**Regras:** sem tipos de domínio, sem entidades de negócio, sem repositories de negócio. Dependências permitidas: Spring Kafka, JDBC e Micrometer. A regra é verificada por ArchUnit.

**Motivo:** o relay com lease e fencing é a parte mais sutil do sistema. Três cópias significariam três lugares para o mesmo bug.

**Custo:** acoplamento binário entre os serviços dentro do monorepo, e o risco de o módulo virar depósito genérico, mitigado pelas regras acima. A alternativa é duplicar o código e decidir de novo quando houver três cópias.

---

## 13. Idempotency Strategy

| Camada | Mecanismo | Falha que cobre |
|---|---|---|
| **HTTP — criação de pedido** | Tabela `order_idempotency_keys` com PK `idempotency_key`, `request_fingerprint` (SHA-256 de `customerId|productId|quantity|paymentType` canônico), `order_id` (único, FK) e `expires_at`. É gravada **na mesma transação** que o pedido e a outbox. | Repetição do cliente, timeout de rede depois do commit, requisições concorrentes com a mesma chave (a segunda espera o índice e cai no caminho de *replay*). |
| **HTTP — respostas** | Mesma chave e mesmo fingerprint: `201` com o mesmo corpo, `Location` e header `Idempotent-Replayed: true`. Mesma chave e fingerprint diferente: `409 Conflict` com código `IDEMPOTENCY_KEY_REUSED` (D6 aprovada). Sem chave ou chave inválida: `400`. | — |
| **HTTP — retenção** | 7 dias (configurável) e purga diária. A janela de repetição do cliente precisa ser menor que a retenção. | Repetição depois de 7 dias cria um novo pedido, o que é documentado. |
| **HTTP — ajustes de estoque** | `stock_adjustments` com `UNIQUE(idempotency_key)` e fingerprint. A tabela também serve de trilha de auditoria. | Ajuste aplicado duas vezes. |
| **Consumo** | Inbox `(consumer_name, event_id)`. | Reentrega, replay e concorrência. |
| **Negócio** | `UNIQUE(order_id)` em reservas e pagamentos; transições guardadas. | Reprocessamento depois da purga da Inbox; bug de produtor que gere um `eventId` novo para o mesmo fato. |
| **Provedor** | `provider_idempotency_key = paymentId`, reutilizada em todas as tentativas e consultas. | Resposta perdida; reenvio depois de crash. |
| **Publicação** | `eventId` = id da outbox, estável entre republicações. | Relay que falha depois do *ack* do broker. |

**Escopo da chave HTTP:** global na v1, porque não há identidade autenticada. Com autenticação, a PK passa a ser `(principal_id, idempotency_key)`. A limitação fica no README.
**Redis:** não participa (ADR-012). Toda a proteção funciona sem ele.

---

## 14. Compensation Strategy

- **Única compensação da v1:** liberar a reserva (`RESERVED → RELEASED`; `reserved -= q`; `available += q`), disparada por `payments.denied` e confirmada por `inventory.released`.
- **Exatamente uma vez no efeito:** Inbox, lock da linha da reserva, transição só a partir de `RESERVED`, e o lock de `stock_levels` na mesma transação.
- **Sem compensação** em estoque insuficiente: a decisão `REJECTED` não movimenta saldo.
- **Compensação proibida** depois do pivô: reserva `CONFIRMED` nunca é liberada (gera `ANOMALY`).
- **Compensação nunca por tempo** (D14): reservas `RESERVED` antigas são **sinalizadas**, não liberadas, porque um pagamento `UNKNOWN` pode ter sido autorizado. Liberar nessa situação poderia levar a overselling ou a um pedido confirmado sem estoque.
- **Intenção de negócio preservada:** o cliente vê `CANCELLATION_PENDING` enquanto o estoque não foi devolvido, e `CANCELLED` só com o estoque efetivamente devolvido.
- **Falha durante a compensação:** banco indisponível no Inventory leva a retry bloqueante com backoff e, depois do limite, à DLT. O pedido permanece `CANCELLATION_PENDING` e a reconciliação do Orders o marca como parado. O replay da DLT é seguro graças à idempotência (E2E-11 e E2E-18).

---

## 15. Failure and Recovery Strategy

### 15.1. Classificação (ADR-014)

| Categoria | Exemplos | Tratamento no consumer | Tratamento no relay |
|---|---|---|---|
| Negócio definitivo | estoque insuficiente, pagamento recusado, transição ilegal | **Não é erro**: vira evento de resultado, `NO_OP` ou `ANOMALY` | — |
| Técnico recuperável | banco fora, timeout de lock, deadlock, rede | Retry **bloqueante** (preserva a ordem por chave): backoff exponencial de 1s a 30s com jitter, até 8 tentativas (esperas de 1+2+4+8+16+30+30s, cerca de 1,5 min; corrigido na Fase 3), depois DLT e alerta | Retry sem limite com teto de 60s |
| Contrato | JSON inválido, campo obrigatório ausente, `schemaVersion` não suportada, enum desconhecido em campo decisório, valor inconsistente | **Sem retry**: DLT imediata | `PARKED` (serialização) |
| Semântico impossível | evento para um pedido ou reserva inexistente | DLT imediata e log ERROR | — |

**Por que não usar retry não bloqueante (`@RetryableTopic`)?** Ele quebra a ordem por chave e espalha tópicos de retry. Com retry bloqueante, uma partição fica parada por alguns minutos no pior caso, o que é aceitável para a demonstração.

### 15.2. DLT

- O nome segue o padrão `<tópico>.<serviço>.dlt`. A mensagem é publicada pelo `DeadLetterPublishingRecoverer` com headers de origem (tópico, partição, offset, exceção, timestamp) e `x-error-category`. O payload original vai sem alteração e contém apenas dados de demonstração, sem dados sensíveis.
- Se a publicação na DLT falhar, o offset **não** é confirmado e a mensagem é reprocessada.
- **Mensagem na DLT não significa saga compensada.** O pedido fica em estado intermediário e é marcado pela reconciliação.
- **Replay:** script `scripts/dlt-replay` que republica no tópico de origem preservando chave e headers. É seguro por causa da idempotência. Faz parte da Fase 5.

### 15.3. Cenários

| Cenário | Comportamento esperado |
|---|---|
| Kafka fora depois do commit (E2E-05) | Eventos ficam `PENDING` com backoff. As APIs continuam aceitando pedidos. A publicação é retomada sozinha. |
| Relay cai depois do *ack*, antes de `SENT` (E2E-15) | Lease expira, novo claim, republicação com o mesmo `eventId`. O consumidor descarta na Inbox. |
| Consumer cai depois do commit, antes do offset (E2E-06) | Reentrega, descartada na Inbox. |
| Payments fora | A reserva fica `RESERVED` e o pedido `PENDING`. O evento é consumido quando o serviço volta. |
| Provedor com timeout (E2E-10) | `UNKNOWN`, depois reconciliação por consulta de status. Nunca `denied`. |
| Orders fora depois da autorização | `payments.authorized` fica retido no Kafka. É processado quando o Orders volta, e o pagamento não é refeito. |
| Inventory fora durante a compensação (E2E-11) | O pedido fica `CANCELLATION_PENDING`. A liberação acontece exatamente uma vez quando o serviço volta. |
| Banco fora (E2E-12) | Consumer em retry bloqueante, readiness `DOWN`. API responde `503` com Problem Details. |

### 15.4. Timeouts e reconciliação (local; ADR-014)

| Serviço | O que observa | Limite padrão (local) | Ação |
|---|---|---|---|
| Orders | `PENDING` / `CANCELLATION_PENDING` antigos | 2 min | marca `stalled_since`, gauge `saga_stalled_orders{state}` e log WARN. **Não muda o estado.** |
| Inventory | `RESERVED` sem evolução | 5 min | marca e gera métrica. **Não libera.** |
| Inventory | INV-13 (soma das reservas igual a `reserved`) | a cada 5 min | `stock_invariant_violations` (deve ser 0) |
| Payments | `PENDING` e `PROCESSING` com lease expirado, e `UNKNOWN` | backoff de 5s a 5 min | consulta e reenvio com a mesma chave. Depois de 30 min, `requires_manual_review`. |
| Todos | outbox `PENDING` antigo / `PARKED` | 60s / qualquer | gauges e alerta |
| Todos | DLT | qualquer mensagem | `dlt_messages_total` e alerta |

Os jobs têm limite de lote, intervalo fixo, logs, métricas e testes. Nenhum job envia comando a outro serviço. **Isso não é um orquestrador disfarçado:** cada serviço reconcilia só o próprio estado, com as próprias evidências.

---

## 16. Database Design

Esquemas **propostos**. As migrations serão escritas em Liquibase *formatted SQL*, separadas por banco, a partir da Fase 1. Tipos: UUID em `BINARY(16)` no MySQL e `uuid` no PostgreSQL; datas em `DATETIME(6)` com UTC (MySQL) e `timestamptz` (PostgreSQL); dinheiro em `BIGINT` (centavos). O nível de isolamento é `READ COMMITTED` nos três bancos. No MySQL isso precisa ser configurado explicitamente, e reduz *gap locks* em claims e inserts únicos.

### 16.1. orders_db (MySQL)

| Tabela | Colunas principais | Constraints e índices |
|---|---|---|
| `orders` | `id`, `customer_id VARCHAR(64)`, `product_id`, `quantity INT`, `payment_type VARCHAR(20)`, `status VARCHAR(30)`, `cancellation_reason VARCHAR(40)`, `payment_outcome VARCHAR(20)`, `payment_id`, `total_amount_cents BIGINT`, `currency CHAR(3)`, `stock_released_at`, `stalled_since`, `created_at`, `updated_at`, `confirmed_at`, `cancelled_at` | PK `id`; `CHECK quantity BETWEEN 1 AND 100`; `CHECK status IN (...)`; CHECKs de INV-06 e INV-07; índice `(status, created_at)` para reconciliação |
| `order_idempotency_keys` | `idempotency_key VARCHAR(128)`, `request_fingerprint CHAR(64)`, `order_id`, `created_at`, `expires_at` | PK `idempotency_key`; `UNIQUE(order_id)`; FK `order_id → orders.id`; índice `expires_at` |
| `outbox_events` | seção 12.1 | PK `id`; índice `(status, next_attempt_at)`; índice `(aggregate_id)` |
| `processed_messages` | seção 12.2 | PK `(consumer_name, event_id)`; índice `processed_at` |

### 16.2. inventory_db (PostgreSQL)

| Tabela | Colunas principais | Constraints e índices |
|---|---|---|
| `products` | `id uuid`, `name varchar(120)`, `unit_price_cents bigint`, `currency char(3)`, `active boolean`, `created_at`, `updated_at` | PK; `CHECK unit_price_cents > 0`; `CHECK currency = 'BRL'` (v1) |
| `stock_levels` | `product_id uuid`, `available int`, `reserved int`, `sold int`, `updated_at` | PK e FK `product_id → products`; `CHECK` ≥ 0 nos três saldos |
| `stock_reservations` | `id uuid`, `order_id uuid`, `product_id uuid`, `quantity int`, `unit_price_cents bigint NULL`, `total_amount_cents bigint NULL`, `currency`, `status varchar(20)`, `rejection_reason varchar(40)`, `created_at`, `updated_at`, `confirmed_at`, `released_at` | PK; **`UNIQUE(order_id)`**; `CHECK status IN (...)`; `CHECK ((status='REJECTED') = (rejection_reason IS NOT NULL))`; `CHECK (status='REJECTED' OR total_amount_cents = unit_price_cents * quantity)`; índice parcial `(created_at) WHERE status='RESERVED'`. **Sem FK em `product_id`**, porque uma decisão `REJECTED` pode referenciar um produto inexistente. A integridade das reservas `RESERVED` vem do lock em `stock_levels`, que tem FK. |
| `stock_adjustments` | `id`, `product_id`, `delta int`, `reason varchar(200)`, `idempotency_key varchar(128)`, `request_fingerprint`, `created_at` | `UNIQUE(idempotency_key)`; `CHECK delta <> 0`; FK `product_id` |
| `outbox_events` | seção 12.1 (`payload jsonb`) | índice parcial de claim |
| `processed_messages` | seção 12.2 | idem |

**Concorrência (ADR-007):** `SELECT ... FOR UPDATE` em `stock_levels` (via `PESSIMISTIC_WRITE`) com `lock_timeout` de 2s. A regra de negócio fica no domínio (`StockLevel.reserve`), e o `CHECK` é a última linha de defesa. Foram consideradas: *update* condicional atômico, mais simples mas com a regra espalhada em SQL, e lock otimista, que gera tempestade de retries em produto concorrido.

### 16.3. payments_db (MySQL)

| Tabela | Colunas principais | Constraints e índices |
|---|---|---|
| `payments` | `id`, `order_id`, `reservation_id`, `customer_id`, `amount_cents BIGINT`, `currency`, `payment_type`, `status VARCHAR(20)`, `denial_reason`, `provider_idempotency_key`, `provider_reference`, `attempt_count INT`, `lease_owner`, `lease_until`, `next_attempt_at`, `last_error`, `requires_manual_review BOOLEAN`, `created_at`, `updated_at`, `finalized_at` | PK; **`UNIQUE(order_id)`**; `UNIQUE(provider_idempotency_key)`; `CHECK amount_cents > 0`; `CHECK status IN (...)`; `CHECK (status <> 'DENIED' OR denial_reason IS NOT NULL)`; índice `(status, next_attempt_at)` |
| `payment_attempts` | `id`, `payment_id`, `attempt_number`, `operation`, `result`, `error_detail`, `started_at`, `finished_at` | `UNIQUE(payment_id, attempt_number)`; FK `payment_id` |
| `sim_provider_transactions` | `idempotency_key`, `outcome`, `decline_reason`, `provider_reference`, `amount_cents`, `created_at` | PK `idempotency_key`. **Pertence ao simulador**, que representa um sistema externo; é escrita apenas pelo adapter, em transação própria. |
| `outbox_events`, `processed_messages` | seções 12.1 e 12.2 | |

**Identificadores (ADR-003):** UUIDv7. Comparado ao ULID, tem o mesmo benefício de ordenação temporal, é padronizado (RFC 9562) e é suportado nativamente pelo tipo `uuid` do PostgreSQL e pelo mapeamento `java.util.UUID`. O gerador próprio fica atrás de uma porta `IdGenerator` e tem teste de monotonicidade. A alternativa é a biblioteca `uuid-creator` (última versão 6.1.1, abril de 2025).

**Limitação de identidade (`customerId`):** é um identificador de demonstração, sem autenticação e sem cadastro de cliente.

---

## 17. REST API Contracts

Todas as APIs de negócio ficam sob `/api/v1`. Erros seguem a RFC 9457 (`application/problem+json`) com os campos padrão (`type`, `title`, `status`, `detail`, `instance`) e as extensões `code`, `traceId`, `timestamp` e `validationErrors`. O `type` segue o formato `urn:saga-commerce:problem:<code>`. Nenhuma resposta inclui *stack trace*, SQL ou detalhe interno.

### 17.1. Orders (:8081)

| Método e rota | Requisição | Respostas |
|---|---|---|
| `POST /api/v1/orders` | Header `Idempotency-Key` (obrigatório). Corpo: `{customerId, productId, quantity, paymentType}` | `201 {orderId, status:"PENDING", createdAt}` + `Location: /api/v1/orders/{id}`; repetição: `201` com o mesmo corpo + `Idempotent-Replayed: true`; `400` (validação ou chave ausente); `409 IDEMPOTENCY_KEY_REUSED` (chave reutilizada com outro payload; D6); `503` (banco indisponível) |
| `GET /api/v1/orders/{orderId}` | — | `200 {orderId, customerId, productId, quantity, paymentType, status, cancellationReason?, totalAmountCents?, currency?, createdAt, updatedAt}`; `404`; `400` (id malformado) |

A documentação OpenAPI deixa explícito que **`201` significa pedido aceito e persistido localmente, não saga concluída**. O cliente consulta o `GET` até chegar a um estado terminal. A listagem paginada de pedidos fica **adiada**: não tem caso de uso na v1 além da demonstração, e a demo usa o `GET` por id.

### 17.2. Inventory (:8082)

| Método e rota | Descrição | Respostas |
|---|---|---|
| `POST /api/v1/products` | `{name, unitPriceCents, initialQuantity ≥ 0}` | `201` + `Location`; `400` |
| `GET /api/v1/products?page=0&perPage=20&sort=name,asc` | Paginado (`page` começa em 0, `perPage` padrão 20 e máximo 100, ordenação permitida por `name` e `createdAt`) | `200 {items, page, perPage, totalItems, totalPages}` |
| `GET /api/v1/products/{id}` | Produto e saldos | `200`; `404` |
| `GET /api/v1/products/{id}/stock` | `{available, reserved, sold, updatedAt}` | `200`; `404` |
| `POST /api/v1/products/{id}/stock/adjustments` | Header `Idempotency-Key`. Corpo: `{delta (≠0), reason}` | `201` com os novos saldos; `409 INSUFFICIENT_AVAILABLE_STOCK` (remoção maior que o disponível); `409 IDEMPOTENCY_KEY_REUSED` (chave reutilizada; o `code` distingue os dois casos de 409) |
| `GET /api/v1/stock-reservations?orderId=` | Leitura operacional | `200`; `404` |

### 17.3. Payments (:8083)

| Método e rota | Descrição |
|---|---|
| `GET /api/v1/payments?orderId=` | Leitura operacional do pagamento e das tentativas. Não há endpoint de criação. |
| `GET /actuator/health/{liveness,readiness}`, `/actuator/prometheus` | Gerenciamento (os três serviços expõem apenas `health`, `info` e `prometheus`). |

---

## 18. Observability Plan

Detalhes de decisão no ADR-010.

- **Tracing:** Micrometer Observation com bridge OpenTelemetry e exportação OTLP para o Collector, que encaminha ao Jaeger. Spans automáticos de HTTP, JDBC (a avaliar) e Kafka (observação do Spring Kafka habilitada). Spans manuais: `outbox.write`, `outbox.publish`, `saga.transition`, `compensation.release`, `payment.provider.call`, `reconciliation.run`.
- **Contexto através do outbox:** o `traceparent` do span ativo é gravado na outbox. O relay cria o span `outbox.publish` como **filho** desse contexto e injeta o novo `traceparent` no header. O consumer continua o trace. Resultado: **um trace por pedido**, legível no Jaeger, com os intervalos assíncronos visíveis.
  - Alternativa avaliada: **span links**, semanticamente mais corretos para publicação desacoplada e lotes, mas com pior visualização no Jaeger. Será adotada se o relay passar a agrupar mensagens de pedidos diferentes em um único span.
- **Atributos de span** de baixa cardinalidade: `messaging.system`, `messaging.destination.name`, `saga.step`, `saga.outcome`. `order.id` e `event.id` vão como atributos de span, **nunca** como rótulos de métrica.
- **Logs:** JSON estruturado nativo do Spring Boot (`logging.structured.format.console`). MDC com `traceId`, `spanId`, `correlationId`, `orderId`, `eventId`, `eventType` e `errorCode`. Exportação OTLP para o Collector e daí para o Loki.
  - Rótulos no Loki apenas `service_name`, `level` e `env`. `orderId` e `traceId` ficam como metadados estruturados ou campos JSON, não como labels.
  - Payloads completos **não** são registrados em log.
- **Métricas:** Micrometer exposto em `/actuator/prometheus` e coletado pelo Prometheus. Inclui as métricas da seção 2.4, HikariCP, HTTP, JVM, e as métricas de cliente Kafka (lag via `records-lag-max`).
- **Dashboards no Grafana:** (1) *Saga Overview*: volumes, conclusão, motivos, duração p50/p95, compensações pendentes e sagas paradas; (2) *Reliability*: outbox pendente, idade e `PARKED`, DLT, erros por categoria, duplicatas na Inbox e lag; (3) *Service RED/USE*: HTTP, JVM e pool de conexões.
- **Alertas de demonstração** (regras no Grafana): idade da outbox acima de 60s, `outbox_parked_events > 0`, `dlt_messages_total` crescente, `saga_stalled_orders > 0`, `stock_invariant_violations > 0`, `saga_anomalies_total` crescente.
- **Evidência:** a Fase 6 só é concluída com capturas de tela e queries mostrando os dados de **um pedido real** em Jaeger, Loki e Grafana.

---

## 19. Security Plan

| Superfície | Medida na v1 | Antes de uma exposição pública |
|---|---|---|
| APIs REST | Sem autenticação (limitação explícita); Bean Validation; limites de tamanho; Problem Details sanitizados | Spring Security com OAuth2 Resource Server (JWT); chave de idempotência por *principal*; rate limiting na borda |
| Kafka | PLAINTEXT, rede Docker interna, porta do host apenas em `127.0.0.1` | SASL/SCRAM ou mTLS; ACLs por serviço |
| Bancos | Um usuário por serviço, com privilégio apenas sobre o próprio database; senhas via `.env` (não versionado) | Usuário de migração separado do usuário de execução; TLS; *secret manager* |
| Observabilidade | Grafana **sem** Admin anônimo (senha de admin via `.env`); portas apenas em `127.0.0.1` | SSO; nada exposto para fora |
| Actuator | Expõe apenas `health`, `info` e `prometheus`; detalhes do health só com `show-details=never` | Porta de gerenciamento separada e autenticada |
| Desserialização | `String` + Jackson com tipos fixos, sem *type headers* e sem `TRUSTED_PACKAGES="*"` | — |
| Segredos | `.env.example` com valores fictícios; `.gitignore`; varredura de segredos no CI (ex.: gitleaks) | — |
| Dependências | Dependabot; BOM do Boot; versões fixadas nas imagens | SCA com SBOM |
| Dados | Nenhum dado de cartão (apenas `paymentType`); `customerId` fictício; logs sem payload | Classificação de dados e LGPD |

---

## 20. Testing Strategy

Detalhada em [test-strategy.md](../testing/test-strategy.md): pirâmide, mapeamento de E2E-01 a E2E-20 por fase e nível, injeção de falhas, regras de ArchUnit, registro de evidências e plano de execução com 4 GB.

## 21. Infrastructure Plan

Detalhado em [infrastructure-and-capacity.md](../operations/infrastructure-and-capacity.md): perfis de Compose, estimativa de memória (a medir), *tuning* para pouca RAM, ausência de AVX, CI e scripts.

## 22. ADRs

Índice em [docs/adr/README.md](../adr/README.md). São 16 ADRs com status **Aceito** (o ADR-016 registra a decisão de licença do Liquibase).

---

## 23. Phase-by-Phase Roadmap

| Fase | Entregas-chave (ajustes em relação ao prompt em **negrito**) | Gate de saída |
|---|---|---|
| 0 | Este blueprint, ADRs, catálogo, diagramas | Aprovação das decisões (concluída em 2026-12-14) |
| 1 | Parent POM, módulos, **`messaging-support` com componentes técnicos mínimos (declaração de tópicos e health check do Kafka)**, Compose `core`, Liquibase inicial (apenas tabelas técnicas: outbox e inbox), health checks, CI rápido, **medição real de memória** | Build verde; migrations aplicadas por Testcontainers; tabela de consumo medido publicada |
| 2 | Orders completo até a publicação de `orders.created`; **implementação de referência do relay e da Inbox** | ITs de idempotência HTTP, de atomicidade da outbox e de Kafka fora |
| 3 | Inventory com reserva, rejeição, concorrência, consumer de `orders.created` e **contratos de liberação e confirmação já definidos** | Teste de concorrência pelo último item; teste de duplicata concorrente (regressão de I1) |
| 4 | Payments, simulador, consumers restantes, compensação, **módulo `e2e-tests`** | E2E-01, 02 e 03 verdes no CI; **baseline de latência medida** |
| 5 | DLT, replay, reconciliações, *fault injection*, runbooks | E2E de 04 a 20 verdes ou justificados |
| 6 | Stack de observabilidade, dashboards, alertas | Evidência visual de um pedido real |
| 7 | Revisões finais, README, roteiro do vídeo, material comparativo para a versão orquestrada | Definition of Done global |

---

## 24. Risks and Trade-offs

| ID | Risco / trade-off | Prob. | Impacto | Mitigação |
|---|---|---|---|---|
| R-01 | Linha de estoque concorrida: lock pessimista serializa pedidos do mesmo produto | Média | Médio (demo) | Transação curta, `lock_timeout`; documentar o limite (*hot row*) e alternativas (sharding de estoque) |
| R-02 | Estoque preso enquanto o pagamento está `UNKNOWN` (sem TTL de reserva) | Baixa | Médio | Reconciliação do Payments; revisão manual após 30 min; TTL com anulação de autorização como evolução |
| R-03 | O Inventory repassa `paymentType` e `customerId` (acoplamento de contrato) | Certa | Baixo | Documentado; contrato versionado |
| R-04 | Nome `inventory.insufficient-stock` também cobre produto inexistente | Certa | Baixo | `reason` tipado; renomeação como evolução |
| R-05 | Retry bloqueante parando uma partição durante falha de banco | Média | Médio | Backoff limitado e depois DLT; alertas; replay idempotente |
| R-06 | DLT acumulando mensagens válidas durante uma indisponibilidade longa | Baixa | Médio | Script de replay; runbook |
| R-07 | Lease do relay menor que o tempo de entrega, gerando duplicatas | Baixa | Baixo | `delivery.timeout.ms` (30s) menor que o lease (60s); consumidores idempotentes |
| R-08 | Crescimento das tabelas de outbox, inbox e idempotência | Certa | Baixo | Jobs de purga com retenções coerentes entre si |
| R-09 | Spring Boot 4.2.0 recém-lançado: bibliotecas satélite atrasadas | Média | Médio | Validar na Fase 1; recuo para 4.1.x (D1) |
| R-10 | Licença FSL do Liquibase 5 | Certa | Baixo/Médio | D2: aceitar (uso não concorrente) **ou** fixar 4.x (Apache-2.0) **ou** Flyway |
| R-11 | Módulo compartilhado virando depósito genérico | Média | Médio | ArchUnit; escopo fechado (D4) |
| R-12 | 4 GB de RAM insuficientes para a stack completa | Alta | Alto (produtividade) | Perfis; executar serviços sob demanda; E2E no CI; zram; tabela medida na Fase 1 |
| R-13 | Desvio de contratos sem Schema Registry | Média | Médio | JSON Schema em `contracts/` e testes de contrato nos dois lados |
| R-14 | Kafka de broker único como ponto único de falha | Certa (local) | Alto (local) | Documentado; a outbox preserva os eventos; não vendido como HA |
| R-15 | Imagens nativas (GraalVM) podem exigir CPU x86-64-v3 (AVX2) por padrão | Média (hipótese) | Alto no notebook | Usar imagem JVM do Kafka; não gerar *native images* dos serviços; validar cada imagem na Fase 1 |
| R-16 | Pedido `PENDING` por muito tempo sem explicação para o cliente | Baixa | Médio (UX) | Documentar; avaliar expor `processingDelayed` na v1.1 |
| R-17 | Complexidade desproporcional para um negócio real desse porte | Certa | — | O README diz claramente que um monolito modular seria a escolha para um e-commerce pequeno. O objetivo aqui é demonstrar consistência distribuída. |
| R-18 | Jackson 3 no Spring Boot 4 (pacote `tools.jackson`) muda APIs de serialização | Média | Baixo | Confirmar na Fase 1; isolar o mapeamento do envelope em uma única classe |

---

## 25. Tech Lead Review

Revisão crítica feita sobre a **primeira versão** deste desenho. Os problemas encontrados e as correções já incorporadas:

| # | Problema encontrado na versão inicial | Severidade | Correção incorporada |
|---|---|---|---|
| TL-01 | A idempotência da reserva dependia só da Inbox. Se a Inbox fosse purgada e um `orders.created` reprocessado com estoque reabastecido, um pedido **já cancelado** seria reservado e cobrado. | Crítica | Decisão durável `REJECTED` com `UNIQUE(order_id)` (INV-03) |
| TL-02 | Uma Kafka fora por tempo longo levaria eventos da outbox a `PARKED` depois de N tentativas, o que viola INV-11 na prática. | Alta | Erros retriáveis sem limite de tentativas (backoff com teto); `PARKED` só para erros não retriáveis |
| TL-03 | Consumer de pagamento com chamada ao provedor dentro do listener: transação longa e risco de `max.poll.interval`. Se o processo caísse depois de marcar a Inbox e antes da chamada, o pagamento ficaria preso. | Alta | Duas etapas: o consumer só registra `PENDING`, e um worker com lease processa |
| TL-04 | `payments.denied` e `inventory.released` processados em paralelo no Orders podiam causar *lost update*. | Alta | `SELECT ... FOR UPDATE` no pedido em todo handler de evento |
| TL-05 | Lease do relay sem *fencing*: um worker atrasado sobrescrevia o estado. | Média | Finalização condicional por `attempts` |
| TL-06 | Inbox no PostgreSQL: violação de PK aborta a transação, e o plano "inserir e continuar" falharia. | Média | A duplicata desfaz a transação inteira e confirma o offset (não há mais nada a fazer) |
| TL-07 | `Idempotency-Key` com repetição devolvendo 409, como na referência, quebra o contrato de idempotência. | Média | Repetição devolve o mesmo recurso |
| TL-08 | Liberação de reservas por tempo cogitada para "destravar" estoque. | Crítica | Proibida na v1 (D14): só sinalização |
| TL-09 | Rótulos de métrica com `orderId` explodiriam a cardinalidade do Prometheus. | Média | `orderId` apenas em spans e logs |
| TL-10 | DLT única por tópico misturaria falhas de consumidores diferentes de `payments.denied`. | Baixa | DLT por assinatura |

**Avaliação por critério** (estado atual do desenho):

| Critério | Avaliação | Observação |
|---|---|---|
| Responsabilidade | Boa | Fronteiras claras; o Orders não comanda |
| Coesão | Boa | Casos de uso por transição; reconciliação por domínio |
| Acoplamento | Aceitável | Acoplamento de contrato via repasse de dados (R-03); módulo técnico compartilhado (D4) |
| Testabilidade | Boa | Domínio puro; relógio e ids injetáveis; simulador determinístico |
| Extensibilidade | Boa | Envelope versionado; `correlationId` separado |
| Resiliência | Boa | Retry classificado, DLT, reconciliação, `UNKNOWN` |
| Observabilidade | Boa no papel | **Validada na Fase 6** com dados de pedidos reais em Jaeger, Loki e Grafana ([phase-6.md](../testing/evidence/phase-6.md)) |
| Segurança | Adequada para uso local | Exige trabalho antes de qualquer exposição pública |
| Manutenção | Média | Muitas peças para um sistema pequeno (R-17) |

**Problemas abertos, sem correção possível nesta fase:** R-01, R-02 e R-12 dependem de medição ou de decisão de produto.

## 26. Product Manager Review

1. **Resolve o problema?** Sim, no escopo declarado: nenhum pedido é confirmado sem reserva e autorização, e nenhum estoque fica preso em pedido cancelado, exceto no caso `UNKNOWN` documentado (R-02).
2. **Os fluxos fazem sentido para o negócio?** Sim. O ponto discutível é aceitar o pedido (`201`) e só depois descobrir que falta estoque ou que o produto não existe. É o preço da ausência de chamadas síncronas, e precisa estar claro na API e no vídeo.
3. **Há inconsistência que afetaria o cliente?** Um `PENDING` longo sem explicação (R-16). A janela `CONFIRMED` com reserva ainda `RESERVED` é invisível para o cliente e correta para o negócio.
4. **As compensações preservam a intenção?** Sim. O cliente só vê `CANCELLED` quando o estoque já voltou ao disponível.
5. **Estoque e pagamento são coerentes?** Sim: o preço vem do Inventory com snapshot na reserva, e o cliente não informa valor. A limitação é que não há cotação aceita pelo cliente (documentada).
6. **Os estados são compreensíveis?** Sim, com uma ressalva: `CANCELLATION_PENDING` precisa ser apresentado ao cliente como algo do tipo "cancelando, estoque sendo devolvido". Os motivos são códigos estáveis.
7. **A complexidade é proporcional?** **Para um negócio real desse tamanho, não** (R-17). Para o objetivo do projeto (portfólio que demonstra consistência distribuída), sim, desde que o README diga isso abertamente. Essa honestidade conta a favor diante de avaliadores experientes.
8. **As métricas mostram o que precisamos?** Sim para saúde da saga e confiabilidade. Faltam métricas de experiência do cliente, como "tempo até o cliente ver o estado final" via *polling*, que não temos como medir sem frontend.
9. **Principais riscos de produto:** demo que só funciona em máquina potente (R-12); afirmar resultados sem medição; vídeo longo demais. Mitigações: perfis, baseline publicada e roteiro focado em três falhas demonstráveis (Kafka fora, timeout de pagamento, chegada fora de ordem).
10. **Evoluções de maior benefício:** (a) expor `processingDelayed` e um `Retry-After` no `GET`; (b) TTL de reserva com anulação de autorização; (c) notificação por webhook; (d) a versão orquestrada para comparação, já planejada.

## 27. Definition of Done da Fase 0

| Critério | Status |
|---|---|
| Repositório local inspecionado | **Concluído e validado**: estava vazio, sem commits |
| README da referência lido | **Concluído e validado** |
| Código-fonte da referência inspecionado | **Concluído e validado** (escopo na [análise](reference-analysis.md)) |
| 9 capítulos do Workbook consultados | **Concluído, com ressalvas**: dois capítulos lidos com o trecho final apenas resumido (ver [fontes](../references.md)) |
| Problema, personas, escopo, métricas | Concluído (documentado) |
| Bounded contexts, responsabilidades, domínio, invariantes | Concluído (documentado) |
| Máquinas de estado, fluxos e intercalações | Concluído (documentado) |
| 7 tópicos, payloads, chaves, consumer groups | Concluído (documentado) |
| Outbox, Inbox, idempotência, concorrência | Concluído (documentado) |
| Falhas, DLT, timeouts, reconciliação | Concluído (documentado) |
| Schemas e APIs propostos | Concluído (documentado; migrations **não** escritas, por design) |
| Observabilidade, segurança, testes, infraestrutura | Concluído (documentado) |
| ADRs | Concluído: 16 ADRs aceitos |
| Diagramas C4 e de sequência | **Concluído e validado**: os 11 blocos Mermaid renderizaram sem erro com `@mermaid-js/mermaid-cli` 11 (um erro de sintaxe no fluxo C foi encontrado e corrigido) |
| Revisões de Tech Lead e de PM | Concluído |
| Ausência de contradições conhecidas entre os documentos | Revisão cruzada feita (ver relatório da entrega); sujeita à sua revisão |
| Decisões aprovadas | **Concluído** em 2026-12-14 (seção 28) |
| Versões e imagens validadas | Tags confirmadas no registry e imagens baixadas; validação por execução na Fase 1 |
| Consumo de memória medido | **Medido na Fase 1** (~1,4 GiB em repouso para `core` mais três serviços, na nuvem); ver [evidências](../testing/evidence/phase-1.md) |

## 28. Decisões aprovadas (2026-12-14)

| ID | Decisão aprovada | Observações |
|---|---|---|
| D1 | Spring Boot 4.2.0 | Compatibilidade verificada nos artefatos (seção 6.3). Execução real na Fase 1. |
| D2 | Liquibase 5.0.4 (BOM), sob FSL-1.1-ALv2 | Termos oficiais lidos e comparados com a 4.33.0 (Apache-2.0) no [ADR-016](../adr/ADR-016-liquibase-license.md). Telemetria desligada. |
| D3 | Uma instância MySQL com `orders_db` e `payments_db`, usuários separados | Separação lógica rigorosa. Instâncias independentes continuam possíveis só por configuração (URLs distintas). |
| D4 | `messaging-support`, aprovação condicional | Apenas infraestrutura genérica, protegida por ArchUnit. Se ficar complexo, voltamos a implementações locais. |
| D5 | BOLETO fora da v1 | `paymentType ∈ {PIX, CREDIT_CARD}` |
| D6 | **409 Conflict** (`IDEMPOTENCY_KEY_REUSED`) para chave reutilizada com payload diferente | Mesma chave e mesmo payload devolvem o recurso original sem reexecutar o efeito |
| D7 | Redis fora da v1 | Cache documentado como evolução (ADR-012) |
| D8 | Prometheus no perfil `observability` | Fase 6 |
| D9 | Tópicos declarados pelo serviço dono (`NewTopic`) | Auto-criação desligada no broker |
| D10 | `groupId`/pacote `io.github.guilhermedosantoss.sagacommerce` | |
| D11 | Cenários do simulador por prefixo de `customerId` (perfis `demo` e `test`) | Fase 4 |
| D12 | Worker de pagamento por polling (1s) | Fase 4 |
| D13 | DLT após retry bloqueante limitado | Fase 5 |
| D14 | Sem expiração automática de reservas | Reconciliação e diagnóstico em fases posteriores |
| D15 | `mysql:8.4.13`, `postgres:18.7`, `apache/kafka:4.3.2` | Tags confirmadas no registry |

Revisão de consistência das decisões D8–D13 e D15 contra o prompt mestre e as invariantes: nenhuma contradição crítica encontrada. Dois ajustes foram feitos: Awaitility fica na versão gerenciada pelo BOM (4.3.0) em vez da 4.4.0, e o ArchUnit é usado pelo núcleo, sem o engine JUnit 5.

## 29. Commits da Fase 0

Feitos no branch `claude/inspiring-tesla-28d0jj`, seguindo Conventional Commits e agrupados por responsabilidade (ver o histórico do PR da Fase 0).
