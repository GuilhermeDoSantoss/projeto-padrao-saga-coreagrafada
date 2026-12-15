# Saga Commerce — Distributed Order Processing

[![CI](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/workflows/ci.yml)
![Java](https://img.shields.io/badge/Java-21-blue)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.2.0-blue)
![Fase atual](https://img.shields.io/badge/fase-6%20de%207%20integrada-lightgrey)

> **Acompanhamento:** o andamento real de cada fase, com evidências, está no **[Checklist Mestre do projeto](docs/PROJECT_CHECKLIST.md)**.
>
> **Estado atual:** as **Fases 0 a 6 estão integradas e validadas em `main`** (Fase 6 pelo [#40](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/40), merge `db544e5`, com os 4 checks verdes). O pedido criado por HTTP percorre **Orders → Kafka → Inventory → Kafka → Payments → Kafka → Orders/Inventory** com três serviços, três bancos e só transações locais, e termina `CONFIRMED` ou `CANCELLED` (estoque insuficiente, ou pagamento recusado com o estoque devolvido exatamente uma vez). A Fase 5 acrescentou o replay **manual e auditado** das 8 DLTs (`ops-cli`), a reconciliação local que **só diagnostica**, a purga segura do outbox, limites de tempo no banco e injeção de falhas reais nos E2E. A Fase 6 acrescentou a **observabilidade**: um trace por pedido atravessando os três serviços e o outbox, logs no Loki, métricas no Prometheus e 4 dashboards no Grafana. A revisão final está em andamento: as correções estão integradas (`main` `06b978b`, 512 testes verdes no CI), e a revisão de segurança, arquitetura, performance e SLOs foi validada com **550 testes verdes**, benchmarks e alertas na stack real ([checklist](docs/PROJECT_CHECKLIST.md#fase-7--revisão-final-de-engenharia-e-portfólio); [baseline de performance](docs/testing/evidence/performance-baseline.md); [SLOs](docs/operations/slos.md)). Este README separa o que está **validado** do que está **projetado**.

---

## Sumário

| | | | |
|---|---|---|---|
| 1. [Apresentação](#1-apresentação) | 2. [Visão geral](#2-visão-geral) | 3. [Problema de negócio](#3-problema-de-negócio) | 4. [Objetivo e proposta de valor](#4-objetivo-e-proposta-de-valor) |
| 5. [Visão da arquitetura](#5-visão-da-arquitetura) | 6. [Microsserviços e responsabilidades](#6-microsserviços-e-responsabilidades) | 7. [Tecnologias](#7-tecnologias-utilizadas) | 8. [Padrões arquiteturais](#8-padrões-arquiteturais) |
| 9. [Saga Coreografada](#9-funcionamento-da-saga-coreografada) | 10. [Fluxo de sucesso](#10-fluxo-de-sucesso) | 11. [Falha de estoque](#11-falha-de-estoque) | 12. [Falha de pagamento e compensação](#12-falha-de-pagamento-e-compensação) |
| 13. [Transactional Outbox](#13-transactional-outbox) | 14. [Inbox e idempotência](#14-inbox-e-idempotência) | 15. [Consistência eventual](#15-consistência-eventual) | 16. [Resiliência](#16-estratégias-de-resiliência) |
| 17. [Observabilidade](#17-observabilidade-distribuída) | 18. [Estrutura do repositório](#18-estrutura-do-repositório) | 19. [Pré-requisitos](#19-pré-requisitos) | 20. [Execução com Docker](#20-execução-com-docker) |
| 21. [APIs](#21-apis-disponíveis) | 22. [Contratos de eventos](#22-contratos-de-eventos) | 23. [Testes](#23-estratégia-de-testes) | 24. [Evidências](#24-evidências-de-execução) |
| 25. [CI/CD](#25-cicd) | 26. [Segurança e limitações](#26-segurança-e-limitações) | 27. [Status](#27-status-de-implementação) | 28. [Roadmap](#28-roadmap) |
| 29. [Checklist](#29-checklist-de-acompanhamento) | 30. [Decisões arquiteturais](#30-decisões-arquiteturais) | 31. [Material para demonstração](#31-material-para-demonstração) | 32. [Documentação do projeto](#32-documentação-do-projeto) |

---

## 1. Apresentação

**Saga Commerce** é uma plataforma demonstrativa de processamento distribuído de pedidos. Ela usa o **Saga Pattern na abordagem coreografada**, com comunicação assíncrona por **Apache Kafka**, **Transactional Outbox**, **Transactional Inbox** e **idempotência persistente**, em três microsserviços **Java 21 + Spring Boot** com arquitetura hexagonal.

É um projeto de portfólio de engenharia de software distribuído, construído em fases com revisão crítica e evidências reais de execução.

## 2. Visão geral

| Aspecto | Escolha |
|---|---|
| Estilo | Microsserviços orientados a eventos, Saga **coreografada** (sem orquestrador central) |
| Serviços | `orders-service`, `inventory-service`, `payments-service` |
| Persistência | Um banco por serviço: MySQL (Orders), PostgreSQL (Inventory), MySQL (Payments) |
| Mensageria | Apache Kafka 4.3 em modo **KRaft**; 7 tópicos com chave `orderId` |
| Consistência | Transações locais, eventos, estados intermediários e compensações |
| Garantia de entrega | *At-least-once*, com efeitos idempotentes (sem prometer *exactly-once*) |
| Arquitetura interna | Hexagonal (Ports & Adapters) com DDD, verificada por ArchUnit |

## 3. Problema de negócio

Um pedido só pode ser confirmado quando há **estoque reservado** e **pagamento autorizado**. Estoque e pagamento pertencem a domínios diferentes, cada um com seu próprio banco, então **não existe transação ACID global**. Sem coordenação explícita, aparecem:

- pedidos confirmados sem reserva válida;
- estoque negativo (overselling) ou reservas duplicadas;
- cobranças duplicadas;
- pedidos cancelados com estoque ainda preso;
- eventos perdidos entre o commit no banco e a publicação no broker;
- mensagens duplicadas ou atrasadas que corrompem o estado.

## 4. Objetivo e proposta de valor

Demonstrar, com testes e evidências executáveis, que dá para manter **consistência de negócio entre microsserviços** usando **consistência eventual controlada**:

- estados intermediários visíveis ao cliente (por exemplo, `CANCELLATION_PENDING`);
- compensações aplicadas **exatamente uma vez** no efeito;
- recuperação automática de falhas técnicas (Kafka, banco, provedor de pagamento);
- nenhuma decisão de negócio tomada sem evidência. Um *timeout* de pagamento, por exemplo, **nunca** vira recusa.

> **Observação honesta de produto:** para um e-commerce real deste porte, um monólito modular seria mais simples. A complexidade aqui é intencional, porque o objetivo é demonstrar consistência em sistemas distribuídos ([blueprint, R-17](docs/architecture/phase-0-blueprint.md#24-risks-and-trade-offs)).

## 5. Visão da arquitetura

```mermaid
flowchart LR
    client["Cliente HTTP"]
    subgraph saga["Saga Commerce"]
        orders["orders-service<br/>:8081"]
        inventory["inventory-service<br/>:8082"]
        payments["payments-service<br/>:8083"]
        kafka[("Apache Kafka<br/>KRaft · 7 tópicos")]
        mysqlO[("MySQL<br/>orders_db")]
        pg[("PostgreSQL<br/>inventory_db")]
        mysqlP[("MySQL<br/>payments_db")]
    end
    client -- "REST /api/v1/orders" --> orders
    client -- "REST /api/v1/products" --> inventory
    orders <-- "eventos (outbox / inbox)" --> kafka
    inventory <-- "eventos (outbox / inbox)" --> kafka
    payments <-- "eventos (outbox / inbox)" --> kafka
    orders --- mysqlO
    inventory --- pg
    payments --- mysqlP
```

- Entre os serviços, a comunicação é **somente por Kafka**. Não há HTTP síncrono dentro da saga.
- Nenhum serviço acessa o banco de outro. No ambiente local, `orders_db` e `payments_db` ficam na mesma instância MySQL, com **usuários isolados** (decisão D3).
- Diagramas completos (C4 de contexto e de containers, componentes internos e sequências): [docs/architecture/diagrams.md](docs/architecture/diagrams.md).

## 6. Microsserviços e responsabilidades

| Serviço | É dono de | Banco | Publica | Consome |
|---|---|---|---|---|
| `orders-service` | Pedido e estado da saga visto pelo cliente; idempotência HTTP | MySQL `orders_db` | `orders.created`, `orders.confirmed` | `inventory.insufficient-stock`, `inventory.released`, `payments.authorized`, `payments.denied` |
| `inventory-service` | Catálogo, preço, saldos e reservas | PostgreSQL `inventory_db` | `inventory.reserved`, `inventory.insufficient-stock`, `inventory.released` | `orders.created`, `orders.confirmed`, `payments.denied` |
| `payments-service` | Pagamento via provedor **simulado** e reconciliação | MySQL `payments_db` | `payments.authorized`, `payments.denied` | `inventory.reserved` |
| `messaging-support` | Infraestrutura de mensageria **sem domínio**: provisionamento de tópicos, health checks, envelope de eventos, Transactional Outbox (writer e relay), Transactional Inbox e error handler com DLT | — | — | — |

Cada serviço tem as camadas `domain` (Java puro), `application` (casos de uso e ports) e `infrastructure` (adapters). As regras de dependência são verificadas por ArchUnit.

## 7. Tecnologias utilizadas

| Categoria | Tecnologia (versão efetivamente usada) | Status |
|---|---|---|
| Linguagem | Java 21 | Validado |
| Framework | Spring Boot 4.2.0 (Spring Framework 7.1.0) | Validado |
| Mensageria | Apache Kafka 4.3.2 (KRaft), Spring Kafka 4.2.0, kafka-clients 4.4.0 | Validado (infraestrutura) |
| Bancos | MySQL 8.4.13, PostgreSQL 18.7 | Validado |
| Persistência | Spring Data JPA (Hibernate 7.4.15) no Orders; Spring JDBC (`JdbcClient`, `SELECT ... FOR UPDATE`) no Inventory; HikariCP 7.1.0 | Validado (Orders na Fase 2, Inventory na Fase 3) |
| Migrations | Liquibase 5.0.4 (licença analisada no [ADR-016](docs/adr/ADR-016-liquibase-license.md)) | Validado |
| Testes | JUnit 6.1.3, Mockito 5.24.0, Testcontainers 2.0.5, ArchUnit 1.5.1, Awaitility | Validado |
| Build | Maven 3.10.3 (Maven Wrapper), multi-módulo | Validado |
| Qualidade de código | Spotless 3.12.0 (palantir-java-format 2.81.0), SpotBugs 4.10.5, JaCoCo 0.8.16, ArchUnit, Maven Enforcer | Validado (gates no `verify` desde a revisão da Fase 2) |
| Infraestrutura | Docker Compose (perfis `core` e `tools`) | Validado |
| CI | GitHub Actions, gitleaks, Dependency review, Dependabot | Validado (ver [seção 25](#25-cicd)) |
| Observabilidade | Micrometer Tracing + OpenTelemetry (OTLP), OpenTelemetry Collector 0.167, Jaeger 2.20, Loki 3.7, Prometheus 3.17, Grafana 13.4 | Implementado (Fase 6, em revisão no PR da fase) |
| API | OpenAPI (springdoc 3.3.0), Problem Details (RFC 9457), Bean Validation | Validado (Orders, Inventory e Payments) |
| Contratos | JSON Schema 2020-12 (networknt json-schema-validator 3.0.9, só em testes) | Validado: **os 7 eventos**, contra a mensagem real produzida e na cadeia de ponta a ponta |

## 8. Padrões arquiteturais

| Padrão | Uso no projeto | Status |
|---|---|---|
| Saga Coreografada | Coordenação entre os três serviços por eventos | Projetado ([ADR-001](docs/adr/ADR-001-choreographed-saga.md)) |
| Transactional Outbox | Publicação confiável depois do commit | **Validado** no Orders e no Inventory: writer transacional, relay com lease e fencing, MySQL e PostgreSQL ([ADR-005](docs/adr/ADR-005-transactional-outbox-polling.md)) |
| Transactional Inbox / Idempotent Consumer | Deduplicação durável de mensagens | **Validado** no Inventory (Fase 3), inclusive com entregas concorrentes do mesmo evento ([ADR-006](docs/adr/ADR-006-transactional-inbox-idempotency.md)) |
| Lock pessimista | Reserva sem overselling sob concorrência | **Validado** no Inventory: `SELECT ... FOR UPDATE`, `lock_timeout` 2s, ordem fixa dos locks ([ADR-007](docs/adr/ADR-007-inventory-concurrency-control.md)) |
| Hexagonal / Ports & Adapters | Estrutura interna dos serviços | Estrutura e regras ArchUnit validadas ([ADR-002](docs/adr/ADR-002-bounded-contexts-and-hexagonal.md)) |
| DDD | Bounded contexts, aggregates, invariantes | `Order` (Fase 2); `Product`, `StockLevel`, `StockReservation` e `ReservationPolicy` (Fase 3); Payments projetado |
| Database per service | Bancos isolados com usuários próprios | Validado ([ADR-003](docs/adr/ADR-003-database-per-service-and-identifiers.md)) |
| Máquinas de estados | Transições guardadas (`APPLIED` / `NO_OP` / `ANOMALY`) | Reserva, pedido e pagamento **validados por eventos reais**, incluindo eventos atrasados e contraditórios (Fases 3 e 4) ([ADR-008](docs/adr/ADR-008-state-machines-and-compensation.md)) |
| Retry, DLT e reconciliação | Recuperação de falhas | Retry bloqueante e DLT por assinatura nos três serviços; replay **manual e auditado** das DLTs e reconciliação local só de diagnóstico (Fase 5) ([ADR-014](docs/adr/ADR-014-timeouts-retries-reconciliation.md), [ADR-017](docs/adr/ADR-017-dlt-replay-operations.md)) |

CQRS completo, Event Sourcing e API Gateway foram avaliados e **não são adotados na v1** ([justificativa](docs/references.md#por-que-cqrs-completo-event-sourcing-e-api-gateway-ficam-fora-da-v1)).

## 9. Funcionamento da Saga Coreografada

Não existe orquestrador. Cada serviço reage a um **fato** publicado por outro, executa a própria **transação local** e publica um novo fato. A **autorização do pagamento é a transação pivô**:

| Passo | Tipo | Compensação |
|---|---|---|
| Criar pedido (`PENDING`) | Compensável | Cancelar pedido |
| Reservar estoque | Compensável | Liberar reserva |
| **Autorizar pagamento** | **Pivô** | — |
| Confirmar pedido e confirmar reserva | Retriáveis | — |

> As seções 10 a 12 descrevem os três fluxos **implementados e validados de ponta a ponta na Fase 4** (`e2e-tests`: `SagaFlowsIT`). Diagramas do código real por serviço: [orders-service.md](docs/architecture/orders-service.md), [inventory-service.md](docs/architecture/inventory-service.md) e [payments-service.md](docs/architecture/payments-service.md).

## 10. Fluxo de sucesso

```mermaid
sequenceDiagram
    autonumber
    participant C as Cliente
    participant O as Orders
    participant K as Kafka
    participant I as Inventory
    participant P as Payments
    C->>O: POST /api/v1/orders (Idempotency-Key)
    O-->>C: 201 Created {orderId, PENDING}
    O->>K: orders.created
    K->>I: orders.created
    I->>K: inventory.reserved (snapshot do preço)
    K->>P: inventory.reserved
    P->>K: payments.authorized
    K->>O: payments.authorized → CONFIRMED
    O->>K: orders.confirmed
    K->>I: orders.confirmed → reserva CONFIRMED
```

Estado final esperado: pedido `CONFIRMED`, pagamento `AUTHORIZED` e reserva `CONFIRMED`, sem nenhum efeito duplicado.

## 11. Falha de estoque

`orders.created` → o Inventory registra uma decisão **`REJECTED`**, sem alterar saldos → `inventory.insufficient-stock` → o Orders marca o pedido como `CANCELLED (INSUFFICIENT_STOCK)`. Nenhum pagamento é iniciado.

A decisão `REJECTED` fica gravada com `UNIQUE(order_id)`. Assim, um reprocessamento posterior não consegue reservar estoque para um pedido que já foi cancelado. **Validado de ponta a ponta na Fase 4** (E2E-02): o pedido termina `CANCELLED` (`INSUFFICIENT_STOCK`, ou `PRODUCT_UNAVAILABLE` para produto inexistente ou inativo) e **nenhum pagamento** é criado.

## 12. Falha de pagamento e compensação

```mermaid
sequenceDiagram
    autonumber
    participant O as Orders
    participant K as Kafka
    participant I as Inventory
    participant P as Payments
    P->>K: payments.denied
    par consumer group do Inventory
        K->>I: payments.denied
        I->>I: RESERVED → RELEASED (estoque devolvido 1×)
        I->>K: inventory.released
    and consumer group do Orders
        K->>O: payments.denied → CANCELLATION_PENDING
    end
    K->>O: inventory.released → CANCELLED
```

- O pedido **só vira `CANCELLED` com evidência da compensação** (`inventory.released`).
- **Validado de ponta a ponta na Fase 4** (E2E-03): pagamento `DENIED`, reserva `RELEASED`, saldos devolvidos e pedido `CANCELLED` só depois de `inventory.released`. Na Fase 3, o lado do Inventory: a liberação acontece uma única vez mesmo com `payments.denied` entregue duas vezes; reserva `CONFIRMED` nunca é liberada (`ANOMALY`); reserva inexistente ou valor divergente vão para a DLT e **nunca** compensam.
- Se `inventory.released` chegar antes de `payments.denied`, o pedido passa direto de `PENDING` para `CANCELLED`, e o `payments.denied` atrasado é ignorado como no-op.
- Máquinas de estado completas: [docs/architecture/state-machines.md](docs/architecture/state-machines.md).

## 13. Transactional Outbox

A mudança de negócio e o evento são gravados na **mesma transação local** (`outbox_events`). Um *relay* por polling faz o claim com `FOR UPDATE SKIP LOCKED` e lease, publica **fora** da transação e finaliza com *fencing*. Erros retriáveis (como o Kafka fora do ar) nunca descartam eventos.

| Item | Status |
|---|---|
| Tabela `outbox_events` (MySQL e PostgreSQL, com constraints) | **Validado** (Fase 1) |
| Relay com lease, fencing, ordem por agregado e backoff (`messaging-support`) | **Validado** (Fase 2): MySQL e PostgreSQL, broker pausado, crash do relay e relays concorrentes |
| Publicação de `orders.created` pelo Orders | **Validado** (Fase 2): integração e smoke test |
| Publicação de `inventory.*` pelo Inventory, com `causationId` do evento consumido | **Validado** (Fase 3), inclusive com o broker pausado (`InventoryKafkaOutageIT`) |

Arquitetura implementada e diagramas: [docs/architecture/orders-service.md](docs/architecture/orders-service.md).

## 14. Inbox e idempotência

| Camada | Mecanismo | Status |
|---|---|---|
| Consumo Kafka | `processed_messages` com PK `(consumer_name, event_id)`, primeira instrução da transação | **Validado** (Fase 3): duplicata, 8 entregas simultâneas, reentrega depois de reiniciar o consumer |
| HTTP | `Idempotency-Key` durável com fingerprint do payload; mesma chave e payload diferente → **409**; 10 requisições concorrentes → 1 pedido | **Validado** (Fase 2) |
| Publicação | `eventId` estável em toda republicação do outbox | **Validado** (Fase 2) |
| Negócio | `UNIQUE(order_id)` em reservas e pagamentos; transições guardadas | Reservas (Fase 3) e pagamentos (Fase 4) **validados** |
| HTTP — ajustes de estoque | `Idempotency-Key` com fingerprint em `stock_adjustments` (trilha de auditoria) | **Validado** (Fase 3), inclusive 6 requisições concorrentes com a mesma chave |
| Provedor de pagamento | Chave idempotente estável (`paymentId`); `UNKNOWN` reconciliado por consulta, sem segunda cobrança | **Validado** (Fase 4) |

## 15. Consistência eventual

O cliente recebe `201 Created` assim que o pedido é **persistido localmente**, não quando a saga termina. O estado evolui de forma assíncrona (`PENDING` → `CONFIRMED` / `CANCELLATION_PENDING` / `CANCELLED`) e é consultado pelo `GET`. Não existe ordem global entre tópicos; a ordem é garantida por pedido (chave `orderId`) dentro de cada tópico.

## 16. Estratégias de resiliência

| Estratégia | Status |
|---|---|
| Serviço continua *ready* e aceitando pedidos com o Kafka fora; o outbox publica quando o broker volta | **Validado** (`KafkaOutageIT`, `OrderOutboxResilienceIT`) |
| Evento gravado antes de um reinício é publicado pela próxima instância | **Validado** (`OrderOutboxResilienceIT`) |
| Provisionamento de tópicos com retry até o broker voltar | **Validado** |
| Retry bloqueante com backoff (1s → 30s, 8 entregas) e DLT por assinatura; offset não confirmado se a DLT falhar | **Validado** (Fase 3: `DeadLetterErrorHandlersIT`, `InventoryEventFlowIT`) |
| `lock_timeout` de 2s vira erro retriável, sem deixar rastro | **Validado** (`StockConcurrencyIT`) |
| Limites de tempo no banco (`socketTimeout` 30 s, validação 2 s, espera do pool 5 s): banco que para de responder vira `503` e erro retriável, nunca espera sem limite | **Fase 5** (`ReliabilityIT.aShortMySqlOutageIsAbsorbedByTheRetriesWithoutAnyDeadLetter`) |
| Falha mais longa que os ~91 s de retry: o evento fica na DLT **sem** reprocessamento automático; replay manual auditado (`ops-cli`), com portão de prontidão, no máximo 3 replays e só para erro técnico | **Fase 5** (`DltReplayerIT`, `ReliabilityIT.anOutageLongerThanTheRetryBudget…`) — [runbook](docs/operations/dlt-runbook.md) |
| Evento inválido fica na DLT para investigação e nunca entra em replay | **Fase 5** (`ReliabilityIT.anInvalidEventIsParkedForInvestigationAndNeverReplayed`) |
| Pagamento `UNKNOWN`: consulta ao provedor com a mesma chave, sem segunda cobrança; revisão manual após 30 min **sem** virar recusa | **Validado** (Fase 4) e sinalizado em métricas (Fase 5) |
| Reconciliação local sem orquestrador: pedidos parados (`stalled_since`), reservas antigas, INV-13, pagamentos atrasados e divergências com o provedor — **só diagnostica** | **Fase 5** (`OrderSagaEventsIT`, `InventoryReconciliationIT`, `PaymentWorkerIT`) |
| Compensação com o Inventory fora: o pedido espera em `CANCELLATION_PENDING` e é cancelado quando a liberação acontece, uma única vez | **Fase 5** (`ReliabilityIT.aCompensationWaitsWhileInventoryIsDown…`, E2E-11) |
| Retenção do outbox: só linhas `SENT` com mais de 7 dias são apagadas; `PENDING`, `IN_FLIGHT` e `PARKED` nunca; `PARKED` reenfileirado por script | **Fase 5** (`AbstractOutboxRelayIT`, `scripts/outbox-requeue.sh`) |
| Nenhuma liberação de reserva por simples decurso de tempo | Decisão aprovada (D14), mantida na reconciliação |

## 17. Observabilidade distribuída

**Implementado na Fase 6** ([ADR-010](docs/adr/ADR-010-distributed-observability.md), guia completo em [observability.md](docs/operations/observability.md)):

- **Um trace por pedido** atravessando os três serviços **e o Transactional Outbox**: o `traceparent` é gravado na mesma transação do fato (`outbox_events.traceparent`, e `payments.traceparent` para o worker), o relay publica num span filho desse contexto e o consumer continua o trace pelo header Kafka. O contexto sobrevive ao relay, a outra instância e a restart (testado).
- **Logs JSON** em todos os serviços, com `traceId`, `spanId`, `orderId`, `correlationId`, `eventId`, `eventType` e `topic` (MDC limpo a cada registro Kafka), exportados ao **Loki** via OpenTelemetry Collector no perfil `observability`.
- **Métricas no Prometheus** (`/actuator/prometheus`): passos da saga (`saga.step`), **duração da saga** por desfecho com histogramas (p50/p95), outbox (publicações, atraso fato→ack), **lag por assinatura** lido do broker, DLT (enviados, retidos, replays), provider de pagamento, reconciliações e os *gauges* da Fase 5. Nenhum identificador vira label (testado).
- **Grafana** com 4 dashboards provisionados como código (*Saga Overview*, *Kafka & Messaging*, *Payments & Reliability*, *Infrastructure & Services*), links log → trace e trace → logs, e **14 regras de alerta** no Prometheus.
- **Telemetria nunca bloqueia o negócio**: com o backend de traces congelado, a saga termina normalmente (E2E).

```bash
scripts/infra-up.sh core observability
```

```bash
SPRING_PROFILES_ACTIVE=demo,observability scripts/start-services.sh
```

```bash
scripts/observability-smoke.sh
```

Grafana em `http://localhost:3000` (usuário `admin`, senha `GRAFANA_ADMIN_PASSWORD` do `.env`), Jaeger em `http://localhost:16686`, Prometheus em `http://localhost:9090`. Health, liveness (com `outboxRelay`) e readiness continuam no Actuator.

## 18. Estrutura do repositório

```text
.
├── messaging-support/         infraestrutura de mensageria compartilhada, sem domínio
├── orders-service/            MySQL orders_db       · porta 8081
├── inventory-service/         PostgreSQL inventory_db · porta 8082
├── payments-service/          MySQL payments_db     · porta 8083
├── ops-cli/                   ferramenta de operação: inventário, replay auditado e status das DLTs
├── e2e-tests/                 saga completa: os 3 jars reais + MySQL, PostgreSQL e Kafka (Testcontainers)
├── infrastructure/docker/     compose.yaml, scripts de inicialização dos bancos e observability/ (Collector, Loki, Prometheus, Grafana)
├── scripts/                   init-env, infra-up/down, start/stop-services, smoke-test, observability-smoke, ops-cli, outbox-requeue, verificações
├── contracts/                 JSON Schemas versionados dos eventos
├── docs/                      arquitetura, ADRs, eventos, testes, operação e checklist
└── .github/                   workflow de CI e Dependabot
```

READMEs dos módulos: [contratos](contracts/README.md) · [messaging-support](messaging-support/README.md) · [orders-service](orders-service/README.md) · [inventory-service](inventory-service/README.md) · [payments-service](payments-service/README.md) · [ops-cli](ops-cli/README.md) · [e2e-tests](e2e-tests/README.md) · [infraestrutura Docker](infrastructure/docker/README.md).

## 19. Pré-requisitos

- **Java 21** (o build exige 21 ou superior).
- **Docker** com Compose v2. Necessário para a infraestrutura e para os testes de integração (Testcontainers).
- Maven é opcional: o `./mvnw` baixa o Maven 3.10.3.
- Memória: o perfil `core` com os três serviços usa **~1,4 GiB** em repouso (medido). Em máquinas com cerca de 4 GB, rode um ou dois serviços por vez. O perfil `observability` acrescenta cinco containers (limites somados de 1,6 GiB; consumo medido em [phase-6.md](docs/testing/evidence/phase-6.md)) e é opcional.

## 20. Execução com Docker

```bash
scripts/init-env.sh
```

```bash
scripts/infra-up.sh core
```

```bash
./mvnw -DskipTests package
```

```bash
scripts/start-services.sh
```

```bash
scripts/smoke-test.sh --with-services
```

```bash
scripts/stop-services.sh && scripts/infra-down.sh
```

O `start-services.sh` usa o perfil `demo` por padrão (Swagger e cenários de falha do provedor simulado). Para a observabilidade, suba também o perfil Compose `observability` e use `SPRING_PROFILES_ACTIVE=demo,observability` (veja a [seção 17](#17-observabilidade-distribuída)). O `init-env.sh` gera um `.env` ignorado pelo git, com senhas aleatórias. Detalhes, topologia do Kafka e troubleshooting: [runbook da Fase 1](docs/operations/phase-1-runbook.md).

## 21. APIs disponíveis

| Serviço | Endpoint | Status |
|---|---|---|
| Os três (porta de gerenciamento: 9081, 9082 e 9083) | `GET /actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness`, `/actuator/info`, `/actuator/prometheus`; na porta da API, `/actuator/**` responde 404 | **Validado** |
| Orders | `POST /api/v1/orders` (header `Idempotency-Key`), `GET /api/v1/orders/{orderId}`; OpenAPI em `/swagger-ui.html` (perfil `demo`) | **Validado** (Fase 2) |
| Inventory | `POST/GET /api/v1/products` (paginado), `GET /api/v1/products/{id}`, `GET /api/v1/products/{id}/stock`, `POST /api/v1/products/{id}/stock/adjustments` (header `Idempotency-Key`), `GET /api/v1/stock-reservations?orderId=`; OpenAPI em `/swagger-ui.html` (perfil `demo`) | **Validado** (Fase 3) |
| Payments | `GET /api/v1/payments?orderId=` (somente leitura operacional, com as tentativas); OpenAPI em `/swagger-ui.html` (perfil `demo`) | **Validado** (Fase 4) |

Contratos detalhados: [blueprint §17](docs/architecture/phase-0-blueprint.md#17-rest-api-contracts). Exemplo real de criação, replay e conflito: [evidências da Fase 2](docs/testing/evidence/phase-2.md#3-exemplos-reais-para-documentação-e-vídeo).

```bash
curl -i -X POST http://localhost:8081/api/v1/orders \
  -H 'Content-Type: application/json' -H 'Idempotency-Key: demo-0001-abcdef' \
  -d '{"customerId":"demo-customer-001","productId":"0194b9a6-7e3c-7d2a-9b41-5f8a2c1e0d33","quantity":2,"paymentType":"PIX"}'
```

`201` significa pedido **aceito e persistido**, não saga concluída. Repetir a chamada com a mesma chave devolve a mesma resposta com `Idempotent-Replayed: true`.

```bash
curl -i -X POST http://localhost:8082/api/v1/products \
  -H 'Content-Type: application/json' \
  -d '{"name":"Teclado mecânico","unitPriceCents":12990,"initialQuantity":3}'
```

Com o produto criado, um pedido para ele percorre a saga inteira: reserva, pagamento e confirmação. Consulte o resultado em `GET /api/v1/orders/{orderId}`, `GET /api/v1/stock-reservations?orderId=...` e `GET /api/v1/payments?orderId=...`. Para ver a compensação, peça mais de R$ 1.000,00 com `CREDIT_CARD`: o provedor simulado recusa e o estoque volta. Exemplos reais: [evidências da Fase 3](docs/testing/evidence/phase-3.md#3-exemplos-reais-para-documentação-e-vídeo) e [da Fase 4](docs/testing/evidence/phase-4.md).

## 22. Contratos de eventos

| Tópico | Produtor | Consumidores | Provisionado |
|---|---|---|---|
| `orders.created` | Orders | Inventory | Publicado (Fase 2) e **consumido pelo Inventory** (Fase 3) ([schema](contracts/events/orders.created/v1.schema.json)) |
| `orders.confirmed` | Orders | Inventory | **Validado** de ponta a ponta (Fase 4) ([schema](contracts/events/orders.confirmed/v1.schema.json)) |
| `inventory.reserved` | Inventory | Payments | **Validado** de ponta a ponta (Fase 4) ([schema](contracts/events/inventory.reserved/v1.schema.json)) |
| `inventory.insufficient-stock` | Inventory | Orders | **Validado** de ponta a ponta (Fase 4) ([schema](contracts/events/inventory.insufficient-stock/v1.schema.json)) |
| `inventory.released` | Inventory | Orders | **Validado** de ponta a ponta (Fase 4) ([schema](contracts/events/inventory.released/v1.schema.json)) |
| `payments.authorized` | Payments | Orders | **Validado** de ponta a ponta (Fase 4) ([schema](contracts/events/payments.authorized/v1.schema.json)) |
| `payments.denied` | Payments | Inventory e Orders | **Validado** de ponta a ponta (Fase 4) ([schema](contracts/events/payments.denied/v1.schema.json)); nunca publicado por timeout |

Os sete tópicos têm 3 partições e retenção de 7 dias, e todos os eventos usam `orderId` como chave. Cada serviço declara as DLTs dos seus consumidores (`<tópico>.<serviço>.dlt`, 1 partição, 14 dias): **8 no total**, 4 do Orders, 3 do Inventory e 1 do Payments ([runbook](docs/operations/dlt-runbook.md#2-inventário-das-8-dlts)). Envelope (`eventId`, `correlationId`, `causationId`, `schemaVersion`...) e payloads: [catálogo de eventos](docs/events/event-catalog.md).

## 23. Estratégia de testes

| Nível | Ferramentas | Estado atual |
|---|---|---|
| Unitários, contrato e arquitetura | JUnit 6, Mockito, ArchUnit | 278 testes (Fase 6; 234 em `main`) |
| Integração | Testcontainers com MySQL, PostgreSQL e Kafka reais | 186 testes (Fase 6; 174 em `main`), incluindo concorrência real (até 20 threads), eventos contraditórios simultâneos, workers concorrentes, broker pausado, purga do outbox e o replay de DLT contra Kafka real |
| E2E de ponta a ponta | Módulo `e2e-tests`: os 3 jars reais em JVMs separadas + MySQL, PostgreSQL, Kafka e (Fase 6) Jaeger | 23 testes: os 5 de observabilidade da Fase 6 (`SagaObservabilityIT`: trace único nos 3 serviços, rejeição e compensação no trace, pedidos concorrentes, backend de traces fora, cardinalidade) e E2E-01, 02, 03, 07, 09, 10 (duas variantes), 13 e provedor indisponível; os 6 de confiabilidade da Fase 5 (`ReliabilityIT`: banco além do retry com replay, evento inválido, Kafka fora, MySQL fora, `kill -9` e compensação com o Inventory fora); e os 3 da auditoria (os 8 consumer groups reconsumindo tudo, com e sem a Inbox, e duas JVMs do Payments) |
| Contrato de eventos | JSON Schema 2020-12 | **Os 7 eventos** validados contra a mensagem real produzida e na cadeia de causalidade de ponta a ponta |
| Cenários E2E (20) | Registro | **19 validados** (E2E-01 a 19, na revisão final); E2E-20 não aplicável. Registro em [E2E_SCENARIOS.md](docs/testing/E2E_SCENARIOS.md) |
| Análise estática e formatação | SpotBugs (0 achados), Spotless, JaCoCo (informativo, gate da Fase 6: 79,5% de linhas no `messaging-support`, 92,7% no Orders, 95,4% no Inventory, 88,1% no Payments, 74,9% no `ops-cli`) | No `verify` |
| Smoke test | `scripts/smoke-test.sh` e `scripts/observability-smoke.sh` | 70 verificações funcionais (27 da Fase 1 + 7 do Orders + 13 do Inventory + 21 da saga completa + 2 da Fase 5) e 33 de observabilidade (Fase 6) |

Estratégia completa: [docs/testing/test-strategy.md](docs/testing/test-strategy.md).

## 24. Evidências de execução

| Onde | O quê | Resultado |
|---|---|---|
| Nuvem do Claude Code (revisão final, PR 1: correções; *worktree* limpo do commit `09ee230`) | `./mvnw clean verify`, smoke funcional e de observabilidade com os *jars* desse gate | **512 testes, 0 falhas** (296 + 192 + 24 E2E); SpotBugs 0; **70/70** e **33/33** ([final-review-pr1.md](docs/testing/evidence/final-review-pr1.md)) |
| Nuvem do Claude Code (*worktree* limpo de `main` `db544e5`, depois do #40) | `./mvnw clean verify` no código integrado e validação das configurações da observabilidade com os próprios binários | **487 testes, 0 falhas** (98+77+59+38+6 unitários e de arquitetura; 57+39+55+29+6 de integração; 23 E2E, com os 5 do `SagaObservabilityIT`); SpotBugs 0 nos 6 módulos; Spotless ok; BUILD SUCCESS em 15:21 (término 2026-12-15T09:06:34Z) ([phase-6.md §10](docs/testing/evidence/phase-6.md#10-verificação-depois-do-merge-main-db544e5)) |
| GitHub Actions (push de `main` `db544e5`, depois do #40) | Build, integração com o E2E e gitleaks | **487 testes, 0 falhas** (278 + 186 + 23 E2E); SpotBugs 0 ([run 49501058071](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49501058071)) |
| Nuvem do Claude Code (branch `claude/phase-6-observability`, 2026-12-15T08:03Z) | `./mvnw clean verify` (com Spotless, SpotBugs, JaCoCo e o E2E com Jaeger) | **487 testes, 0 falhas** (278 + 186 + 23 E2E); SpotBugs 0 ([phase-6.md](docs/testing/evidence/phase-6.md)) |
| Nuvem do Claude Code (stack Compose com o perfil `observability`) | `scripts/observability-smoke.sh`, `scripts/smoke-test.sh --with-services` e `scripts/demo-long-outage.sh` | **33/33** e **70/70**; traces reais dos fluxos A, B, C e da falha prolongada com DLT e replay (37 spans num único trace); capturas em [docs/testing/evidence/img/](docs/testing/evidence/img/) |
| GitHub Actions (push de `main` `0bf5a4a`, depois do #39) | Build, integração com o E2E e gitleaks | **Verde** ([run 49469894557](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49469894557)) |
| GitHub Actions (push de `main` `3672149`, depois do #38) | Build, integração com o E2E e gitleaks | **426 testes, 0 falhas** (234 + 174 + 18 E2E); SpotBugs 0 ([run 49465146514](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49465146514)) |
| Nuvem do Claude Code (auditoria geral, branch `claude/audit-consolidation`, 2026-12-15T04:05Z) | `./mvnw clean verify` e o módulo E2E de novo no último commit | **426 testes, 0 falhas** (234 + 174 + 18 E2E); SpotBugs 0. Baseline de `main` `a1a4bd6`: 418 testes verdes ([auditoria](docs/testing/evidence/audit-2026-12-15.md)) |
| Nuvem do Claude Code (auditoria, volumes novos) | `scripts/smoke-test.sh --with-services` e `scripts/demo-long-outage.sh` | **70/70**; DLT em 147 s e replay auditado → `CONFIRMED` |
| Nuvem do Claude Code (branch da Fase 5, commit `8af2ab3`, 2026-12-15T02:20Z) | `./mvnw clean verify` (com Spotless, SpotBugs, JaCoCo e o E2E) | **418 testes, 0 falhas** (230 + 173 + 15 E2E); SpotBugs 0 achados (BUILD SUCCESS) |
| Nuvem do Claude Code (mesmo branch, volumes novos) | `scripts/smoke-test.sh --with-services` | **70/70** (repetido depois da demonstração: 70/70) |
| Nuvem do Claude Code (stack Compose, política de retry de produção) | `scripts/demo-long-outage.sh` | Evento na DLT em 171 s; nada reprocessado sozinho; replay auditado → `CONFIRMED`; segundo replay sem efeito ([phase-5.md §1.1](docs/testing/evidence/phase-5.md#11-a-mesma-falha-com-a-política-de-produção-stack-compose)) |
| Nuvem do Claude Code (branch da Fase 4, commit `f2e94c8`, 2026-12-15T00:11Z) | `./mvnw clean verify` (com Spotless, SpotBugs, JaCoCo e o E2E) | **393 testes, 0 falhas**; SpotBugs 0 achados (BUILD SUCCESS) |
| GitHub Actions (push de `f2e94c8`, attempt 2) | Build, integração com o E2E (os mesmos 393 testes) e gitleaks | **Sucesso** ([run 49425382626](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49425382626)); a attempt 1 falhou ao baixar o POM pai do Maven Central (transitório) |
| Nuvem do Claude Code (mesmo commit, volumes novos) | `scripts/smoke-test.sh --with-services` | **68/68** |
| Nuvem do Claude Code (branch da Fase 3, base `main` `f2161fc`, 2026-12-14) | `./mvnw clean verify` | 315 testes, 0 falhas; smoke 48/48 |
| Nuvem do Claude Code (`main` `1aa3e65`, Maven 3.10.3, 2026-12-14T08:11Z) | `./mvnw clean verify` (com Spotless, SpotBugs e JaCoCo) | **177 testes, 0 falhas**; SpotBugs 0 achados (BUILD SUCCESS) |
| Nuvem do Claude Code (mesmo SHA, 2026-12-14T08:12Z) | `scripts/smoke-test.sh --with-services` | **34/34** |
| GitHub Actions (`main`, push `c4b41e3`, 2026-12-14T11:52Z) | Build (Spotless, SpotBugs, unitários e arquitetura), integração e gitleaks | **Sucesso** ([run 49278766443](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49278766443)) |
| GitHub Actions (PR #29, head `cb64cd8`, com o código consolidado) | Os 4 jobs, incluindo o *Dependency review* | **Sucesso** ([run 49245885012](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49245885012), reexecutado depois da ativação do *Dependency graph*) |
| GitHub Actions (`main`, push `1aa3e65`) | Build, integração e gitleaks | **Sucesso** ([run 49241068446](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49241068446)), com artefatos de cobertura |
| Nuvem do Claude Code (código de `main` da Fase 1, 2026-12-14) | `./mvnw clean verify` e smoke | 70 testes, 0 falhas; 27/27 |
| GitHub Actions (`main`, push `401aed1`) | Build, integração e gitleaks | **Sucesso** ([run 49224531762](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49224531762)); o Dependency review só roda em PRs |
| Notebook pessoal | — | Não executado (não é requisito) |

Detalhes: [evidências da Fase 1](docs/testing/evidence/phase-1.md) (inclui memória medida), [da Fase 2](docs/testing/evidence/phase-2.md) (Orders: testes, smoke, exemplos HTTP, MySQL e Kafka reais, defeitos corrigidos) [da Fase 3](docs/testing/evidence/phase-3.md) (Inventory: concorrência, Inbox, Outbox, DLT, exemplos reais, revisão independente) [da Fase 4](docs/testing/evidence/phase-4.md) (saga completa: os três fluxos, cadeia de eventos, resposta perdida do provedor, revisão independente) e [da Fase 5](docs/testing/evidence/phase-5.md) (falha prolongada → DLT → replay auditado, injeção de falhas, reconciliação, revisão independente).

## 25. CI/CD

Workflow [`ci.yml`](.github/workflows/ci.yml): build com testes unitários e de arquitetura, **formatação (Spotless) e análise estática (SpotBugs)**, testes de integração (Testcontainers) com relatório de cobertura (JaCoCo, publicado como artefato), varredura de segredos (gitleaks) e *Dependency review* em PRs. O download do Maven pelo wrapper tem tentativas limitadas, registra o código HTTP e respeita o `Retry-After` quando o repositório limita a taxa (429), com jitter para runs simultâneos. O Dependabot cobre Maven, Actions e imagens Docker, sempre contra `main`; para MySQL, PostgreSQL e Kafka, só propõe *patches* (as linhas de versão são fixadas pelos ADR-003/004).

**Todo PR tem base `main`.** O branch `claude/inspiring-tesla-28d0jj` é histórico e não recebe mudanças.

**Gate local antes de abrir um PR** (o mesmo que o CI executa):

```bash
./mvnw spotless:apply
```

```bash
./mvnw clean verify
```

```bash
scripts/check-image-versions.sh && scripts/check-secrets.sh
```

```bash
scripts/infra-up.sh core && ./mvnw -DskipTests package && scripts/start-services.sh && scripts/smoke-test.sh --with-services
```

O `verify` falha se o código não estiver formatado, se o SpotBugs encontrar defeitos (exclusões justificadas em [`config/spotbugs/exclude.xml`](config/spotbugs/exclude.xml)) ou se qualquer teste falhar. A cobertura do JaCoCo é informativa, sem meta artificial: o critério são testes que exercitam regras de negócio e falhas distribuídas.

> **Estado do CI:** `main` está **verde** em `db544e5` ([run 49501058071](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49501058071)); o PR da Fase 6 (#40) teve os 4 checks verdes antes do merge. O *Dependency review* roda num workflow próprio, só em pull request, para que um run de push não satisfaça o check obrigatório com um `skipped`. **A proteção de `main` está ativa** (conferida pela API autenticada de novo depois do #40): ruleset `main-protection` com PR obrigatório, os 4 checks obrigatórios (`strict`), sem *force push*, sem exclusão e sem *bypass* ([main-protection.md](docs/operations/main-protection.md)). **`main` é o branch padrão do GitHub**; o branch antigo `claude/inspiring-tesla-28d0jj` é só histórico.

## 26. Segurança e limitações

- **Sem autenticação**: o projeto é uma demonstração local. Não exponha publicamente ([ADR-015](docs/adr/ADR-015-security-and-isolation.md)).
- **Nenhum segredo versionado**: o `.env` é gerado localmente e ignorado pelo git; o gitleaks roda no CI. As portas dos containers ficam presas em `127.0.0.1`.
- **Menor privilégio**: um usuário por banco, e o dono do PostgreSQL não é superusuário.
- **Kafka com um único broker** (RF 1): **não** há alta disponibilidade.
- **Pagamento simulado**: nenhum dinheiro real é movimentado.
- **`Idempotency-Key` com escopo global**: sem identidade autenticada, a chave não é associada a um cliente. Com autenticação, a chave passa a ser `(principal, chave)`.
- **Swagger UI e `/v3/api-docs` só no perfil `demo`** (resolvido na Fase 4, PEND-F2-03): sem perfil, os três serviços respondem `404`. Os cenários de falha do provedor simulado (`sim-*`) também só existem nos perfis `demo` e `test`.
- **Ajustes de estoque sem autenticação**, como toda a API da v1. A chave do ajuste não expira: a linha em `stock_adjustments` é a trilha de auditoria.
- **Actuator HTTP**: só `health`, `info` e `prometheus`, numa porta de gerenciamento separada da API (9081 a 9083); a API escuta só em `127.0.0.1` e limita o corpo das requisições a 16 KB (testado). O Grafana exige login (senha gerada no `.env`).
- **Licença do repositório**: ainda não definida (ver [decisões pendentes](docs/PROJECT_CHECKLIST.md#10-decisões-pendentes)).

## 27. Status de implementação

| Fase | Escopo | Status | Integração |
|---|---|---|---|
| 0 | Discovery, Product Thinking e System Design | **Validada** | [PR #2](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/2) → `main` |
| 1 | Foundation & Infrastructure | **Validada** (perfis Spring entregues na Fase 4) | [PR #1](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/1) (via #2 em `main`) |
| 2 | Orders Service | **Validada** (CI com os 4 jobs verdes) | [PR #17](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/17) e [PR #26](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/26) → `main` (integrados) |
| 3 | Inventory Service | **Validada** (CI do PR com os 4 jobs verdes) | [PR #34](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/34) → `main` (integrado, merge `2eb811a`) |
| 4 | Payments e Saga completa | **Validada** (CI do PR com os 4 jobs verdes) | [#35](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/35) → `main` (integrado, merge `cf248f0`) |
| 5 | Reliability Engineering | **Validada** (CI do PR com os 4 jobs verdes; `main` verde depois do merge) | [#37](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/37) → `main` (integrado, merge `a1a4bd6`) |
| 6 | Observability Engineering | **Validada** (CI do PR com os 4 jobs verdes; `main` **verde** depois do merge) | [#40](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/40) → `main` (integrado, merge `db544e5`) |
| 7 | Revisão final e portfólio | Em andamento: correções integradas; segurança, arquitetura, performance e SLOs validados e em revisão; apresentação pendente ([checklist](docs/PROJECT_CHECKLIST.md#fase-7--revisão-final-de-engenharia-e-portfólio)) | — |

## 28. Roadmap

```mermaid
gantt
    dateFormat  YYYY-MM-DD
    title Saga Commerce — metas de planejamento
    section Concluído
    Fase 0 System Design          :done, f0, 2026-12-14, 1d
    Fase 1 Foundation             :done, f1, 2026-12-14, 1d
    Fase 2 Orders Service         :done, f2, 2026-12-14, 1d
    section Implementação
    Fase 3 Inventory Service      :done, f3, 2026-12-14, 1d
    Fase 4 Payments e Saga        :done, f4, 2026-12-14, 2d
    section Confiabilidade e entrega
    Fase 5 Reliability            :done, f5, 2026-12-15, 1d
    Fase 6 Observability          :done, f6, 2026-12-15, 1d
    Fase 7 Revisão e portfólio    :f7, after f6, 10d
```

As datas são metas de planejamento; qualidade, invariantes e segurança não são sacrificadas para cumprir o calendário. Prazo final: **28/02/2027**.

## 29. Checklist de acompanhamento

O **[docs/PROJECT_CHECKLIST.md](docs/PROJECT_CHECKLIST.md)** é a fonte de verdade do andamento. Ele traz o estado de cada atividade, com evidência (commit, PR, run do CI, teste), os quality gates, os riscos, as decisões pendentes e a preparação da documentação didática e do vídeo. Os 20 cenários E2E estão em [docs/testing/E2E_SCENARIOS.md](docs/testing/E2E_SCENARIOS.md).

## 30. Decisões arquiteturais

| ADR | Decisão |
|---|---|
| [001](docs/adr/ADR-001-choreographed-saga.md) | Saga coreografada |
| [002](docs/adr/ADR-002-bounded-contexts-and-hexagonal.md) | Três bounded contexts e arquitetura hexagonal |
| [003](docs/adr/ADR-003-database-per-service-and-identifiers.md) | Banco por serviço e UUIDv7 |
| [004](docs/adr/ADR-004-kafka-delivery-semantics.md) | Kafka e semântica *at-least-once* |
| [005](docs/adr/ADR-005-transactional-outbox-polling.md) | Transactional Outbox com polling |
| [006](docs/adr/ADR-006-transactional-inbox-idempotency.md) | Inbox transacional e idempotência |
| [007](docs/adr/ADR-007-inventory-concurrency-control.md) | Controle de concorrência do estoque |
| [008](docs/adr/ADR-008-state-machines-and-compensation.md) | Máquinas de estado e compensações |
| [009](docs/adr/ADR-009-simulated-payment-provider.md) | Provedor de pagamento simulado |
| [010](docs/adr/ADR-010-distributed-observability.md) | Observabilidade distribuída |
| [011](docs/adr/ADR-011-docker-for-limited-hardware.md) | Docker para hardware limitado |
| [012](docs/adr/ADR-012-redis-not-in-v1.md) | Redis fora da v1 |
| [013](docs/adr/ADR-013-event-contract-versioning.md) | Versionamento de contratos |
| [014](docs/adr/ADR-014-timeouts-retries-reconciliation.md) | Timeouts, retries, DLT e reconciliação |
| [015](docs/adr/ADR-015-security-and-isolation.md) | Segurança e isolamento |
| [016](docs/adr/ADR-016-liquibase-license.md) | Liquibase 5 e a licença FSL |
| [017](docs/adr/ADR-017-dlt-replay-operations.md) | Replay manual e auditado das DLTs |

## 31. Material para demonstração

Depois das fases técnicas, o projeto vai virar material de apresentação. O material final **ainda não foi produzido**; as Fases 2, 3 e 4 já deixaram evidências reutilizáveis (exemplos HTTP, registros Kafka com a cadeia de causalidade da saga, DLT, estado dos três bancos, captura do OpenAPI e diagramas de sequência do Orders, do Inventory e do Payments a partir do código real):

- guia didático em PT-BR, ligando cada conceito a classes, eventos e testes reais (base para o Orders já pronta em [orders-service.md](docs/architecture/orders-service.md#4-mapa-para-a-explicação-em-vídeo));
- diagramas C4, de sequência, de compensação, de outbox/inbox, de estados, de observabilidade e de recuperação;
- roteiro de vídeo em dois formatos: técnico (8–15 min) e LinkedIn (3–5 min);
- capturas reais de traces, logs e dashboards, obtidas no ambiente de nuvem (**Fase 6: produzidas**, em [docs/testing/evidence/img/](docs/testing/evidence/img/), com o [roteiro de demonstração da observabilidade](docs/operations/observability-demo-script.md)).

Acompanhamento no [checklist, seção 13](docs/PROJECT_CHECKLIST.md#13-preparação-da-documentação-e-do-vídeo).

## 32. Documentação do projeto

| Documento | Conteúdo |
|---|---|
| [Checklist mestre](docs/PROJECT_CHECKLIST.md) | Estado real de cada fase, pendências, quality gates, PRs e próximos passos |
| [Diagramas de arquitetura](docs/architecture/diagrams.md) | C4 de contexto e de containers, arquitetura interna e sequências |
| [Máquinas de estado](docs/architecture/state-machines.md) | Order, StockReservation, Payment, Outbox e Inbox |
| [Blueprint de System Design](docs/architecture/phase-0-blueprint.md) | Requisitos, domínio, consistência, dados, APIs, riscos e revisões |
| [Catálogo de eventos](docs/events/event-catalog.md) | Envelope, os sete eventos, consumer groups, DLTs e evolução de contrato |
| [ADRs](docs/adr/README.md) | Decisões arquiteturais 001 a 017 |
| [Evidências da Fase 1](docs/testing/evidence/phase-1.md) | Build, testes, Compose, smoke, recuperação e memória medida |
| [Evidências da Fase 2](docs/testing/evidence/phase-2.md) | Testes do Orders e do outbox, smoke, exemplos reais (HTTP, MySQL, Kafka), defeitos corrigidos |
| [Orders Service — arquitetura implementada](docs/architecture/orders-service.md) | Camadas, sequência HTTP → MySQL → Kafka, estados do outbox, mapa de classes para o vídeo |
| [Inventory Service — arquitetura implementada](docs/architecture/inventory-service.md) | Reserva, confirmação e compensação (sequências), locks, Inbox, DLT, garantias com testes, mapa de classes |
| [Evidências da Fase 3](docs/testing/evidence/phase-3.md) | Concorrência real, Inbox, Outbox, DLT, smoke 48/48, exemplos reais, revisão independente |
| [Contratos de eventos](contracts/README.md) | JSON Schemas versionados e testes de contrato |
| [Cenários E2E](docs/testing/E2E_SCENARIOS.md) | Registro dos 20 cenários de ponta a ponta |
| [Estratégia de testes](docs/testing/test-strategy.md) | Pirâmide de testes, injeção de falhas e evidências |
| [Runbook da Fase 1](docs/operations/phase-1-runbook.md) | Execução, topologia do Kafka, bancos e troubleshooting |
| [Proteção de `main`](docs/operations/main-protection.md) | Ruleset com os 4 checks obrigatórios, pronto para importar, e o procedimento |
| [Auditoria geral (2026-12-15)](docs/testing/evidence/audit-2026-12-15.md) | `main` × *System Design*: Git, CI, tecnologias, cenários E2E, defeitos corrigidos e o que falta |
| [Runbook de confiabilidade](docs/operations/dlt-runbook.md) | Política de retry, as 8 DLTs, replay auditado, `PARKED`, sinais da reconciliação e retenção |
| [Evidências da Fase 5](docs/testing/evidence/phase-5.md) | Falha prolongada → DLT → replay, Kafka e banco fora, crash, reconciliação, revisão independente |
| [Observabilidade — guia de operação](docs/operations/observability.md) | Pipelines, propagação pelo outbox, catálogo de métricas, cardinalidade, dashboards, alertas e como investigar um pedido |
| [Roteiro de demonstração da observabilidade](docs/operations/observability-demo-script.md) | Sequência de telas para a apresentação: Jaeger, Loki, Grafana, falhas visíveis |
| [Evidências da Fase 6](docs/testing/evidence/phase-6.md) | Traces reais dos fluxos, logs no Loki, métricas, dashboards, testes e defeitos corrigidos |
| [Infraestrutura e capacidade](docs/operations/infrastructure-and-capacity.md) | Perfis Docker, consumo de memória, CI e scripts |
| [Fontes consultadas](docs/references.md) | Registro factual das fontes usadas no desenho |

---

## Referência de estudo

Este projeto foi desenvolvido como um estudo de caso prático de arquitetura de sistemas distribuídos, utilizando conceitos abordados no livro **System Design Workbook**, de **Matheus Fidelis**.

O objetivo é explorar os desafios de consistência eventual, transações distribuídas, comunicação orientada a eventos, resiliência e observabilidade, aplicando esses conceitos em uma implementação própria com Java 21, Spring Boot e Apache Kafka.
