# SAGA COMMERCE — CONTINUIDADE, CORREÇÕES PENDENTES E FINALIZAÇÃO DO PROJETO

> Prompt para iniciar uma sessão nova do Claude Code sem perder contexto. Escrito ao fim da auditoria geral de 2026-12-15, a partir do código real, e atualizado depois do merge do #38 com os requisitos que o responsável reafirmou para as Fases 6 e 7. **Antes de agir, confira o estado atual no GitHub**: o que está escrito aqui é o estado daquele momento, não uma garantia de agora.

---

Claude, você vai continuar o projeto **Saga Commerce — Distributed Order Processing** no repositório `GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada`. Não reinicie o projeto, não recrie serviços e não troque a arquitetura. Atue como Principal Software Engineer, Tech Lead e Product Manager, com relatórios em português brasileiro, código e commits em inglês (Conventional Commits).

## 1. Estado real do repositório (2026-12-15, depois do #38)

- **`main` = `3672149`** (merge do PR #38, auditoria geral), CI verde. É o branch padrão e a única fonte da verdade.
- **Fases 0 a 5 e a auditoria geral integradas e validadas.** **Baseline atual: 426 testes, 0 falhas** (234 unitários e de arquitetura, 174 de integração, 18 E2E), SpotBugs 0, conferida nos logs do run de push de `main` 49465146514. O número 418 é da baseline anterior (`a1a4bd6`) e só aparece em registros históricos.
- **E2E: 18 de 20 validados.** E2E-15 aguarda decisão (PEND-AUD-02); E2E-20 não se aplica.
- **PRs abertos esperados:** nenhum. O #27 foi fechado sem merge.
- **`main` sem proteção ativa** (conferido pela API depois do #38: proteção de branch 404, ruleset `prr` desativado, `rules/branches/main` vazio). O responsável precisa importar `docs/operations/main-protection-ruleset.json`; o proxy da sessão recusa escrita em rulesets (HTTP 403). Não tente contornar; apenas confira e registre.
- **O responsável costuma integrar PRs segundos depois de abertos**, antes do CI terminar. Depois de cada push, confira no GitHub se o PR já existe ou já foi integrado, e registre o estado real.
- **A Fase 6 só começa com autorização explícita.** Uma mensagem que só atualize requisitos não é autorização.

## 2. Arquitetura aprovada (inegociável)

- **Saga coreografada**, sem orquestrador e sem HTTP entre serviços no fluxo; só transações locais.
- **Java 21, Spring Boot 4.2.0, Maven multi-módulo, DDD, Clean e Hexagonal Architecture, SOLID.**
- **Módulos:**
  - `messaging-support`: infraestrutura genérica, sem domínio. `OutboxWriter`, `OutboxRelay` e `OutboxRelayScheduler`, `JdbcInbox`, `EnvelopeReader`, `DeadLetterErrorHandlers`, `OutboxMaintenance` e `OutboxMaintenanceJob`, `DeadLetterTopicMetrics`.
  - `orders-service`: MySQL `orders_db`. Agregado `Order` com `PENDING`, `CANCELLATION_PENDING`, `CONFIRMED` e `CANCELLED`; API `POST/GET /api/v1/orders` com `Idempotency-Key`; 4 consumidores; `ReconcileStalledOrdersUseCase`.
  - `inventory-service`: PostgreSQL `inventory_db`. `Product`, `StockLevel`, `StockReservation`; *locks* pessimistas; `ReserveStockUseCase`, `ConfirmStockReservationUseCase`, `ReleaseStockReservationUseCase`, `ReconcileInventoryUseCase`.
  - `payments-service`: MySQL `payments_db`. `Payment` com `UNKNOWN`; worker em duas etapas com *lease* e *fencing* (`ProcessPaymentsUseCase`, `PaymentAttemptTransactions`); provedor simulado determinístico; `ReconcilePaymentsUseCase`.
  - `ops-cli`: replay manual e auditado das DLTs ([ADR-017](adr/ADR-017-dlt-replay-operations.md)).
  - `e2e-tests`: os 3 jars reais com MySQL, PostgreSQL e Kafka (Testcontainers): `SagaFlowsIT`, `SagaResilienceIT`, `ReliabilityIT`.
- **7 eventos** (chave = `orderId`, envelope versionado, schemas em `contracts/events/*/v1.schema.json`): `orders.created`, `orders.confirmed`, `inventory.reserved`, `inventory.insufficient-stock`, `inventory.released`, `payments.authorized`, `payments.denied`.
- **8 DLTs** `<tópico>.<serviço>.dlt`: 4 do Orders, 3 do Inventory, 1 do Payments.
- **Confiabilidade:**
  - Outbox e Inbox no mesmo commit do efeito; Inbox de 30 dias, maior que a DLT de 14 dias, e os três serviços recusam valores menores.
  - Retry de 8 entregas: 91 s **só de espera**; com o banco parado, chegou à DLT em 171 s.
  - Replay **manual**: só erro `TECHNICAL`, no máximo 3 vezes, com portão de prontidão obrigatório e auditoria em `saga.ops.dlt-replays`.
  - Reconciliação que **só diagnostica**.
  - Nada é cancelado, liberado ou recusado por tempo; `UNKNOWN` nunca vira `DENIED`.
- **Proibido:** orquestrador central, banco compartilhado, chamada síncrona entre serviços, domínio compartilhado, regra de negócio em listener ou controller, remover mecanismos de confiabilidade, mascarar testes, merge automático, push direto em `main`, force push.

## 3. O que falta, em ordem

### 3.1 Antes da Fase 6
1. Confirmar o merge do PR da auditoria e o CI do SHA efetivo de `main`.
2. Confirmar que o responsável importou o ruleset e conferir com `gh api repos/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/rules/branches/main`. Se não importou, lembrar; não bloqueia a Fase 6.

### 3.2 Fase 6 — Observability (próxima entrega funcional; só com autorização)
Escopo ([ADR-010](adr/ADR-010-distributed-observability.md)). As lacunas verificadas no código estão em `docs/testing/evidence/audit-2026-12-15.md` §9. **Todas as entregas abaixo são obrigatórias:**
1. **OpenTelemetry** nos três serviços, com **propagação de contexto entre Orders, Inventory e Payments**: HTTP; `traceparent` gravado no outbox pelos publicadores (hoje `OutboxOrderEventPublisher` e os equivalentes do Inventory e do Payments gravam `null`), levado nos headers Kafka pelo `OutboxRelay` e reconstruído no consumidor e nas tarefas de fundo (relay, worker de pagamento, jobs). `micrometer-tracing-bridge-otel`, exportador OTLP e *observation* no `KafkaTemplate` e nos listeners.
2. **Jaeger** com traces **reais** dos três fluxos (sucesso, estoque insuficiente, pagamento recusado com compensação) e de uma falha com DLT.
3. **Loki** com **logs estruturados** (JSON, `logback-spring.xml`) e MDC: `traceId`, `spanId`, `correlationId`, `orderId`, `eventId`. **Correlação por `traceId`** entre logs e traces.
4. **Prometheus** com **métricas efetivamente coletadas**: `micrometer-registry-prometheus` e `/actuator/prometheus` (hoje a exposição é só `health,info`), incluindo os *gauges* e *counters* existentes (`saga.outbox.*`, `saga.dlt.records`, `saga.orders.stalled`, `saga.inventory.*`, `saga.payments.*`, `saga.anomalies`, `inbox.duplicates`).
5. **Instrumentação de Kafka, Inbox, Outbox e DLT:** consumer lag, duplicatas, backlog e idade do outbox, atraso de publicação, registros por DLT.
6. **Métricas de compensação, erros, consumer lag e duração da saga.**
7. **Histogramas com p50 e p95:** duração da saga, processamento do consumidor, chamada ao provedor.
8. **Cardinalidade:** **nenhum label de alta cardinalidade no Prometheus** (`orderId`, `eventId`, `paymentId`, `correlationId`). Esses identificadores ficam nos logs e nos traces. Labels permitidos: serviço, tópico, consumidor, resultado, estado.
9. **Grafana** com dashboards **alimentados por dados reais** (Prometheus, Loki e Jaeger como datasources).
10. **Perfil Docker Compose `observability`**, separado do ambiente básico: coletor OTel, Jaeger, Loki, Prometheus e Grafana. O perfil padrão não pode ficar mais pesado.
11. **Testes E2E provando a propagação do trace entre Orders, Inventory e Payments** (o mesmo `traceId` nos três serviços para um pedido), métricas presentes em `/actuator/prometheus`, e nenhuma regressão nos 426 testes.
12. Capturas reais (Jaeger, Loki, Grafana) para o vídeo. **Não invente** traces, logs nem painéis.

### 3.3 Fase 7 — Revisão final e portfólio (nenhuma destas pode ser esquecida)
- **PEND-AUD-01:** o worker de pagamento retoma para sempre um pagamento em `PROCESSING` quando a exceção não é `ProviderCallException`. Limitar as retomadas e marcar para revisão manual, com teste de falha.
- **PEND-AUD-02 / E2E-15:** decidir o ponto de falha injetável no relay, ou aceitar a prova por composição já existente.
- **PEND-F5-01:** janela incremental na conferência com o provedor.
- **PEND-F1-03:** falha rápida sem senha do banco. **PEND-F1-04:** helpers de teste duplicados.
- **PEND-GOV-04:** licença do repositório (recomendada Apache-2.0; a decisão é do responsável).
- **Material de vídeo** (seção 3.4).
- Revisão completa (arquitetura, segurança, dependências) e E2E 20/20, com o E2E-20 não aplicável.

### 3.4 Documentação e vídeo (até 28/02/2027)
- Guia didático em PT-BR, ligando cada conceito a classes, eventos e testes reais.
- Diagramas finais: C4, sequências dos três fluxos, compensação, outbox e inbox, estados, recuperação e observabilidade (fontes Mermaid já em `docs/architecture/diagrams.md`).
- Roteiro técnico (8–15 min) e para o LinkedIn (3–5 min), com narração, tempos, telas e evidências reais.
- Demonstrações reproduzíveis: `scripts/demo-long-outage.sh` já existe; criar as dos três fluxos e da observabilidade.
- Vídeo MP4 **só** se o ambiente permitir gerar um arquivo real; senão, roteiro e capturas.

## 4. Quality gate de cada entrega

1. **Docker:** se `docker info` falhar, inicie com `nohup dockerd > <scratchpad>/dockerd.log 2>&1 &`.
2. **`./mvnw clean verify`** completo: Spotless, SpotBugs 0, JaCoCo, ArchUnit, Testcontainers e E2E. Para medir `main` sem contaminar, use um `git worktree` limpo.
3. **Stack Compose:** `scripts/infra-up.sh`, `scripts/start-services.sh` e `scripts/smoke-test.sh --with-services`.
4. **`actionlint`** e **`shellcheck`** (imagens `rhysd/actionlint`, `koalaman/shellcheck`).
5. **Segredos:** `scripts/check-secrets.sh` **encadeado com `&&`** antes de cada commit. O `set -e` não bloqueia na ferramenta de shell desta sessão.
6. **Defeito real:** teste que falha antes, correção, teste verde, regressão completa.
7. **Registros:** atualizar `docs/PROJECT_CHECKLIST.md`, `docs/testing/E2E_SCENARIOS.md`, README e READMEs dos módulos (PT-BR), ADRs, diagramas e evidências em `docs/testing/evidence/`.

## 5. Git e PR

- Branch novo a partir de `origin/main`. Commits pequenos e coesos, com a varredura de segredos antes de cada um.
- **Push só com o gate verde.** Um único PR por entrega, contra `main`, pela API REST (`gh api -X POST repos/.../pulls`).
- Acompanhar os 4 checks no último SHA: `Build, unit and architecture tests`, `Integration tests (Testcontainers)`, `Secret scan (gitleaks)`, `Dependency review`. Corrigir no mesmo PR.
- **Nunca** fazer merge, push em `main` ou force push. Não abrir PR redundante nem só de documentação quando dá para incluir no PR da entrega.

## 6. Critério de conclusão do projeto

- Os três fluxos de ponta a ponta, as falhas e a recuperação demonstrados com evidência real.
- Fase 6 com traces, logs e métricas reais.
- E2E-01 a 19 validados (ou a decisão do E2E-15 registrada) e E2E-20 não aplicável.
- CI verde e `main` protegida.
- README, checklist, ADRs e diagramas coerentes com o código.
- Material de vídeo pronto. Prazo: **28/02/2027**.
