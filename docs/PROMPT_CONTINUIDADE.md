# SAGA COMMERCE — CONTINUIDADE, CORREÇÕES PENDENTES E FINALIZAÇÃO DO PROJETO

> Prompt para iniciar uma sessão nova do Claude Code sem perder contexto. Escrito ao fim da auditoria geral de 2026-12-15, a partir do código real. **Antes de agir, confira o estado atual no GitHub**: o que está escrito aqui é o estado daquele momento, não uma garantia de agora.

---

Claude, você vai continuar o projeto **Saga Commerce — Distributed Order Processing** no repositório `GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada`. Não reinicie o projeto, não recrie serviços e não troque a arquitetura. Atue como Principal Software Engineer, Tech Lead e Product Manager, com relatórios em português brasileiro, código e commits em inglês (Conventional Commits).

## 1. Estado real do repositório (2026-12-15)

- **`main` = `a1a4bd6`** (merge do PR #37, Fase 5), CI verde. É o branch padrão e a única fonte da verdade.
- **Fases 0 a 5 integradas e validadas.** Baseline auditada: 418 testes verdes (230 unitários e de arquitetura, 173 de integração, 15 E2E), SpotBugs 0, smoke 70/70.
- **PR da auditoria:** PR da auditoria, `claude/audit-consolidation` → `main`, branch `claude/audit-consolidation`. Traz:
  - correções D2, D3, D4 e D6, com testes vermelho → verde;
  - os E2E-06, 18 e 19;
  - o workflow separado de *Dependency review*;
  - a configuração de proteção de `main`;
  - README e checklist atualizados.
  - **Confira se foi integrado** antes de qualquer coisa; se ainda estiver aberto, não abra outro PR para o mesmo conteúdo.
- **Gate do branch da auditoria:** `./mvnw clean verify` no branch da auditoria: **426 testes, 0 falhas** (234 unitários e de arquitetura + 174 de integração + 18 E2E), SpotBugs 0, Spotless ok. O único arquivo alterado depois (`ReliabilityIT`, `0d2bf3a`) foi validado rodando de novo o módulo E2E inteiro: 18/18, BUILD SUCCESS às 04:05:57Z.
- **PRs abertos esperados:** nenhum além do da auditoria. O #27 foi fechado sem merge.
- **`main` sem proteção** até o responsável importar `docs/operations/main-protection-ruleset.json` (o proxy da sessão recusa escrita em rulesets, HTTP 403). Não tente contornar.
- **O responsável costuma integrar PRs segundos depois de abertos**, antes do CI terminar. Depois de cada push, confira no GitHub se o PR já existe ou já foi integrado, e registre o estado real.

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

### 3.2 Fase 6 — Observability (próxima entrega funcional, obrigatória)
Escopo ([ADR-010](adr/ADR-010-distributed-observability.md)). As lacunas, verificadas no código, estão em `docs/testing/evidence/audit-2026-12-15.md` §9:
1. `micrometer-registry-prometheus` e `/actuator/prometheus` nos três serviços (hoje a exposição é só `health,info`).
2. Tracing: `micrometer-tracing-bridge-otel` e exportador OTLP; *observation* no `KafkaTemplate` e nos listeners.
3. Contexto de trace pelo outbox: os publicadores (`OutboxOrderEventPublisher` e os equivalentes no Inventory e no Payments) gravam `traceparent = null` hoje. Gravar o contexto da transação e reconstruí-lo no consumidor e nas tarefas de fundo (relay, worker de pagamento, jobs).
4. Logs estruturados (JSON) com MDC: `traceId`, `spanId`, `correlationId`, `orderId`, `eventId`. Hoje não há `logback-spring.xml` nem MDC.
5. *Timers* e histogramas: processamento do consumidor, chamada ao provedor, atraso do outbox, consumer lag e **duração da saga p50/p95**. *Gauges* e *counters* já existem: `saga.outbox.*`, `saga.dlt.records`, `saga.orders.stalled`, `saga.inventory.*`, `saga.payments.*`, `saga.anomalies`, `inbox.duplicates`.
6. Compose com perfil `observability`: coletor OTel, Jaeger, Loki, Prometheus e Grafana, sem pesar o perfil padrão.
7. Painéis com **dados reais**: os três fluxos, compensação, backlog do outbox e da DLT, `UNKNOWN`, pedidos parados e reconciliação. Alertas básicos.
8. Testes: o trace atravessa Orders → Kafka → Inventory → Kafka → Payments; as métricas aparecem em `/actuator/prometheus`; o E2E não regride.
9. Capturas reais (traces no Jaeger, logs no Loki, painéis no Grafana) para o vídeo. **Não invente** traces nem painéis.

### 3.3 Fase 7 — Revisão final e portfólio
- **PEND-AUD-01:** o worker de pagamento retoma para sempre um pagamento em `PROCESSING` quando a exceção não é `ProviderCallException`. Limitar as retomadas e marcar para revisão manual, com teste de falha.
- **PEND-AUD-02:** decidir o ponto de falha injetável do E2E-15, ou aceitar a prova por composição.
- **PEND-F5-01:** janela incremental na conferência com o provedor.
- **PEND-F1-03:** falha rápida sem senha do banco. **PEND-F1-04:** helpers de teste duplicados.
- **PEND-GOV-04:** licença (recomendada Apache-2.0; a decisão é do responsável).
- Revisão completa (arquitetura, segurança, dependências) e E2E 20/20 com E2E-20 não aplicável.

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
