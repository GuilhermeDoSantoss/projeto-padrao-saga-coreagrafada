# SAGA COMMERCE — CONTINUIDADE, CORREÇÕES PENDENTES E FINALIZAÇÃO DO PROJETO

> Prompt para iniciar uma sessão nova do Claude Code sem perder contexto. Escrito ao fim da auditoria geral de 2026-12-15 e atualizado na **auditoria final** (2026-12-31, revalidada em 2027-01-02 sobre `main` `eda1fa7`), a partir do código real. **Antes de agir, confira o estado atual no GitHub**: o que está escrito aqui é o estado daquele momento, não uma garantia de agora.

---

Claude, você vai continuar o projeto **Saga Commerce — Distributed Order Processing** no repositório `GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada`. Não reinicie o projeto, não recrie serviços e não troque a arquitetura. Atue como Principal Software Engineer, Tech Lead e Product Manager, com relatórios em português brasileiro, código e commits em inglês (Conventional Commits).

## 1. Estado real do repositório (2027-01-02, auditoria final integrada)

- **`main` = `feb0700`** (sincronização do README, [#55](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/55), sobre a varredura de dependências, [#54](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/54), sobre a auditoria final, [#53](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/53), sobre a revisão final completa, [#41](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/41) a [#43](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/43), mais Spring Boot 4.2.1, `lz4-java` 1.16.0, `snappy-java` 1.1.10.13, Grafana 13.4.1, `maven-wrapper` 3.4.0 e springdoc 3.3.1 pelo Dependabot, [#46](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/46) a [#52](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/52), menos o [#45](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/45)). CI de push verde (run 53257280368). É o branch padrão e a única fonte da verdade.
- **Auditoria final** ([#53](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/53), integrada em 2027-01-02): duas instalações do zero, cinco revisões independentes, 21 defeitos corrigidos, 575 testes (346 + 205 + 24 E2E). Revalidada no commit `22252a8` depois de incorporar `main`, com mais 3 defeitos de scripts e de teste corrigidos (§8 da evidência), e validada de novo em `main` num clone limpo (§9). Defeitos, reproduções e resultados em `docs/testing/evidence/final-audit.md`.
- **Revisão final em três PRs sequenciais:**
  - **PR 1** (correções): integrada.
  - **PR 2** (segurança, arquitetura, dependências, performance e SLOs): integrada (#42). Gate `ba06cf6`: **550 testes, 0 falhas** (330 unitários e de arquitetura, 196 de integração, 24 E2E); SpotBugs 0; smoke 76/76 e 34/34. Evidências em `docs/testing/evidence/final-review-pr2.md`, `performance-baseline.md` e `docs/operations/slos.md`.
  - **PR 3** (README, roadmap visual, diagramas, roteiros de vídeo): integrada (#43).
- **Jaeger 2.23.0 ([#45](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/45)) não deve ser integrado:** não inicia com a configuração atual e quebra a busca de traces no Grafana 13.4.1, mesmo com o *toggle* `jaegerEnableGrpcEndpoint` (§8.3 da evidência; PEND-F6-06). Fechado sem merge em 2027-01-02.
- **Varredura de dependências corrigida** para clone limpo ([#54](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/54), integrada em 2027-01-02), com teste de regressão no CI.
- **`main` `74f335c` validada em clone limpo** (575 testes, smokes 76/76 e 36/36, falhas reais; §10 da evidência). README sincronizado ([#55](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/55), integrada em 2027-01-02).
- **Criação dos tópicos do Kafka corrigida** ([#56](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/56); PEND-CI-07; §11 da evidência): **578 testes** (349 + 205 + 24 E2E) no commit `59388bc`. **Confira no GitHub se já foi integrada.**
- **A proteção de `main` exige o branch atualizado:** cada merge deixa os outros PRs abertos atrasados e pede um CI novo neles. Integre um PR de cada vez.
- **E2E: 19 de 20 cenários validados** (E2E-20 não se aplica) e **5 testes E2E de observabilidade** (`SagaObservabilityIT`).
- **Proteção de `main` ativa** (ruleset `main-protection`, id 29554232, 4 checks obrigatórios, `bypass_actors: []`). Não tente contorná-la.
- **O responsável costuma integrar PRs pela interface**, às vezes antes do CI terminar. Depois de cada push, confira se o PR já existe ou já foi integrado, e registre o estado real.
- **Regra de apresentação pública (desde a PR 2):** o README, o roadmap público, os badges e as legendas não ganham mais "Fase N"; o projeto é apresentado como microtarefas incrementais. Registros internos (checklist, ADRs, evidências, documentos de serviço marcados como "registro da implementação") mantêm a nomenclatura original. A PR 3 aplicou a regra ao README, aos READMEs de módulos, aos guias e aos comentários de código.

### 1.0 O que a PR 3 entregou (não refazer; conferir)
- README reescrito por capacidades: banner, arquitetura e roadmap em SVG gerados por `docs/assets/generate_assets.py` (rodar de novo depois de editar o script; não editar os SVGs à mão), 4 capturas reais recortadas em `docs/assets/img/`, coreografia × orquestração, três desfechos em Mermaid, guia de execução verificado.
- `scripts/demo-saga-flows.sh` (desfechos A, B e C com conferência dos estados e saldos) e `docs/presentation/roteiros-video.md` (roteiros de 3–4 e 10–15 min). O vídeo legendado de 5 minutos foi produzido depois, fora do repositório (#44 fechado sem merge); publicar no README depende do upload do MP4 pelo responsável.
- Índice `docs/README.md` por tema; `docs/architecture/diagrams.md` §2 com a topologia real do Compose.
- **Restam ao responsável:** licença (PEND-GOV-04; recomendação Apache-2.0), limpeza de branches (PEND-GOV-07), upload do vídeo (P7-20). Sem validação em macOS, WSL e máquina de 4 GB: PEND-FA-01. Baixa severidade: PEND-F7-02 a F7-06.

### 1.1 O que a PR 2 entregou (não refazer; conferir)
- **Segurança:**
  - porta de gerenciamento 9081 a 9083 e API em `127.0.0.1` (`management_url` em `scripts/lib.sh`);
  - limite de corpo de 16 KB com resposta 413 (`RequestBodyLimit` no Orders e no Inventory);
  - *grants* MySQL explícitos e escapados;
  - mensagens do provedor sanitizadas; valor conferido na consulta de status; *settle lag* da conferência;
  - replay só para o tópico que dá nome à DLT;
  - CI com *actions* por SHA, `persist-credentials: false`, *digest* do gitleaks e SHA-256 do Maven;
  - `snappy-java` e `lz4-java` corrigidos; scanner OSV em `scripts/check-dependency-vulnerabilities.sh`.
- **Arquitetura:** ArchUnit dos *listeners* do Orders e do `ops-cli`; INV-14 (`CANCELLATION_PENDING`, migration orders 0008); contratos do lado consumidor no Orders; `state-machines.md` alinhado.
- **Observabilidade:**
  - SLIs, *burn rate*, 38 regras e `alerts-test.yml` (`scripts/check-alert-rules.sh` no CI);
  - *tag* `task` na reconciliação;
  - idade do outbox medida na fotografia;
  - Jaeger limitado a 2.000 traces (`observability/jaeger.yaml`).
- **Performance:**
  - `scripts/benchmark/` (k6 e o *runner*);
  - o worker de pagamento agora drena o backlog (antes limitava a saga a ~10 pagamentos/s: p95 de 66 s caiu para 2,1 s a 20 pedidos/s).

## 2. Arquitetura aprovada (inegociável)

- **Saga coreografada**, sem orquestrador e sem HTTP entre serviços no fluxo; só transações locais.
- **Java 21, Spring Boot 4.2.1, Maven multi-módulo, DDD, Clean e Hexagonal Architecture, SOLID.**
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

### 3.1 Fechamento da Fase 6 (feito em 2026-12-15)
- Merge do #40 conferido (`db544e5`, árvore idêntica ao head `0df688a`); os 4 checks do PR verdes; CI de push de `main` e gate repetido no código integrado registrados no checklist e em `docs/testing/evidence/phase-6.md §10`.

### 3.2 O que a Fase 6 entregou (não refazer; conferir)
- `messaging-support`: `MessageTracing`/`MicrometerMessageTracing`/`W3cTraceContext` (contexto gravado no outbox e publicado num span filho), `OutboxRelayMetrics`, `ConsumerLagMetrics`, `KafkaMessageContextInterceptor` (MDC), `SagaStepObserver` (`saga.step`, `saga.reconciliation`), `ObservabilityAutoConfiguration`.
- Orders: `order.create` e `saga.duration{outcome}` (timestamps duráveis); Inventory: `stock.reserve/confirm/release`; Payments: `payments.traceparent` (migration 0007), porta `PaymentTracing`, `ObservedPaymentProvider`.
- Compose `observability`: Collector 0.167.0, **Jaeger 2.20.0** (fixado: a 2.21+ removeu a API usada pela busca do Grafana), Loki 3.7.11, Prometheus v3.17.0, Grafana 13.4.1 (512 MiB; 256 era morto por OOM). 4 dashboards gerados por `generate_dashboards.py`; as 14 regras de alerta foram substituídas na PR 2 (seção 1.1).
- Validação: `scripts/observability-smoke.sh` (pipeline real), `SagaObservabilityIT`, capturas em `docs/testing/evidence/img/phase-6-*`. Guia: `docs/operations/observability.md`. Evidências e defeitos F6-D01–D08: `docs/testing/evidence/phase-6.md`.
- Pendências abertas pela fase: PEND-F6-08 (teste do appender OTel/Logback `2.34.0-alpha` no CI; hoje só o smoke de observabilidade o exercita), PEND-F6-02 (`traceId` no Problem Details), PEND-F6-03 (porta de gerência), PEND-F6-04 (SLOs no lugar dos limiares *DEMO*), PEND-F6-05/06 (Jaeger persistente, *tail sampling*, voltar ao Jaeger mais novo), PEND-F6-07 (timing do portão de prontidão sob carga).

### 3.3 Fase 7 — Revisão final e portfólio (nenhuma destas pode ser esquecida)

O plano completo, com critérios de aceite verificáveis, está em `docs/PROJECT_CHECKLIST.md`, seção 5, "Fase 7" (P7-01 a P7-20). Resumo, na ordem recomendada:

- **7A (código): ✅ feita na PR 1** (P7-01 a P7-07, mais 9 achados da revisão independente).
  - **P7-01 / PEND-AUD-01:** o worker retoma para sempre um pagamento `PROCESSING` quando a exceção não é `ProviderCallException`. Limitar as retomadas, marcar para revisão manual, nunca virar `DENIED`; teste vermelho antes.
  - **P7-02 / PEND-F5-01:** conferência incremental com o provedor.
  - **P7-03 / PEND-AUD-02 / E2E-15:** decisão do responsável antes de codificar.
  - **P7-04 / PEND-F1-03:** falha rápida sem senha do banco.
  - **P7-05 / PEND-F6-02:** `traceId` no Problem Details.
  - **P7-06 / PEND-F6-08:** teste do appender no CI.
  - **P7-07 / PEND-F1-04:** módulo `test-support`, com a mesma contagem de testes.
- **7B (revisões): ✅ feita na PR 2** (P7-08 a P7-12 e P7-14; seção 1.1). Continuam abertas:
  - **P7-13:** licença PEND-GOV-04 (recomendação: Apache-2.0) e limpeza de branches PEND-GOV-07. As duas são decisões do responsável: não adicione licença e não apague branch sem autorização.
  - **PEND-F7-02 a PEND-F7-06:** achados de baixa severidade registrados no checklist (verificações de "mesmo fato", *outcomes* do Payments como *strings*, `causationId` de `orders.created`, métrica de atraso de consumo, CVEs das imagens de terceiros).
- **7C (apresentação):** P7-15 a P7-20 (seção 3.4).
- **Entrega:** recomendados três PRs em sequência (7A, 7B, 7C), cada um com o gate completo; a decisão é do responsável (D-NEXT-7).

### 3.4 Documentação e vídeo (até 28/02/2027)
- Guia didático em PT-BR, ligando cada conceito a classes, eventos e testes reais.
- Diagramas finais: C4, sequências dos três fluxos, compensação, outbox e inbox, estados, recuperação e observabilidade (fontes Mermaid já em `docs/architecture/diagrams.md`).
- Roteiro técnico (8–15 min) e para o LinkedIn (3–5 min), com narração, tempos, telas e evidências reais.
- Demonstrações reproduzíveis: `scripts/demo-long-outage.sh` e `scripts/observability-smoke.sh` já existem; roteiro da observabilidade em `docs/operations/observability-demo-script.md`.
- Vídeo MP4 **só** se o ambiente permitir gerar um arquivo real; senão, roteiro e capturas.

## 4. Quality gate de cada entrega

1. **Docker:** se `docker info` falhar, inicie com `nohup dockerd > <scratchpad>/dockerd.log 2>&1 &`.
2. **`./mvnw clean verify`** completo: Spotless, SpotBugs 0, JaCoCo, ArchUnit, Testcontainers e E2E. Para medir `main` sem contaminar, use um `git worktree` limpo.
3. **Stack Compose:** `scripts/infra-up.sh core observability`, `SPRING_PROFILES_ACTIVE=demo,observability scripts/start-services.sh`, `scripts/smoke-test.sh --with-services` e `scripts/observability-smoke.sh`. Observação: `scripts/stop-services.sh` para os **três** serviços (ignora argumentos).
4. **Regras de alerta:** `scripts/check-alert-rules.sh`; dependências: `scripts/check-dependency-vulnerabilities.sh` (saída 2 = a varredura não foi feita; não é "sem vulnerabilidades").
5. **`actionlint`** e **`shellcheck`** (imagens `rhysd/actionlint`, `koalaman/shellcheck`).
6. **Segredos:** `scripts/check-secrets.sh` **encadeado com `&&`** antes de cada commit. O `set -e` não bloqueia na ferramenta de shell desta sessão.
7. **Defeito real:** teste que falha antes, correção, teste verde, regressão completa.
8. **Registros:** atualizar `docs/PROJECT_CHECKLIST.md`, `docs/testing/E2E_SCENARIOS.md`, README e READMEs dos módulos (PT-BR), ADRs, diagramas e evidências em `docs/testing/evidence/`.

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
