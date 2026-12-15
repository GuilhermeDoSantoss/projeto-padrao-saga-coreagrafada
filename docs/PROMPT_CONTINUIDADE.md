# SAGA COMMERCE — CONTINUIDADE, CORREÇÕES PENDENTES E FINALIZAÇÃO DO PROJETO

> Prompt para iniciar uma sessão nova do Claude Code sem perder contexto. Escrito ao fim da auditoria geral de 2026-12-15 e atualizado ao fim da **Fase 6 (Observability)**, a partir do código real. **Antes de agir, confira o estado atual no GitHub**: o que está escrito aqui é o estado daquele momento, não uma garantia de agora.

---

Claude, você vai continuar o projeto **Saga Commerce — Distributed Order Processing** no repositório `GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada`. Não reinicie o projeto, não recrie serviços e não troque a arquitetura. Atue como Principal Software Engineer, Tech Lead e Product Manager, com relatórios em português brasileiro, código e commits em inglês (Conventional Commits).

## 1. Estado real do repositório (2026-12-15, fim da Fase 6)

- **`main` = `0bf5a4a`** (merge do #39), CI verde. É o branch padrão e a única fonte da verdade.
- **Fases 0 a 5 integradas e validadas em `main`.** Baseline de `main`: 426 testes (234 + 174 + 18 E2E).
- **Fase 6 (Observability) implementada e validada no Claude Code** no branch `claude/phase-6-observability`, com um PR aberto contra `main`. Gate: `./mvnw clean verify` com 487 testes, 0 falhas (278 + 186 + 23 E2E), SpotBugs 0; smoke de observabilidade 33/33; smoke funcional 70/70. Confira se o PR já foi integrado antes de qualquer coisa.
- **E2E: 18 de 20 cenários validados** (E2E-15 aguarda decisão, PEND-AUD-02; E2E-20 não se aplica) e **5 testes E2E de observabilidade** (`SagaObservabilityIT`).
- **Proteção de `main` ativa** (ruleset `main-protection`, id 29554232, 4 checks obrigatórios, `bypass_actors: []`, mais restritiva que a proposta). Não tente contorná-la; o proxy recusa escrita em rulesets.
- **O responsável costuma integrar PRs segundos depois de abertos**, antes do CI terminar. Depois de cada push, confira no GitHub se o PR já existe ou já foi integrado, e registre o estado real.
- **A Fase 7 só começa com autorização explícita.**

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

### 3.1 Fechamento da Fase 6
1. Confirmar o merge do PR da Fase 6, os 4 checks no último SHA (PEND-F6-01) e o CI de push de `main`.
2. Atualizar o checklist com o merge (seção 9.1, identificação, PEND-F6-01).

### 3.2 O que a Fase 6 entregou (não refazer; conferir)
- `messaging-support`: `MessageTracing`/`MicrometerMessageTracing`/`W3cTraceContext` (contexto gravado no outbox e publicado num span filho), `OutboxRelayMetrics`, `ConsumerLagMetrics`, `KafkaMessageContextInterceptor` (MDC), `SagaStepObserver` (`saga.step`, `saga.reconciliation`), `ObservabilityAutoConfiguration`.
- Orders: `order.create` e `saga.duration{outcome}` (timestamps duráveis); Inventory: `stock.reserve/confirm/release`; Payments: `payments.traceparent` (migration 0007), porta `PaymentTracing`, `ObservedPaymentProvider`.
- Compose `observability`: Collector 0.167.0, **Jaeger 2.20.0** (fixado: a 2.21+ removeu a API usada pelo Grafana), Loki 3.7.11, Prometheus v3.17.0, Grafana 13.4.0 (512 MiB; 256 era morto por OOM). 4 dashboards gerados por `generate_dashboards.py`, 14 alertas.
- Validação: `scripts/observability-smoke.sh` (pipeline real), `SagaObservabilityIT`, capturas em `docs/testing/evidence/img/phase-6-*`. Guia: `docs/operations/observability.md`. Evidências e defeitos F6-D01–D08: `docs/testing/evidence/phase-6.md`.
- Pendências abertas pela fase: PEND-F6-02 (`traceId` no Problem Details), PEND-F6-03 (porta de gerência), PEND-F6-04 (SLOs no lugar dos limiares *DEMO*), PEND-F6-05/06 (Jaeger persistente, *tail sampling*, voltar ao Jaeger mais novo), PEND-F6-07 (timing do portão de prontidão sob carga).

### 3.3 Fase 7 — Revisão final e portfólio (nenhuma destas pode ser esquecida)
- **PEND-AUD-01:** o worker de pagamento retoma para sempre um pagamento em `PROCESSING` quando a exceção não é `ProviderCallException`. Limitar as retomadas e marcar para revisão manual, com teste de falha.
- **PEND-AUD-02 / E2E-15:** decidir o ponto de falha injetável no relay, ou aceitar a prova por composição já existente.
- **PEND-F5-01:** janela incremental na conferência com o provedor.
- **PEND-F1-03:** falha rápida sem senha do banco. **PEND-F1-04:** helpers de teste duplicados.
- **PEND-GOV-04:** licença do repositório (recomendada Apache-2.0; a decisão é do responsável).
- **Material de vídeo** (seção 3.4).
- **PEND-F6-02 e PEND-F6-04** (seção 3.2).
- Revisão completa (arquitetura, segurança, dependências, performance com baseline medida) e E2E 20/20, com o E2E-20 não aplicável.

### 3.4 Documentação e vídeo (até 28/02/2027)
- Guia didático em PT-BR, ligando cada conceito a classes, eventos e testes reais.
- Diagramas finais: C4, sequências dos três fluxos, compensação, outbox e inbox, estados, recuperação e observabilidade (fontes Mermaid já em `docs/architecture/diagrams.md`).
- Roteiro técnico (8–15 min) e para o LinkedIn (3–5 min), com narração, tempos, telas e evidências reais.
- Demonstrações reproduzíveis: `scripts/demo-long-outage.sh` e `scripts/observability-smoke.sh` já existem; roteiro da observabilidade em `docs/operations/observability-demo-script.md`.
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
