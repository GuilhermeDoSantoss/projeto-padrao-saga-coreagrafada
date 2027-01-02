<p align="center">
  <img src="docs/assets/banner.svg" alt="Saga Commerce — Distributed Order Processing. Três microsserviços (Orders, Inventory e Payments), cada um com o próprio banco, trocando eventos pelo Apache Kafka, sem orquestrador central." width="100%">
</p>

<p align="center">
  <a href="https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/workflows/ci.yml"><img src="https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/workflows/ci.yml/badge.svg?branch=main" alt="CI"></a>
  <img src="https://img.shields.io/badge/Java-21-0B1220?logo=openjdk&logoColor=white" alt="Java 21">
  <img src="https://img.shields.io/badge/Spring%20Boot-4.2-0B1220?logo=springboot&logoColor=6DB33F" alt="Spring Boot 4.2">
  <img src="https://img.shields.io/badge/Apache%20Kafka-4.3%20KRaft-0B1220?logo=apachekafka&logoColor=white" alt="Apache Kafka 4.3">
</p>

<p align="center">
  <a href="#arquitetura">Arquitetura</a> ·
  <a href="#os-três-desfechos-da-saga">Fluxos</a> ·
  <a href="#engenharia-de-confiabilidade">Confiabilidade</a> ·
  <a href="#observabilidade">Observabilidade</a> ·
  <a href="#testes-e-evidências">Testes</a> ·
  <a href="#como-executar">Executar</a> ·
  <a href="#roadmap-de-capacidades">Roadmap</a> ·
  <a href="#documentação-aprofundada">Documentação</a>
</p>

## Em 30 segundos

**Saga Commerce** processa pedidos de e-commerce em três microsserviços independentes: **Orders**, **Inventory** e **Payments**. Um pedido só é confirmado com estoque reservado e pagamento autorizado. Como cada serviço tem o próprio banco, **não existe transação global**; a consistência vem de uma **Saga coreografada**.

- **Colaboração por eventos:** cada serviço reage a um fato publicado no **Apache Kafka**, faz a própria transação local e publica um novo fato. Não há orquestrador central nem chamada HTTP entre os serviços.
- **Consistência:** o evento é gravado na mesma transação do estado (**Transactional Outbox**), e cada mensagem é processada uma única vez no efeito (**Transactional Inbox**), mesmo com entrega *at-least-once*.
- **Falhas:** um pagamento recusado devolve o estoque (**compensação**); uma resposta perdida do provedor vira `UNKNOWN` e é reconciliada, nunca recusada por tempo; uma falha longa estaciona a mensagem numa **DLT**, recuperada por **replay auditado**.
- **Visibilidade:** um único trace atravessa os três serviços e o Kafka (**OpenTelemetry → Jaeger**), com logs no **Loki**, métricas no **Prometheus** e dashboards no **Grafana**.

> É uma demonstração de engenharia, executada localmente com Docker. Pagamentos são simulados (nenhum dinheiro real) e a API não tem autenticação: não é uma implantação de produção. Veja [Segurança e limites](#segurança-e-limites).

## Para quem está avaliando

| Se você é… | Comece por |
|---|---|
| **Recrutador** ou gestor | [Em 30 segundos](#em-30-segundos), [arquitetura](#arquitetura), [os três desfechos](#os-três-desfechos-da-saga) e [testes e evidências](#testes-e-evidências) |
| **Engenheiro backend** | [Como executar](#como-executar), [contratos de eventos](contracts/README.md), [máquinas de estado](docs/architecture/state-machines.md) e o código de [`orders-service`](orders-service/README.md) |
| **Tech Lead** ou arquiteto | [17 ADRs](docs/adr/README.md), [blueprint de System Design](docs/architecture/phase-0-blueprint.md), [confiabilidade](#engenharia-de-confiabilidade), [revisões de segurança e arquitetura](docs/testing/evidence/final-review-pr2.md) e [baseline de performance](docs/testing/evidence/performance-baseline.md) |

## Tecnologias

| Função | Tecnologias (versões em uso) |
|---|---|
| Linguagem e framework | Java 21 · Spring Boot 4.2.1 (Spring Framework 7.1) · Maven 3.10.3 multi-módulo |
| Mensageria | Apache Kafka 4.3.2 em modo KRaft · Spring Kafka 4.2 |
| Persistência | MySQL 8.4.13 (Orders e Payments) · PostgreSQL 18.7 (Inventory) · Spring Data JPA e Spring JDBC · HikariCP · Liquibase 5.0.5 |
| API | REST · OpenAPI (springdoc) · Problem Details (RFC 9457) · Bean Validation |
| Contratos | JSON Schema 2020-12 para os 7 eventos, validados nos dois lados |
| Testes | JUnit 6 · Mockito · Testcontainers (MySQL, PostgreSQL e Kafka reais) · ArchUnit · Awaitility |
| Qualidade e segurança | SpotBugs · Spotless · JaCoCo · Maven Enforcer · gitleaks · scanner OSV · Dependency review |
| Observabilidade | Micrometer + OpenTelemetry (OTLP) · OpenTelemetry Collector 0.167 · Jaeger 2.20 · Loki 3.7 · Prometheus 3.17 · Grafana 13.4 |
| Infraestrutura e CI | Docker Compose (perfis `core`, `observability` e `tools`) · GitHub Actions com 4 checks obrigatórios |
| Benchmark | k6 2.4 (taxa constante) |

## Arquitetura

<p align="center">
  <img src="docs/assets/architecture.svg" alt="Diagrama de arquitetura. O cliente HTTP chama a API do Orders (pedidos) e a do Inventory (produtos). Orders usa MySQL orders_db, Inventory usa PostgreSQL inventory_db e Payments usa MySQL payments_db. Cada serviço publica eventos no Kafka pelo outbox e consome pela Inbox. Falhas definitivas vão para 8 DLTs, recuperadas pelo ops-cli. Os serviços exportam traces e logs para o OpenTelemetry Collector, que envia ao Jaeger e ao Loki; o Prometheus coleta métricas nas portas de gerenciamento; o Grafana consulta os três." width="100%">
</p>

- **Um banco por serviço.** Nenhum serviço lê o banco de outro. No Docker Compose local, `orders_db` e `payments_db` ficam na mesma instância MySQL, com usuários isolados e privilégios explícitos.
- **Somente eventos entre serviços.** Sete tópicos com chave `orderId`, o que garante a ordem por pedido dentro de cada tópico.
- **Duas portas por serviço.** A API (8081, 8082, 8083) escuta só em `127.0.0.1`; o Actuator (health, info e métricas) fica numa porta de gerenciamento separada (9081, 9082, 9083).
- **Arquitetura interna hexagonal** igual nos três serviços: `domain` em Java puro, `application` com casos de uso e portas, `infrastructure` com os adaptadores. As regras de dependência são testadas com ArchUnit.

| Serviço | É dono de | Publica | Consome |
|---|---|---|---|
| [`orders-service`](orders-service/README.md) | Pedido, estado da saga visto pelo cliente, idempotência HTTP | `orders.created`, `orders.confirmed` | `inventory.insufficient-stock`, `inventory.released`, `payments.authorized`, `payments.denied` |
| [`inventory-service`](inventory-service/README.md) | Catálogo, preço, saldos e reservas | `inventory.reserved`, `inventory.insufficient-stock`, `inventory.released` | `orders.created`, `orders.confirmed`, `payments.denied` |
| [`payments-service`](payments-service/README.md) | Pagamento via provedor simulado e reconciliação | `payments.authorized`, `payments.denied` | `inventory.reserved` |
| [`messaging-support`](messaging-support/README.md) | Infraestrutura sem domínio: outbox, inbox, envelope, DLT, telemetria | — | — |
| [`ops-cli`](ops-cli/README.md) | Operação das DLTs: inventário, inspeção e replay auditado | — | — |

Fontes Mermaid editáveis deste e dos outros diagramas: [docs/architecture/diagrams.md](docs/architecture/diagrams.md).

### Por que coreografia (e quando orquestrar)

| | Coreografia (este projeto) | Orquestração |
|---|---|---|
| Quem decide o próximo passo | Cada serviço, ao reagir a um fato | Um orquestrador central envia comandos |
| Acoplamento | Só aos contratos de evento | Ao orquestrador, que conhece o fluxo inteiro |
| Visibilidade do fluxo | Distribuída: exige tracing e reconciliação | Explícita num lugar só |
| Mudar o fluxo | Muda contratos em vários serviços | Muda o orquestrador |
| Indicada quando | Poucos passos, fluxo linear e estável | Muitos passos, ramificações, fluxo que muda com frequência |

Aqui o fluxo tem três participantes e é linear, por isso a coreografia ([ADR-001](docs/adr/ADR-001-choreographed-saga.md)). Ela elimina o orquestrador como ponto de falha, mas não elimina o Kafka e os bancos, e cobra seu preço em observabilidade, compensações e reconciliação, tratados abaixo.

## Os três desfechos da Saga

A autorização do pagamento é a **transação pivô**: antes dela, tudo é compensável; depois dela, o pedido só avança. O cliente recebe `201 Created` quando o pedido é **gravado**, não quando a saga termina, e acompanha o estado pelo `GET /api/v1/orders/{orderId}`.

| Desfecho | Pedido | Reserva | Pagamento | Teste de ponta a ponta |
|---|---|---|---|---|
| **A. Aprovado** | `PENDING` → `CONFIRMED` | `RESERVED` → `CONFIRMED` | `AUTHORIZED` | `SagaFlowsIT` (E2E-01) |
| **B. Sem estoque** | `PENDING` → `CANCELLED` | `REJECTED` | nenhum | `SagaFlowsIT` (E2E-02) |
| **C. Pagamento recusado** | `PENDING` → `CANCELLATION_PENDING` → `CANCELLED` | `RESERVED` → `RELEASED` | `DENIED` | `SagaFlowsIT` (E2E-03) |

### A. Pedido aprovado

```mermaid
sequenceDiagram
    autonumber
    actor C as Cliente
    participant O as Orders (MySQL)
    participant K as Kafka
    participant I as Inventory (PostgreSQL)
    participant P as Payments (MySQL)
    C->>O: POST /api/v1/orders + Idempotency-Key
    Note over O: uma transação: chave + pedido PENDING + outbox
    O-->>C: 201 Created (PENDING)
    O->>K: relay publica orders.created
    K->>I: orders.created
    Note over I: Inbox + lock da linha de estoque<br/>reserva RESERVED + outbox
    I->>K: inventory.reserved (valor da reserva)
    K->>P: inventory.reserved
    Note over P: Inbox + pagamento PENDING<br/>worker chama o provedor fora da transação
    P->>K: payments.authorized
    K->>O: payments.authorized
    Note over O: pedido CONFIRMED + outbox
    O->>K: orders.confirmed
    K->>I: orders.confirmed
    Note over I: reserva CONFIRMED (reservado → vendido)
```

### B. Estoque insuficiente

```mermaid
sequenceDiagram
    autonumber
    actor C as Cliente
    participant O as Orders
    participant K as Kafka
    participant I as Inventory
    C->>O: POST /api/v1/orders
    O-->>C: 201 Created (PENDING)
    O->>K: orders.created
    K->>I: orders.created
    Note over I: decisão REJECTED gravada (UNIQUE order_id)<br/>saldos não mudam
    I->>K: inventory.insufficient-stock
    K->>O: inventory.insufficient-stock
    Note over O: CANCELLED (INSUFFICIENT_STOCK)<br/>nenhum pagamento é criado
```

A decisão de rejeição fica gravada: um reprocessamento posterior do mesmo `orders.created` não consegue reservar estoque para um pedido já cancelado.

### C. Pagamento recusado e compensação

```mermaid
sequenceDiagram
    autonumber
    participant O as Orders
    participant K as Kafka
    participant I as Inventory
    participant P as Payments
    Note over O,P: pedido PENDING, reserva RESERVED
    Note over P: provedor recusa: pagamento DENIED + outbox
    P->>K: payments.denied
    par consumidor do Inventory
        K->>I: payments.denied
        Note over I: RESERVED → RELEASED<br/>estoque devolvido uma única vez
        I->>K: inventory.released
    and consumidor do Orders
        K->>O: payments.denied
        Note over O: PENDING → CANCELLATION_PENDING
    end
    K->>O: inventory.released
    Note over O: CANCELLED (PAYMENT_DENIED)
```

- O pedido só vira `CANCELLED` com a **evidência da compensação** (`inventory.released`). Se ela chegar antes de `payments.denied`, o pedido vai direto para `CANCELLED` e o `payments.denied` atrasado não tem efeito.
- Uma recusa sempre vem do provedor. Um *timeout* nunca é tratado como recusa (ver [confiabilidade](#engenharia-de-confiabilidade)).
- Máquinas de estado completas, com as transições proibidas: [state-machines.md](docs/architecture/state-machines.md).

## Engenharia de confiabilidade

```mermaid
flowchart LR
    subgraph produtor["Serviço produtor"]
        TX["Transação local<br/>estado + outbox_events"] --> RELAY["Relay do outbox<br/>claim com lease e fencing"]
    end
    RELAY -- "publica: at-least-once" --> K[("Kafka")]
    K --> L["Consumidor"]
    subgraph consumidor["Serviço consumidor"]
        L --> IN{"eventId já<br/>na Inbox?"}
        IN -- "sim" --> DUP["Descarta, sem efeito"]
        IN -- "não" --> EF["Transação local<br/>Inbox + efeito + outbox"]
    end
    L -- "falha técnica" --> RT["Retry: 8 entregas<br/>~91 s de espera"]
    RT -- "persistiu" --> DLT[("DLT")]
    L -- "contrato ou semântica" --> DLT
    DLT --> OPS["ops-cli<br/>replay manual e auditado"]
    OPS -- "mesmo eventId" --> K
```

| Mecanismo | O que garante | Onde |
|---|---|---|
| **Transactional Outbox** | O evento nunca se perde entre o commit e o broker: é gravado na mesma transação do estado e publicado depois, por um *relay* | [ADR-005](docs/adr/ADR-005-transactional-outbox-polling.md) |
| ***Lease* e *fencing*** | Dois *relays* (ou dois workers de pagamento) nunca finalizam a mesma linha: o *claim* tem prazo, e a gravação final confere o dono | `OutboxRelay`, `PaymentAttemptTransactions` |
| **Transactional Inbox** | Uma mensagem repetida não repete o efeito: o `eventId` é a primeira gravação da transação do consumidor | [ADR-006](docs/adr/ADR-006-transactional-inbox-idempotency.md) |
| **Idempotência HTTP** | Repetir o `POST` com a mesma `Idempotency-Key` devolve o mesmo pedido; a mesma chave com outro corpo responde 409 | `orders-service` |
| **Concorrência no estoque** | Sem *overselling*: `SELECT … FOR UPDATE` na linha do produto e `UNIQUE(order_id)` na reserva | [ADR-007](docs/adr/ADR-007-inventory-concurrency-control.md) |
| **`UNKNOWN` no pagamento** | Uma resposta perdida do provedor não vira recusa: o pagamento é consultado de novo com a **mesma chave**, sem segunda cobrança | [ADR-009](docs/adr/ADR-009-simulated-payment-provider.md) |
| **Retry, DLT e replay** | Falha técnica: 8 entregas com *backoff* (1 s → 30 s). Erro de contrato ou de semântica: direto para a DLT | [ADR-014](docs/adr/ADR-014-timeouts-retries-reconciliation.md), [ADR-017](docs/adr/ADR-017-dlt-replay-operations.md) |
| **Reconciliação local** | Pedidos parados, reservas antigas, invariantes de saldo e divergências com o provedor são **diagnosticados**; nada é cancelado ou liberado por tempo | [runbook](docs/operations/dlt-runbook.md#5-sinais-da-reconciliação-local-o-que-olhar) |

**O que acontece numa falha prolongada.** Se o banco de um consumidor fica fora do ar, a mensagem é retentada 8 vezes. Os intervalos somam **cerca de 91 s de espera**, e o tempo real até a DLT é maior, porque cada tentativa também espera o *timeout* do banco (nas execuções da demonstração, o evento chegou à DLT entre 130 s e 171 s). Quando o banco volta, **a mensagem estacionada não é reprocessada sozinha**: um operador confirma a causa e faz o replay com o `ops-cli`, que exige motivo, checa a prontidão do serviço, registra a auditoria e reenvia o mesmo `eventId`. Se o efeito já existir, a Inbox descarta a cópia. Demonstração reproduzível: `scripts/demo-long-outage.sh`.

## Observabilidade

```mermaid
flowchart LR
    subgraph svc["Orders · Inventory · Payments"]
        A["HTTP, consumidores Kafka,<br/>relay do outbox, worker"] --> OBS["Micrometer Observation"]
        OBS --> TR["Tracing OTel<br/>W3C traceparent"]
        OBS --> MET["/actuator/prometheus<br/>porta de gerenciamento"]
        TR --> LOG["Logs JSON + MDC<br/>traceId · orderId · eventId"]
    end
    TR -. "OTLP/HTTP" .-> COL["OpenTelemetry Collector"]
    LOG -. "OTLP/HTTP" .-> COL
    COL -. "traces" .-> JAE["Jaeger"]
    COL -. "logs" .-> LOKI["Loki"]
    PROM["Prometheus<br/>38 regras"] -. "scrape" .-> MET
    GRAF["Grafana<br/>4 dashboards"] --> PROM
    GRAF --> LOKI
    GRAF --> JAE
```

- **Traces** mostram o percurso de um pedido. O contexto viaja **com o fato**: o `traceparent` é gravado na linha do outbox (e na do pagamento), o *relay* publica num *span* filho dele e o consumidor continua o trace pelo cabeçalho Kafka. Por isso um *relay* em outra thread, outra instância ou um reinício não quebram o trace.
- **Logs** identificam eventos, decisões e erros. Cada linha tem `traceId`, `spanId`, `orderId`, `eventId` e `topic`; no Loki, o `trace_id` de um trace do Jaeger traz todos os logs daquele pedido.
- **Métricas** acompanham latência (p50/p95 por histograma), filas do outbox, *lag* dos consumidores, DLTs e pagamentos `UNKNOWN`, **sem nenhum identificador como *label***. SLIs, SLOs candidatos e alertas: [slos.md](docs/operations/slos.md).
- A telemetria nunca bloqueia o negócio: com o backend de traces parado, a saga termina normalmente (testado).

<table>
  <tr>
    <td width="50%"><img src="docs/assets/img/jaeger-trace-confirmed.png" alt="Jaeger: trace de um pedido confirmado com 20 spans em 3 serviços e 2,2 s de duração, do POST /api/v1/orders até a confirmação da reserva."></td>
    <td width="50%"><img src="docs/assets/img/loki-logs-by-trace.png" alt="Grafana Explore com o Loki: consulta pelo trace_id do pedido, mostrando os logs dos três serviços para o mesmo pedido."></td>
  </tr>
  <tr>
    <td><sub><b>Jaeger:</b> um pedido aprovado, um trace, 3 serviços e 20 spans (2,2 s).</sub></td>
    <td><sub><b>Loki:</b> os logs do mesmo pedido, encontrados pelo <code>trace_id</code>.</sub></td>
  </tr>
  <tr>
    <td><img src="docs/assets/img/grafana-saga-overview.png" alt="Grafana, dashboard Saga Overview: pedidos por desfecho, duração da saga p50 e p95, passos locais e pedidos parados."></td>
    <td><img src="docs/assets/img/grafana-kafka-outbox.png" alt="Grafana, dashboard Kafka e Messaging: linhas do outbox por estado, idade do evento mais antigo, publicações, lag por assinatura e registros consumidos e produzidos."></td>
  </tr>
  <tr>
    <td><sub><b>Grafana, Saga Overview:</b> desfechos, duração p50/p95 e passos.</sub></td>
    <td><sub><b>Grafana, Kafka &amp; Messaging:</b> outbox, atraso de publicação e <i>lag</i>.</sub></td>
  </tr>
</table>

<sub>Capturas reais da stack local (15/12/2026), recortadas e redimensionadas, sem alteração de valores. Originais e demais capturas em <a href="docs/testing/evidence/img/">docs/testing/evidence/img</a>.</sub>

## Testes e evidências

Cada número abaixo vem de uma execução registrada, com o commit testado.

| Verificação | Resultado | Onde |
|---|---|---|
| `./mvnw clean verify` (commit `59388bc`, 02/01/2027, num clone limpo) | **578 testes, 0 falhas**: 349 unitários e de arquitetura, 205 de integração (Testcontainers com MySQL, PostgreSQL e Kafka reais) e 24 E2E | [evidência](docs/testing/evidence/final-audit.md#11-criação-dos-tópicos-do-kafka-2027-01-02) |
| Cenários de ponta a ponta | **19 de 20 validados**; o 20º (Redis) não se aplica, porque Redis não faz parte da v1 | [E2E_SCENARIOS.md](docs/testing/E2E_SCENARIOS.md) |
| Smoke na stack Docker | Funcional **76/76** · observabilidade **36/36** | `scripts/smoke-test.sh`, `scripts/observability-smoke.sh` |
| Análise estática | SpotBugs sem achados, Spotless, ArchUnit; cobertura JaCoCo informativa (78 % a 95 % das linhas, conforme o módulo) | [`ci.yml`](.github/workflows/ci.yml) |
| Segurança | gitleaks no histórico, Dependency review, scanner OSV (0 avisos em 156 dependências Java de *runtime*, em 02/01/2027) | [revisão de segurança](docs/testing/evidence/final-review-pr2.md#2-segurança-revisor-a), [varredura](docs/testing/evidence/final-audit.md#92-check-dependency-vulnerabilitiessh-falhava-em-clone-limpo) |
| Regras de alerta | `promtool` (sintaxe e testes unitários), disparo e recuperação observados na stack real | [slos.md](docs/operations/slos.md#5-validação) |
| CI | 4 checks obrigatórios em `main`: build e testes de unidade, integração, gitleaks e Dependency review | [GitHub Actions](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/workflows/ci.yml) |

**Varredura das dependências Java** (opcional; pede rede, `curl` e `unzip`). Compara as bibliotecas resolvidas pelo Maven com a base pública do OSV, mesmo num clone recém-feito:

```bash
scripts/check-dependency-vulnerabilities.sh
```

| Código de saída | Significado |
|---|---|
| `0` | Nenhuma vulnerabilidade conhecida na data da varredura |
| `1` | Há vulnerabilidade conhecida; cada aviso é listado |
| `2` | A varredura não terminou e **nada se sabe**: não é ausência de vulnerabilidades |

Ela não examina as imagens Docker, que têm avisos próprios (ver [Segurança e limites](#segurança-e-limites)).

**Performance medida** (k6 a taxa constante, numa máquina de 4 vCPUs compartilhada com bancos, Kafka e observabilidade). São resultados **deste ambiente de benchmark**, não uma promessa de capacidade:

| Cenário | Saga p50 / p95 | HTTP p99 (servidor) |
|---|---|---|
| 5 a 20 pedidos/s, vazão sustentada de 19,9 pedidos/s | 1,45 s a 1,52 s / 2,06 s a 2,20 s | ≤ 36 ms |
| 20 pedidos/s no mesmo produto (lock disputado) | 1,49 s / 2,11 s | 17 ms |
| Kafka congelado por 30 s, 10 pedidos/s | 1,73 s / 28,9 s, sem nenhum pedido perdido | 15 ms |

A medição encontrou e corrigiu um gargalo real: o worker de pagamento limitava a saga a cerca de 10 pagamentos/s (p95 de 66 s a 20 pedidos/s). Método e números completos: [performance-baseline.md](docs/testing/evidence/performance-baseline.md). Os SLOs derivados são **candidatos**, ainda sem calibração com tráfego real.

## Como executar

**Pré-requisitos:** Java 21, Docker com Compose v2, bash (Linux, macOS ou WSL), e `curl` e `jq` para os exemplos. O Maven é baixado pelo `./mvnw`. Memória medida: cerca de 1,6 GiB só com o perfil `core` e os três serviços, 2,3 GiB com o `observability`, que é opcional. Isso é além do sistema, do Docker e da IDE: com 4 GB de RAM, use só o `core` (**não testado** nessa máquina).

**1. Variáveis de ambiente.** Gera um `.env` local (ignorado pelo git) com senhas aleatórias:

```bash
scripts/init-env.sh
```

**2. Infraestrutura.** MySQL, PostgreSQL e Kafka; acrescente `observability` para Jaeger, Loki, Prometheus e Grafana:

```bash
scripts/infra-up.sh core observability
```

**3. Build e serviços.** O perfil `demo` liga o Swagger e os cenários do provedor simulado; `observability` exporta traces e logs:

```bash
./mvnw -DskipTests package
```

```bash
SPRING_PROFILES_ACTIVE=demo,observability scripts/start-services.sh
```

**4. Testes.** Precisam do Docker (Testcontainers sobe os próprios bancos e o Kafka):

```bash
./mvnw clean verify
```

**5. Smoke tests** contra a stack em execução:

```bash
scripts/smoke-test.sh --with-services
```

```bash
scripts/observability-smoke.sh
```

**6. Portas.** Tudo escuta só na máquina local.

| O quê | Endereço |
|---|---|
| APIs Orders, Inventory e Payments | `http://localhost:8081`, `:8082`, `:8083` (Swagger em `/swagger-ui.html`, perfil `demo`) |
| Actuator (health, info, métricas) | portas 9081, 9082 e 9083. No Linux elas escutam no *gateway* da bridge do Docker, para o Prometheus alcançar: use `source scripts/lib.sh && curl -s "$(management_url orders-service /actuator/health)"` |
| Grafana | `http://localhost:3000` (usuário `admin`, senha `GRAFANA_ADMIN_PASSWORD` do `.env`) |
| Jaeger · Prometheus | `http://localhost:16686` · `http://localhost:9090` |

**7. Um pedido de ponta a ponta.** Crie um produto, peça e consulte o estado:

```bash
PRODUCT=$(curl -s -X POST http://localhost:8082/api/v1/products -H 'Content-Type: application/json' -d '{"name":"Teclado mecânico","unitPriceCents":12990,"initialQuantity":3}' | jq -r .productId)
```

```bash
ORDER=$(curl -s -X POST http://localhost:8081/api/v1/orders -H 'Content-Type: application/json' -H "Idempotency-Key: order-$RANDOM" -d "{\"customerId\":\"demo-customer-001\",\"productId\":\"$PRODUCT\",\"quantity\":1,\"paymentType\":\"PIX\"}" | jq -r .orderId)
```

```bash
sleep 3 && curl -s http://localhost:8081/api/v1/orders/$ORDER | jq .status
```

O pedido chega a `CONFIRMED`. Para ver os outros desfechos com o mesmo produto: `quantity` maior que o estoque leva a `CANCELLED` sem pagamento, e um `customerId` começando com `sim-decline-` faz o provedor simulado recusar e devolver o estoque. Reservas e pagamentos: `GET :8082/api/v1/stock-reservations?orderId=…` e `GET :8083/api/v1/payments?orderId=…`.

**8. Demonstrações.** Os três desfechos em sequência, conferindo pedido, reserva, pagamento e saldos de cada um:

```bash
scripts/demo-saga-flows.sh
```

Falha prolongada → DLT → replay auditado (congela o PostgreSQL por cerca de dois minutos):

```bash
scripts/demo-long-outage.sh
```

Roteiro guiado de telas no Jaeger, no Loki e no Grafana: [observability-demo-script.md](docs/operations/observability-demo-script.md). Roteiros de apresentação: [docs/presentation/roteiros-video.md](docs/presentation/roteiros-video.md).

**9. Encerrar.** Para os três serviços e os contêineres; `--volumes` também apaga os dados:

```bash
scripts/stop-services.sh && scripts/infra-down.sh --volumes
```

Topologia do Kafka, bancos e solução de problemas: [runbook de execução](docs/operations/phase-1-runbook.md).

## Roadmap de capacidades

<p align="center">
  <img src="docs/assets/roadmap.svg" alt="Roadmap de capacidades. Implementadas e validadas: arquitetura, processamento de pedidos, consistência distribuída, resiliência, observabilidade e qualidade de engenharia. Em aperfeiçoamento: apresentação, SLOs a calibrar com tráfego real, checagem uniforme de fato repetido e CVEs de imagens de terceiros. Planejados: licença do repositório, desativação de produto pela API, TTL de reserva, Jaeger persistente, métrica de atraso de consumo e gravação do vídeo." width="100%">
</p>

**Como o projeto foi construído:** desenvolvimento incremental orientado a microtarefas. Cada funcionalidade complexa foi dividida em entregas pequenas, cada uma com objetivo, critério de aceite verificável, testes automatizados, revisão técnica e evidência de execução, antes de entrar em `main` por pull request com os checks obrigatórios. O andamento detalhado, com pendências e decisões, está no [checklist do projeto](docs/PROJECT_CHECKLIST.md). Versão em imagem para compartilhar: [roadmap.png](docs/assets/roadmap.png).

## Segurança e limites

- **Sem autenticação na API.** É uma demonstração local; o caminho de endurecimento (OAuth2, TLS, ACLs no Kafka) está no [ADR-015](docs/adr/ADR-015-security-and-isolation.md). Não exponha a stack publicamente.
- **Superfície reduzida:** portas presas em `127.0.0.1`, Actuator separado da API, corpo das requisições limitado a 16 KB, um usuário de banco por serviço com privilégios explícitos, nenhum segredo versionado.
- **Riscos conhecidos:** as imagens Docker de terceiros têm CVEs em pacotes do sistema e em componentes embutidos nelas, já na versão mais recente de cada linha (risco aceito para a demo local; [contagem por imagem](docs/testing/evidence/final-audit.md#10-validação-de-main-74f335c-2027-01-02)). O Jaeger fica na linha 2.20, porque as mais novas quebram a busca de traces no Grafana. Além disso, o Kafka tem um único broker, sem alta disponibilidade; o Jaeger guarda só os 2.000 traces mais recentes, em memória.
- **Pagamentos simulados**, sem dados de cartão e sem dinheiro real.
- **Licença:** ainda não definida.

## Documentação aprofundada

| Tema | Documentos |
|---|---|
| Decisões e desenho | [ADRs 001–017](docs/adr/README.md) · [blueprint de System Design](docs/architecture/phase-0-blueprint.md) · [diagramas](docs/architecture/diagrams.md) · [máquinas de estado](docs/architecture/state-machines.md) |
| Serviços | READMEs de [Orders](orders-service/README.md), [Inventory](inventory-service/README.md), [Payments](payments-service/README.md) e [messaging-support](messaging-support/README.md) · registros da implementação de [Orders](docs/architecture/orders-service.md), [Inventory](docs/architecture/inventory-service.md) e [Payments](docs/architecture/payments-service.md) |
| Eventos | [catálogo de eventos](docs/events/event-catalog.md) · [contratos JSON Schema](contracts/README.md) |
| Operação | [runbook de execução](docs/operations/phase-1-runbook.md) · [runbook de DLT e reconciliação](docs/operations/dlt-runbook.md) · [observabilidade](docs/operations/observability.md) · [SLOs e alertas](docs/operations/slos.md) · [proteção de `main`](docs/operations/main-protection.md) |
| Qualidade | [estratégia de testes](docs/testing/test-strategy.md) · [cenários E2E](docs/testing/E2E_SCENARIOS.md) · [baseline de performance](docs/testing/evidence/performance-baseline.md) · [revisões finais](docs/testing/evidence/final-review-pr2.md) |
| Apresentação | [roteiros de vídeo e demonstração](docs/presentation/roteiros-video.md) · [roteiro de observabilidade](docs/operations/observability-demo-script.md) |
| Acompanhamento | [checklist do projeto](docs/PROJECT_CHECKLIST.md) · [fontes consultadas](docs/references.md) |

---

## Referência de estudo

Este projeto foi desenvolvido como um estudo de caso prático de arquitetura de sistemas distribuídos, utilizando conceitos abordados no livro **System Design Workbook**, de **Matheus Fidelis**.

O objetivo é explorar os desafios de consistência eventual, transações distribuídas, comunicação orientada a eventos, resiliência e observabilidade, aplicando esses conceitos em uma implementação própria com Java 21, Spring Boot e Apache Kafka.
