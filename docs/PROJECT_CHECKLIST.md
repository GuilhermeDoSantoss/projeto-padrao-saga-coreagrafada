# Checklist Mestre — Saga Commerce

> Fonte de verdade do andamento do projeto. Atualizado **somente com base no repositório real e em evidências verificáveis** (commits, PRs, GitHub Actions, testes executados, arquivos). Procedimento de atualização na [seção 15](#15-como-atualizar-este-checklist).

## 1. Identificação

| Campo | Valor |
|---|---|
| Projeto | **Saga Commerce — Distributed Order Processing** |
| Repositório | [GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada) |
| Última atualização | 2026-12-14 |
| Branch de referência | `main` |
| Commit de referência | [`d8cfb70`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/d8cfb70) (merge do PR #12; contém as Fases 0 e 1 e a documentação PT-BR) |
| Branch padrão no GitHub | `claude/inspiring-tesla-28d0jj`: **divergente de `main`**, com merges do Dependabot que `main` não tem e CI quebrado ([PEND-GOV-05](#a-pendências-críticas)) |
| Status global | **Fase 0 validada · Fase 1 parcial (gates de CI pendentes) · Fases 2–7 não iniciadas** |
| Prazo-alvo | **28/02/2027** |
| Regras de governança | [Seção 16 — obrigatórias para todas as fases](#16-regras-permanentes-de-governança) |
| O que falta | [Pendências e próximos passos](#pendências-e-próximos-passos) |

## 2. Resumo executivo

- **`main` (`d8cfb70`)** contém as Fases 0 e 1 e a documentação PT-BR (PR #12, integrado em 2026-12-14T05:50:49Z).
- A **implementação da Fase 1 está validada**: 70 testes (28 unitários e de arquitetura, 42 de integração), 0 falhas, e smoke 27/27. Rodou no Claude Code e no GitHub Actions.
- **CI:**
  - A falha recorrente no download do Maven tem correção no **[PR #14](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/14)** (aberto), validada em runs reais: push [49222564428](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222564428) com sucesso em todos os jobs; PR [49222991497](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222991497) com build, integração e gitleaks em sucesso.
  - **Enquanto o #14 não for integrado, `main` continua vermelho** no build (run [49222485897](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222485897)).
  - O *Dependency review* continua bloqueado, porque o *Dependency graph* segue desativado.
- **Branch padrão divergente (crítico):**
  - `claude/inspiring-tesla-28d0jj` recebeu os merges dos PRs do Dependabot #4, #5, #6, #8 e #9 e do #13. **Nada disso está em `main`.**
  - Os merges #5 (Kafka 4.4.0) e #8 (PostgreSQL 19.0) mudaram só o Compose. A guarda de versões falha nesse branch (run [49222531824](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222531824)).
  - Recomendação: tornar `main` o branch padrão e **não** levar essas alterações para `main` sem um PR coordenado (ver PEND-GOV-05).
- **Próxima fase técnica: Fase 2 (Orders Service).** Depende da sua autorização, e de preferência do #14 integrado.

## Pendências e próximos passos

> Nenhuma pendência é excluída: quando for resolvida, muda de estado e ganha a evidência. Quando for descartada, vira **NÃO APLICÁVEL** com a justificativa. IDs são estáveis.

### A. Pendências críticas

| ID | Tarefa | Prioridade | Responsável | Fase | Motivo | Status | Evidência | Próxima ação |
|---|---|---|---|---|---|---|---|---|
| PEND-CI-01 | Corrigir o download do Maven pelo wrapper no GitHub Actions | Crítica | CI / build | 1 | Falhas em todos os runs da janela de ~05:13–05:40 e de novo às ~05:50 (run [49222485897](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222485897)) | ✅ VALIDADO no [PR #14](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/14) (**não integrado**) | Push [49222564428](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222564428) com sucesso (cache salvo e depois restaurado); PR [49222991497](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222991497) com build e integração em sucesso | Responsável: revisar e integrar o #14 |
| PEND-CI-02 | Ativar o *Dependency graph* para o *Dependency review* funcionar | Crítica | Repositório (configuração) | 1 | O check obrigatório falha: "Dependency graph is not enabled"; o endpoint SBOM responde 404 | 🔴 BLOQUEADO (ação do responsável) | Job *Dependency review* em todos os runs de PR | Responsável: Settings → Code security → *Dependency graph* → Enable. Depois, reexecutar o CI. |
| PEND-CI-03 | Obter um run completo verde (todos os jobs obrigatórios) | Crítica | CI | 1 | Sem um run verde não há garantia contínua de regressão | 🔴 BLOQUEADO por PEND-CI-02 (o *Dependency review* ainda falha); PEND-CI-01 está corrigida no #14 | Run de PR do #14: só o *Dependency review* falhou | Ativar o *Dependency graph* e reexecutar |
| PEND-DOM-01 | Implementar Orders (Fase 2), Inventory (Fase 3) e Payments mais a saga completa (Fase 4) | Crítica | Os três serviços | 2–4 | As regras de negócio, a consistência e as compensações ainda não existem | ⚪ NÃO INICIADO | — | Fase 2 depois da autorização (D-NEXT) |
| PEND-TEST-01 | Implementar e executar os cenários E2E-01 a E2E-19 | Crítica | Módulo `e2e-tests` e serviços | 2–5 | Critério global de qualidade | ⚪ NÃO INICIADO | [E2E_SCENARIOS.md](testing/E2E_SCENARIOS.md) | Começar pelo E2E-13/14 na Fase 2 |
| PEND-GOV-05 | Resolver a divergência entre `main` e o branch padrão `claude/inspiring-tesla-28d0jj` | Crítica | Repositório e infraestrutura | Governança | O branch padrão (o que se clona por padrão) tem Compose com `postgres:19.0` e `apache/kafka:4.4.0` contra testes com 18.7 e 4.3.2, o que reprova a guarda de tags. PostgreSQL 19 também exige migrar os dados de volumes existentes. | 🔴 BLOQUEADO (decisão do responsável) | Run [49222531824](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222531824): `[fail] postgres ... 18.7 19.0`, `[fail] apache/kafka ... 4.3.2 4.4.0` | Recomendado: (1) default → `main` (PEND-GOV-01); (2) não integrar o branch antigo em `main`; (3) se quiser adotar Kafka 4.4 ou as ações novas, fazer um PR coordenado (Compose e testes juntos) a partir de `main`; (4) PostgreSQL 19 fica fora da v1 |

### B. Pendências importantes

| ID | Tarefa | Prioridade | Responsável | Fase | Motivo | Status | Evidência | Próxima ação |
|---|---|---|---|---|---|---|---|---|
| PEND-GOV-01 | Trocar o branch padrão para `main` | Alta | Repositório | Governança | O branch padrão ainda é `claude/inspiring-tesla-28d0jj`; o Dependabot e novos PRs miram o branch errado | 🔴 BLOQUEADO (ação do responsável) | API: `default_branch=claude/inspiring-tesla-28d0jj` (2026-12-14) | Settings → General → Default branch → `main` |
| PEND-GOV-02 | Ajustar o `.github/dependabot.yml` (`target-branch: main`; ignorar *major* das imagens de banco e do Kafka) | Média | CI | Governança | Evitar PRs indevidos como #8 e #10 | ⚪ NÃO INICIADO | — | Incluir num PR `ci:`/`chore:` depois da decisão D-GOV-04 |
| PEND-GOV-03 | Decidir os PRs do Dependabot | Média | CI e infraestrutura | Governança | Atualizações pendentes | 🔵 EM ANDAMENTO: #4, #5, #6, #8 e #9 integrados pelo responsável **no branch padrão antigo**; #7, #10 e #11 abertos | [Seção 9.2](#92-prs-do-dependabot--análise) | Decidir #7, #10 e #11; tratar os integrados via PEND-GOV-05 |
| PEND-GOV-04 | Definir a licença do repositório | Média | Repositório | Governança | Repositório público sem `LICENSE` | 🔴 BLOQUEADO (decisão do responsável) | — | Escolher MIT ou Apache-2.0 |
| PEND-F0-01 | Criar JSON Schemas versionados dos 7 eventos (`contracts/events/`) e os testes de contrato | Alta | Contratos | 2–4 | ADR-013: contrato verificável sem Schema Registry | ⚪ NÃO INICIADO | [event-catalog.md](events/event-catalog.md) | `orders.created` v1 na Fase 2 |
| PEND-F1-01 | Spring profiles (`test`, `demo`) | Média | Serviços | 2 e 4 | D11: cenários do simulador só nos perfis `demo` e `test` | ⚪ NÃO INICIADO | Configuração atual só por variáveis de ambiente (validada) | Criar junto com o primeiro uso (Fase 2/4) |
| PEND-F1-02 | Remover `allowEmptyShould(true)` das regras ArchUnit | Média | Os três serviços | 2 | As camadas estavam vazias na Fase 1 | ⚪ NÃO INICIADO | `HexagonalArchitectureTest` | Remover assim que a Fase 2 criar classes de domínio e aplicação |
| PEND-F1-03 | Falha rápida e clara quando a senha do banco não estiver definida | Média | Serviços | 2 | Hoje o erro aparece como "Access denied" | ⚪ NÃO INICIADO | Revisão do PR #1 | Validação de configuração no startup |
| PEND-F1-04 | Reduzir a duplicação dos helpers dos `*FoundationIT` | Baixa | Testes | 2 | ~150 linhas repetidas nos três serviços | ⚪ NÃO INICIADO | Revisão do PR #1 | Reavaliar um módulo de suporte a testes |
| PEND-CI-04 | Atualizar ações com o aviso de depreciação do Node 20 (`upload-artifact@v4`, `dependency-review-action@v4`) | Média | CI | Governança | Risco de quebra futura | ⚪ NÃO INICIADO | Avisos nos logs do Actions; PRs #4 e #7 | Depois de PEND-CI-01, com o changelog lido |
| PEND-OBS-01 | Stack de observabilidade (OTel, Jaeger, Loki, Prometheus, Grafana) | Alta | Plataforma | 6 | NFR-05 e demonstração | ⚪ NÃO INICIADO | [ADR-010](adr/ADR-010-distributed-observability.md) | Fase 6 |
| PEND-DOC-01 | Documentação didática e material de vídeo | Alta | Documentação | Final | Entrega final do projeto | ⚪ NÃO INICIADO | [Seção 13](#13-preparação-da-documentação-e-do-vídeo) | Depois das Fases 4–6 |

### C. Melhorias futuras (fora do escopo obrigatório)

| ID | Tarefa | Prioridade | Responsável | Fase | Motivo | Status | Evidência | Próxima ação |
|---|---|---|---|---|---|---|---|---|
| FUT-01 | Cache de catálogo com Redis | Baixa | Inventory | Pós-v1 | Só com benefício medido | ⚪ NÃO INICIADO | [ADR-012](adr/ADR-012-redis-not-in-v1.md) | Reavaliar com métricas |
| FUT-02 | CDC com Debezium no lugar do polling | Baixa | Mensageria | Pós-v1 | Latência menor | ⚪ NÃO INICIADO | [ADR-005](adr/ADR-005-transactional-outbox-polling.md) | — |
| FUT-03 | Schema Registry (Avro/Protobuf) | Baixa | Contratos | Pós-v1 | Compatibilidade automática | ⚪ NÃO INICIADO | [ADR-013](adr/ADR-013-event-contract-versioning.md) | — |
| FUT-04 | TTL de reserva com anulação da autorização | Média | Inventory e Payments | Pós-v1 | Risco R-02 (estoque preso com pagamento `UNKNOWN`) | ⚪ NÃO INICIADO | D14 | — |
| FUT-05 | Expor `processingDelayed` e `Retry-After` no `GET` de pedidos | Baixa | Orders | Pós-v1 | Experiência do cliente (R-16) | ⚪ NÃO INICIADO | Blueprint §26 | — |
| FUT-06 | Migração para Java 25 LTS | Baixa | Build | Pós-v1 | Threads virtuais sem *pinning* | ⚪ NÃO INICIADO | Blueprint §6.3 | — |
| FUT-07 | Projeto comparativo com Saga Orquestrada | Média | Novo projeto | Pós-v1 | Material comparativo | ⚪ NÃO INICIADO | [ADR-001](adr/ADR-001-choreographed-saga.md) | — |
| FUT-08 | Renomear `inventory.insufficient-stock` para `inventory.reservation-rejected` | Baixa | Contratos | Pós-v1 | Semântica (catálogo §7.2) | ⚪ NÃO INICIADO | [event-catalog.md](events/event-catalog.md) | — |
| FUT-09 | Instâncias MySQL separadas no ambiente local | Baixa | Infraestrutura | Pós-v1 | Isolamento físico (D3) | ⚪ NÃO INICIADO | [ADR-003](adr/ADR-003-database-per-service-and-identifiers.md) | — |
| FUT-10 | Kafka 4.4.x (Compose e testes juntos) | Baixa | Infraestrutura | Pós-v1 | PR #5 (D15 manteve 4.3.2) | ⚪ NÃO INICIADO | [Seção 9.2](#92-prs-do-dependabot--análise) | Avaliar o próximo patch da 4.4 |

### Próximos passos, em ordem de prioridade

1. **PEND-CI-01:** a correção está no PR #14 (validada num run real). Falta a revisão e o merge pelo responsável.
2. **Ações do responsável:** PEND-CI-02 (*Dependency graph*), PEND-GOV-01 (branch padrão), **PEND-GOV-05 (divergência do branch padrão)**, PEND-GOV-04 (licença) e a decisão sobre os PRs #7, #10 e #11.
3. **PEND-CI-03:** registrar o primeiro run completamente verde.
4. **Fase 2 (com autorização):**
   1. outbox, relay e inbox no `messaging-support`;
   2. aggregate `Order` com máquina de estados e invariantes;
   3. persistência e Liquibase;
   4. API com `Idempotency-Key`, RFC 9457 e OpenAPI;
   5. publicação de `orders.created`;
   6. testes de concorrência, de falha do Kafka e smoke;
   7. checklist e PR próprio.

## 3. Legenda de estados

| Estado | Símbolo nas tabelas | Significado |
|---|---|---|
| **VALIDADO** | ✅ | Implementado e com quality gates aprovados, com evidência |
| **IMPLEMENTADO / NÃO VALIDADO** | 🟢 | Código ou artefato presente, sem evidência de funcionamento |
| **EM ANDAMENTO** | 🔵 | Iniciado, sem conclusão |
| **NÃO INICIADO** | ⚪ | Nenhuma implementação |
| **BLOQUEADO** | 🔴 | Uma dependência ou um problema impede a conclusão |
| **NÃO APLICÁVEL** | ⚫ | Removido por decisão formal (justificativa registrada) |

Código escrito não é código funcional. Teste existente não é teste executado. PR aberto não é PR integrado.

## 4. Progresso por fase

| Fase | Meta | Status | Itens ✅ / total | Integração |
|---|---|---|---|---|
| 0 — Discovery & System Design | dez/2026 | **Validada** | 33 / 34 | PR #2 → `main` ([`1b9bd6c`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/1b9bd6c)) |
| 1 — Foundation & Infrastructure | dez/2026 | **Parcial** | 38 / 41 | PR #1 ([`8f4593f`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/8f4593f)) → `main` via #2 |
| 2 — Orders Service | início de jan/2027 | Não iniciada | 0 / 57 | — |
| 3 — Inventory Service | jan/2027 | Não iniciada | 0 / 32 | — |
| 4 — Payments & Saga | fim de jan/2027 | Não iniciada | 0 / 39 | — |
| 5 — Reliability | início de fev/2027 | Não iniciada | 0 / 32 | — |
| 6 — Observability | fev/2027 | Não iniciada | 0 / 37 | — |
| 7 — Revisão final & Portfólio | até 28/02/2027 | Não iniciada | 0 / 37 | — |
| Final — Documentação didática & vídeo | após a Fase 7 | Não iniciada | 0 / 13 | — |

## 5. Checklist detalhado por fase

### Fase 0 — Discovery, Product Thinking e System Design

Commits: [`36770fb`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/36770fb) … [`25bd006`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/25bd006) · PR [#2](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/2), integrado em 2026-12-14T05:13:08Z.

| Item | Estado | Evidência |
|---|---|---|
| Análise do projeto de referência | ✅ | [reference-analysis.md](architecture/reference-analysis.md) (commit `447b587` da referência) |
| Leitura do README original | ✅ | [reference-analysis.md §2](architecture/reference-analysis.md) |
| Análise crítica do código de referência | ✅ | Achados com arquivo e linha (I1–I10, O1–O7, P1–P3, X1–X6) |
| Leitura do System Design Workbook (9 capítulos) | ✅ | [references.md](references.md). Dois capítulos tiveram o trecho final lido só em resumo, como registrado lá. |
| Problema de negócio | ✅ | [Blueprint §2](architecture/phase-0-blueprint.md#2-product-vision) |
| Escopo e não escopo | ✅ | [Blueprint §5](architecture/phase-0-blueprint.md#5-scope-and-out-of-scope) |
| Três bounded contexts | ✅ | [ADR-002](adr/ADR-002-bounded-contexts-and-hexagonal.md) |
| Definição de Orders, Inventory e Payments | ✅ | [Blueprint §7–8](architecture/phase-0-blueprint.md#7-service-responsibilities) |
| Arquitetura coreografada | ✅ | [ADR-001](adr/ADR-001-choreographed-saga.md) |
| Bancos independentes | ✅ | [ADR-003](adr/ADR-003-database-per-service-and-identifiers.md) |
| Invariantes (INV-01 a INV-13) | ✅ | [Blueprint §8.4](architecture/phase-0-blueprint.md#84-invariantes-formalizadas-cada-uma-tem-teste-associado-na-estratégia-de-testes) |
| Máquinas de estados | ✅ | [state-machines.md](architecture/state-machines.md) |
| Catálogo dos sete eventos | ✅ | [event-catalog.md](events/event-catalog.md) |
| Contratos de eventos (catálogo e envelope) | ✅ | [event-catalog.md §2–4](events/event-catalog.md) |
| JSON Schemas versionados dos eventos | ⚪ | Previstos em `contracts/events/`, junto com cada produtor (Fases 2–4) |
| Estratégia de Transactional Outbox | ✅ | [ADR-005](adr/ADR-005-transactional-outbox-polling.md) |
| Estratégia de Inbox e idempotência | ✅ | [ADR-006](adr/ADR-006-transactional-inbox-idempotency.md) |
| Estratégia de concorrência | ✅ | [ADR-007](adr/ADR-007-inventory-concurrency-control.md) |
| Estratégia de compensação | ✅ | [ADR-008](adr/ADR-008-state-machines-and-compensation.md) |
| Mensagens duplicadas e atrasadas | ✅ | [event-catalog.md §6](events/event-catalog.md) |
| Retries e DLQ | ✅ | [ADR-014](adr/ADR-014-timeouts-retries-reconciliation.md) |
| Timeout e reconciliação | ✅ | [ADR-014](adr/ADR-014-timeouts-retries-reconciliation.md) |
| Plano de observabilidade | ✅ | [ADR-010](adr/ADR-010-distributed-observability.md) |
| Plano de segurança | ✅ | [ADR-015](adr/ADR-015-security-and-isolation.md) |
| Plano de testes | ✅ | [test-strategy.md](testing/test-strategy.md) |
| Diagramas arquiteturais | ✅ | [diagrams.md](architecture/diagrams.md) |
| ADRs (001–016) | ✅ | [adr/README.md](adr/README.md) |
| Revisão crítica de Tech Lead | ✅ | [Blueprint §25](architecture/phase-0-blueprint.md#25-tech-lead-review) |
| Revisão de Product Manager | ✅ | [Blueprint §26](architecture/phase-0-blueprint.md#26-product-manager-review) |
| Validação dos diagramas Mermaid | ✅ | 11/11 renderizados com `@mermaid-js/mermaid-cli` (2026-12-14) |
| Validação de links e documentação | ✅ | 0 links relativos quebrados (2026-12-14) |
| Commits registrados | ✅ | 6 commits de documentação (Conventional Commits) |
| PR revisado | ✅ | PR #2 integrado pelo responsável. Nenhum comentário de revisão registrado no GitHub. |
| PR integrado ao branch de referência | ✅ | [`1b9bd6c`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/1b9bd6c) em `main` |

### Fase 1 — Foundation & Infrastructure

Commits: [`4da1db0`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/4da1db0) … [`592c8f1`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/592c8f1) · PR [#1](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/1), integrado em 2026-12-14T05:12:55Z · Evidências: [phase-1.md](testing/evidence/phase-1.md).

| Item | Estado | Evidência |
|---|---|---|
| Maven multi-module | ✅ | [`pom.xml`](../pom.xml), 4 módulos, BUILD SUCCESS |
| Maven Wrapper | ✅ | [`mvnw`](../mvnw), Maven 3.9.11 |
| Java 21 | ✅ | `maven-enforcer` `[21,)`; JDK 21.0.13 no Claude Code e Temurin 21 no CI |
| Spring Boot (4.2.0) | ✅ | BOM 4.2.0, versões resolvidas conferidas em 2026-12-14 |
| Orders Service | ✅ | Inicia em ~9,6 s; `OrdersServiceFoundationIT` |
| Inventory Service | ✅ | Inicia em ~8,7 s; `InventoryServiceFoundationIT` |
| Payments Service | ✅ | Inicia em ~9,4 s; `PaymentsServiceFoundationIT` |
| Messaging Support | ✅ | [`messaging-support/`](../messaging-support/README.md): 19 testes unitários e 6 de integração |
| Arquitetura hexagonal (estrutura) | ✅ | Pacotes `domain`, `application` e `infrastructure` com `package-info` |
| Regras ArchUnit | ✅ | `HexagonalArchitectureTest` (×3) e `MessagingSupportArchitectureTest`. Aceitam camadas vazias por enquanto, o que deve ser retirado na Fase 2. |
| Spring profiles | ⚪ | Hoje a configuração vem só de variáveis de ambiente (validada). Os perfis `demo` e `test` estão previstos para a Fase 4 (D11). |
| Banco MySQL do Orders | ✅ | `orders_db`, changesets `orders-0001/0002` |
| Banco PostgreSQL do Inventory | ✅ | `inventory_db`, changesets `inventory-0001/0002` |
| Banco MySQL do Payments | ✅ | `payments_db`, changesets `payments-0001/0002` |
| Isolamento de bancos e usuários | ✅ | `SharedMySqlIsolationIT`, `PostgresLeastPrivilegeIT` e smoke test (acesso cruzado negado) |
| Liquibase | ✅ | 5.0.4, telemetria desligada ([ADR-016](adr/ADR-016-liquibase-license.md)) |
| Migrations iniciais (`outbox_events`, `processed_messages`) | ✅ | CHECKs e PKs verificados nos `*FoundationIT` |
| Apache Kafka com KRaft | ✅ | `apache/kafka:4.3.2`, healthy no Compose |
| Provisionamento dos sete tópicos | ✅ | Smoke: 7 tópicos com 3 partições |
| Recuperação do provisionamento quando o Kafka volta | ✅ | `TopicProvisioningSchedulerTest` e teste ao vivo (provisionado na 4ª tentativa) |
| Docker Compose | ✅ | [`compose.yaml`](../infrastructure/docker/compose.yaml), perfis `core` e `tools` |
| Health checks | ✅ | Compose: 3 containers *healthy* |
| Readiness e liveness | ✅ | `KafkaOutageIT`: readiness continua 200 com o Kafka fora |
| Scripts de inicialização | ✅ | `init-env`, `infra-up`/`infra-down`, `start-services`/`stop-services` |
| Scripts de smoke test | ✅ | `scripts/smoke-test.sh`, 27/27 (2026-12-14T05:28:35Z, código de `main`) |
| Testcontainers | ✅ | MySQL 8.4.13, PostgreSQL 18.7 e Kafka 4.3.2 reais |
| Testes unitários | ✅ | 28 executados, 0 falhas |
| Testes de arquitetura | ✅ | Incluídos nos 28 |
| Testes de integração | ✅ | 42 executados, 0 falhas (Claude Code; GitHub [run 49217757576](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49217757576)) |
| GitHub Actions (workflow) | ✅ | [`ci.yml`](../.github/workflows/ci.yml), actionlint limpo |
| Gitleaks | ✅ | Job verde em todos os runs; execução local sem achados |
| Dependency review | 🔴 | *Dependency graph* desativado no repositório (D-GOV-02) |
| README e runbook | ✅ | [README](../README.md) (PT-BR), [runbook](operations/phase-1-runbook.md) |
| Testes reais em ambiente executável | ✅ | Nuvem do Claude Code (16 GB / 4 vCPU) |
| Análise de logs | ✅ | 0 linhas WARN/ERROR nos 3 serviços (2026-12-14) |
| Revisão de segurança (básica, ambiente local) | ✅ | Portas em 127.0.0.1, menor privilégio, sem segredos. A revisão completa fica para a Fase 7. |
| Tech Lead Review | ✅ | 9 defeitos corrigidos (D-01 a D-09), descritos no [PR #1](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/1) |
| Product Review | ✅ | [PR #1](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/1) |
| Commits | ✅ | 9 commits (Conventional Commits) |
| PR integrado | ✅ | `8f4593f` e depois `1b9bd6c` em `main` |
| CI completamente verde | 🔴 | Dependency review (D-GOV-02) e download do Maven nos runs de push em `main` (D-GOV-03) |

### Fase 2 — Orders Service (⚪ não iniciada)

| Grupo | Itens | Estado |
|---|---|---|
| Domínio | Aggregate `Order`; produto e quantidade (1 produto por pedido, quantidade de 1 a 100); Value Objects; invariantes; máquina de estados; validação de transições; exceções de domínio; testes de domínio | ⚪ (8 itens) |
| Application | `PlaceOrder` (CreateOrder); `GetOrder`; ports de entrada e saída; modelos de aplicação; testes de casos de uso | ⚪ (5) |
| REST | `POST /api/v1/orders`; `GET /api/v1/orders/{orderId}`; DTOs; Bean Validation; HTTP 201; HTTP 404; HTTP 409; RFC 9457; OpenAPI; testes de controllers | ⚪ (10) |
| Persistência | Tabelas de pedidos; Liquibase; constraints (incluindo os CHECKs de INV-06/07); índices; repositories e adapters; persistência transacional | ⚪ (6) |
| Idempotência | Header `Idempotency-Key`; persistência durável; constraint única; fingerprint do payload; mesma chave e mesmo payload; mesma chave e payload diferente (409); requisições concorrentes; recuperação após perda da resposta HTTP | ⚪ (8) |
| Transactional Outbox | Pedido e outbox na mesma transação; relay; lease; fencing; retry; recuperação após crash; publicação de `orders.created`; nenhuma perda após o commit; tolerância a publicação duplicada | ⚪ (9). As tabelas técnicas já foram ✅ validadas na Fase 1. |
| Qualidade | Testes unitários; integração; concorrência; falha do Kafka; retry; smoke; code review; product review; documentação; evidências; PR e CI | ⚪ (11) |

### Fase 3 — Inventory Service (⚪ não iniciada)

| Itens | Estado |
|---|---|
| Domínio de Product, Stock e StockReservation; modelo de preço (snapshot); modelo de quantidades (`available`, `reserved`, `sold`); invariantes de estoque | ⚪ |
| Endpoints mínimos de catálogo; Liquibase PostgreSQL; índices; unique constraints | ⚪ |
| Consumer de `orders.created`; inbox transacional; reserva de estoque; lock transacional; prevenção de overselling; estados `RESERVED` e `REJECTED` | ⚪ |
| Eventos `inventory.reserved` e `inventory.insufficient-stock`; outbox do Inventory; idempotência durável | ⚪ |
| Concorrência pelo último item; eventos duplicados; falhas antes e depois do commit | ⚪ |
| Testes unitários, de integração, de concorrência, de contratos e smoke | ⚪ |
| Tech Lead Review; Product Review; documentação; PR e CI | ⚪ |

### Fase 4 — Payments Service e Saga completa (⚪ não iniciada)

| Grupo | Itens | Estado |
|---|---|---|
| Payments | Domínio e aggregate `Payment`; máquina de estados; provedor simulado; aprovação, recusa e timeout determinísticos; estado `UNKNOWN`; idempotência das tentativas; consumer de `inventory.reserved`; persistência MySQL; outbox do Payments; `payments.authorized`; `payments.denied`; testes de pagamento duplicado | ⚪ |
| Conclusão da saga | Orders consome `payments.authorized`, confirma o pedido e publica `orders.confirmed`; Inventory confirma a reserva; Orders consome `inventory.insufficient-stock` e cancela; Orders consome `payments.denied` → `CANCELLATION_PENDING`; Inventory libera o estoque e publica `inventory.released`; Orders confirma a compensação → `CANCELLED`; `inventory.released` antes de `payments.denied`; proteção contra eventos atrasados; transições inválidas | ⚪ |
| Validação | Fluxos de sucesso, estoque insuficiente e pagamento recusado; compensação; estado persistido nos três bancos; correlação de mensagens; E2E; Tech Lead Review; Product Review; PR e CI | ⚪ |

### Fase 5 — Reliability Engineering (⚪ não iniciada)

| Itens | Estado |
|---|---|
| Classificação de erros transitórios e de negócio; retry com backoff; limite de retentativas; DLT; diagnóstico de mensagens inválidas; reprocessamento controlado | ⚪ |
| Timeouts; pagamento `UNKNOWN`; reconciliação de pagamentos, de pedidos `PENDING`, de cancelamentos e de reservas | ⚪ |
| Recuperação do outbox; leases expirados; fencing sob concorrência | ⚪ |
| Falhas do Kafka, do MySQL e do PostgreSQL; consumer e producer interrompidos; duplicação; mensagens fora de ordem; falha durante a compensação; reinício de serviços | ⚪ |
| Fault injection; testes de recuperação; evidências dos estados finais; documentação operacional; Tech Lead Review; Product Review; PR e CI | ⚪ |

### Fase 6 — Observability Engineering (⚪ não iniciada)

| Grupo | Itens | Estado |
|---|---|---|
| OpenTelemetry | Instrumentação dos serviços; propagação do trace context; HTTP; Kafka; outbox; compensações; `correlationId`, `traceId` e `spanId`; semântica de traces assíncronos | ⚪ |
| Jaeger | Configuração; integração com OTel; traces dos 3 serviços; saga completa; falha e compensação | ⚪ |
| Loki | Logs estruturados; agregação; filtros; correlação com traces; ausência de dados sensíveis | ⚪ |
| Grafana | Datasources; dashboards; métricas de pedidos, de compensação e do outbox; consumer lag; taxas de erro; duração da saga p50/p95; logs; exemplos reais | ⚪ |
| Métricas | Prometheus (D8 aprovada); instrumentação validada; dashboards com dados reais; testes; documentação; Tech Lead Review; Product Review; PR e CI | ⚪ |

### Fase 7 — Revisão final de engenharia e portfólio (⚪ não iniciada)

| Itens | Estado |
|---|---|
| Revisões: arquitetura, DDD, Clean e Hexagonal, SOLID, acoplamento, coesão, invariantes, transações, outbox, inbox, idempotência, segurança, segredos, migrations, dependências, Kafka, retries/DLT, compensações e observabilidade | ⚪ |
| Testes: unitários, integração, contratos, E2E-01 a E2E-20, concorrência, recuperação e smoke completos; CI verde | ⚪ |
| Entrega: README profissional em PT-BR (🔵 iniciado nesta atualização); documentação consistente com o código; diagramas e ADRs atualizados; evidências preservadas; guia de demonstração; Product Review final; PR final; versão de portfólio | ⚪ |

## 6. Tarefas por estado

| Estado | Tarefas |
|---|---|
| ✅ Concluídas e validadas | Fase 0 completa (exceto os JSON Schemas); implementação da Fase 1 (38 itens) |
| 🔵 Em andamento | Correção do CI ([PR #14](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/14), validada, aguardando revisão); sincronização deste checklist; decisão dos PRs do Dependabot |
| ⚪ Pendentes | JSON Schemas de eventos; Spring profiles; Fases 2–7; documentação didática e vídeo |
| 🔴 Bloqueadas | Dependency review (PEND-CI-02); CI totalmente verde (PEND-CI-03); divergência do branch padrão (PEND-GOV-05); branch padrão (PEND-GOV-01); licença (PEND-GOV-04) |

## 7. Quality gates

| Gate | Onde | Último resultado | Estado |
|---|---|---|---|
| Build e testes unitários e de arquitetura | Claude Code (código de `main`) | 28/28, 2026-12-14T05:27:17Z | ✅ |
| Testes de integração (Testcontainers) | Claude Code (código de `main`) | 42/42, BUILD SUCCESS em 1min33s | ✅ |
| Build e integração | GitHub Actions, run de PR sobre `1b9bd6c` | [49217757576](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49217757576): jobs de build e integração com *success*. O run como um todo é *failure* por causa do Dependency review. | ✅ (jobs) |
| Build no GitHub Actions — `main` | GitHub Actions | Push em `d8cfb70`: [49222485897](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222485897), failure no download do Maven (workflow antigo) | 🔴 (correção no #14) |
| Build no GitHub Actions — correção do #14 | GitHub Actions | Push [49222564428](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222564428): success em todos os jobs do push. PR [49222991497](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222991497): build, integração e gitleaks em success; *Dependency review* falhou. | ✅ (no branch do #14) |
| Branch padrão antigo | GitHub Actions | [49222531824](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222531824): a guarda de tags reprovou (postgres 19.0 e kafka 4.4.0 só no Compose) | 🔴 (PEND-GOV-05) |
| Smoke test (stack completa) | Claude Code | 27/27, 2026-12-14T05:28:35Z | ✅ |
| Consistência de tags de imagem | CI e local | OK (e barrou corretamente os PRs #8 e #10) | ✅ |
| Varredura de segredos (gitleaks v8.30.1) | CI e local | Sem achados | ✅ |
| Dependency review | GitHub Actions | "Dependency graph is not enabled" | 🔴 |
| Secret scanning e push protection do GitHub | Configuração do repositório | Ativados | ✅ |
| Alertas do Dependabot e atualizações de segurança | Configuração do repositório | Desativados (a API responde 403) | ⚪ (D-GOV-02) |
| Execução no notebook pessoal | — | Não executado (não é requisito) | ⚫ |

## 8. Evidências

| Evidência | Local |
|---|---|
| Execução real da Fase 1 (build, testes, Compose, smoke, recuperação, memória, defeitos) | [testing/evidence/phase-1.md](testing/evidence/phase-1.md) |
| Revalidação do código de `main` (2026-12-14): 70 testes e 27/27 smoke | Esta seção e o PR de documentação |
| Runs do GitHub Actions | [Página de Actions](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/workflows/ci.yml) |
| Versões efetivamente resolvidas | Spring Boot 4.2.0 · Spring 7.1.0 · Spring Kafka 4.2.0 · kafka-clients 4.4.0 · Hibernate 7.4.15 · Liquibase 5.0.4 · Jackson 3.1.8 · Tomcat 11.0.27 · HikariCP 7.1.0 · Testcontainers 2.0.5 · JUnit 6.1.3 · Mockito 5.24.0 · ArchUnit 1.5.1 · Maven 3.9.11 · imagens `apache/kafka:4.3.2`, `mysql:8.4.13`, `postgres:18.7` |
| Cenários E2E | [testing/E2E_SCENARIOS.md](testing/E2E_SCENARIOS.md) |

## 9. Pull Requests

### 9.1. PRs do projeto

| PR | Origem → destino | Estado | Merge |
|---|---|---|---|
| [#1](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/1) Fase 1 | `claude/phase-1-foundation` → `claude/inspiring-tesla-28d0jj` | Integrado (2026-12-14T05:12:55Z) | `8f4593f` |
| [#2](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/2) Fase 0 (incluiu a Fase 1, já presente no branch de origem) | `claude/inspiring-tesla-28d0jj` → `main` | Integrado (05:13:08Z) | `1b9bd6c` |
| [#3](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/3) Sincronização | `main` → `claude/inspiring-tesla-28d0jj` | Integrado (05:13:27Z) | `92dbcf2` |
| [#12](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/12) Documentação PT-BR, checklist e governança | `claude/docs-ptbr-governance` → `main` | Integrado (05:50:49Z) | `d8cfb70` |
| [#13](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/13) Passo de diagnóstico do CI (aberto pelo responsável a partir do branch de CI) | `claude/ci-maven-wrapper-download` → `claude/inspiring-tesla-28d0jj` | Integrado (05:49:37Z), **só no branch antigo** | `df22f2a` |
| [#14](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/14) Correção do download do Maven (PEND-CI-01) | `claude/ci-maven-wrapper-download` → `main` | **Aberto**, aguardando revisão | — |
| [#15](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/15) Sincronização deste checklist | `claude/docs-checklist-sync` → `main` | **Aberto**, aguardando revisão | — |

### 9.2. PRs do Dependabot — análise

Todos têm como destino o branch padrão antigo (`claude/inspiring-tesla-28d0jj`). **Nenhum foi integrado em `main`.**

| PR | Atualização | Situação | Análise | Recomendação / próximo passo |
|---|---|---|---|---|
| [#4](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/4) | `actions/upload-artifact` 4 → 7 | Integrado no branch antigo (`e976e79`) | *Major* em ação de CI; remove o aviso de depreciação do Node 20 | Trazer para `main` num PR `ci:` coordenado, depois do #14 |
| [#5](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/5) | `apache/kafka` 4.3.2 → 4.4.0 | Integrado no branch antigo (`fced007`); **reprova a guarda de tags ali** | Só o Compose mudou; os testes continuam na 4.3.2. D15 havia fixado a 4.3.2. | Não levar para `main` assim. Se adotar a 4.4.x: PR coordenado (Compose e testes) com os testes de integração verdes |
| [#6](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/6) | `actions/checkout` 5 → 7 | Integrado no branch antigo (`4ca67da`) | *Major* em ação de CI | Igual ao #4 |
| [#7](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/7) | `actions/dependency-review-action` 4 → 5 | Aberto | Não resolve a causa (o *Dependency graph* desativado) | Reavaliar depois de PEND-CI-02 |
| [#8](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/8) | `postgres` 18.7 → **19.0** | Integrado no branch antigo (`b310e15`); **reprova a guarda de tags ali** | *Major* do PostgreSQL: exige migrar os dados (`pg_upgrade` ou dump/restore); versão `.0` recente | Manter a 18.x em `main` na v1 (PEND-GOV-05) |
| [#9](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/9) | `actions/setup-java` 5 → 6 | Integrado no branch antigo (`a86ba51`) | *Major* em ação de CI | Igual ao #4 |
| [#10](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/10) | `mysql` 8.4.13 → **26.10.0.1** | Aberto | Troca de linha de versão; sai da LTS 8.4 | Recomendado fechar; manter a LTS 8.4 |
| [#11](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/11) | Maven 3.9.11 → 3.10.3 (wrapper) | Aberto | *Minor* do Maven; o enforcer aceita | Reavaliar depois do #14 (a chave do cache muda com a versão) |

Sugestão complementar (D-GOV-04): no `.github/dependabot.yml`, definir `target-branch: main` e ignorar atualizações *major* das imagens de banco e do Kafka.

## 10. Decisões pendentes

| ID | Decisão | Recomendação |
|---|---|---|
| D-GOV-01 | Branch padrão do repositório | Trocar para `main` (Settings → General → Default branch) e depois apagar os branches já integrados (`claude/inspiring-tesla-28d0jj`, `claude/phase-1-foundation`) |
| D-GOV-02 | Ativar o *Dependency graph* (e, opcionalmente, os alertas e as atualizações de segurança do Dependabot) | Ativar em Settings → Code security. Sem isso, o *Dependency review* fica vermelho. O workflow **não** será alterado para esconder a falha. |
| D-GOV-03 | Correção do download do Maven no CI | **Proposta pronta: PR #14** (validado). Decisão = revisar e integrar |
| D-GOV-04 | Configuração do Dependabot | `target-branch: main` e regras `ignore` para *major* das imagens de banco e do Kafka |
| D-GOV-05 | Licença do repositório (público, ainda sem `LICENSE`) | Escolher uma licença (por exemplo, MIT ou Apache-2.0). Sem licença, terceiros não têm permissão de reutilização. |
| D-GOV-06 | Tratamento dos PRs do Dependabot já integrados no branch antigo (#4, #5, #6, #8, #9) e abertos (#7, #10, #11) | Ver PEND-GOV-05 e a seção 9.2 |
| D-NEXT | Início da Fase 2 (Orders Service) | Aguarda autorização |

## 11. Riscos

| ID | Risco | Impacto | Mitigação |
|---|---|---|---|
| R-CI-01 | Download do Maven pelo wrapper falhando em rajadas no GitHub Actions | O build não roda no CI | PR #14: cache e tentativas limitadas com código HTTP registrado (validado) |
| R-CI-02 | Dependency review bloqueado | Não há verificação automática de vulnerabilidades nos PRs | D-GOV-02 |
| R-GOV-01 | Branch padrão divergente de `main` | Dependabot e novos PRs apontam para o branch errado | D-GOV-01 e D-GOV-04 |
| R-GOV-02 | Repositório público sem licença | Portfólio sem permissão clara de reutilização | D-GOV-05 |
| R-GOV-03 | Branch padrão com Compose incompatível (PostgreSQL 19 e Kafka 4.4 só no Compose) | Quem clona o repositório pelo branch padrão recebe uma stack que não bate com os testes; volumes do PostgreSQL 18 não abrem no 19 | PEND-GOV-05 e PEND-GOV-01 |
| R-CI-03 | Ações em versões *major* antigas (avisos de depreciação do Node 20) | Quebra futura do CI | Reavaliar os PRs #4, #6, #7 e #9 depois de D-GOV-03 |
| R-01 | Linha de estoque concorrida sob lock pessimista | Throughput no mesmo produto | [Blueprint §24](architecture/phase-0-blueprint.md#24-risks-and-trade-offs) |
| R-02 | Estoque preso enquanto um pagamento está `UNKNOWN` | Disponibilidade de estoque | Reconciliação (Fase 5) |
| R-PLAN-01 | Outbox com lease e fencing no caminho crítico (Fase 2) | Atraso no cronograma | Começar a Fase 2 pelo relay e pela inbox no `messaging-support` |
| R-12 | Hardware pessoal limitado | Demonstração local restrita | Validação e capturas na nuvem |

## 12. Próxima ação

1. **Responsável:** revisar e integrar o **PR #14** (CI) e o PR desta sincronização; ativar o *Dependency graph* (PEND-CI-02); tornar `main` o branch padrão (PEND-GOV-01); decidir PEND-GOV-05 e a licença (PEND-GOV-04).
2. **Claude:** depois do #14 integrado, confirmar um run de push em `main` com o build verde e registrar.
3. **Claude:** com autorização (D-NEXT), iniciar a **Fase 2 — Orders Service**, na ordem da seção [Próximos passos](#próximos-passos-em-ordem-de-prioridade).

## 13. Preparação da documentação e do vídeo

Etapa executada **depois** das fases técnicas, com evidências obtidas no ambiente de nuvem. A demonstração não depende de rodar a stack completa no notebook. Cada explicação precisa corresponder ao código realmente implementado. Nada aqui foi produzido ainda.

| Entregável | Estado | Observação |
|---|---|---|
| Diagrama C4 (contexto e containers) | 🔵 EM ANDAMENTO | Versões de design em [diagrams.md](architecture/diagrams.md); atualizar com o código real |
| Arquitetura dos microsserviços (componentes internos) | 🔵 EM ANDAMENTO | Versão de design; atualizar com classes reais |
| Diagramas de sequência dos três fluxos (sucesso, falha de estoque, falha de pagamento) | 🔵 EM ANDAMENTO | Versões de design |
| Kafka e contratos de eventos | 🔵 EM ANDAMENTO | [event-catalog.md](events/event-catalog.md); faltam exemplos reais capturados |
| Transactional Outbox (diagrama e explicação) | ⚪ NÃO INICIADO | Depende da Fase 2 |
| Transactional Inbox (diagrama e explicação) | ⚪ NÃO INICIADO | Depende das Fases 2–3 |
| Controle de concorrência | ⚪ NÃO INICIADO | Depende da Fase 3 |
| Idempotência (HTTP, consumo, provedor) | ⚪ NÃO INICIADO | Depende das Fases 2–4 |
| Compensações | ⚪ NÃO INICIADO | Depende da Fase 4 |
| Reconciliação | ⚪ NÃO INICIADO | Depende da Fase 5 |
| Observabilidade (traces, logs, métricas) | ⚪ NÃO INICIADO | Depende da Fase 6 |
| Testes de falha demonstráveis | ⚪ NÃO INICIADO | Depende da Fase 5 |
| Evidências reais (capturas, logs e traces sem segredos) | ⚪ NÃO INICIADO | — |
| Explicação das principais classes (com caminho e método) | ⚪ NÃO INICIADO | — |
| Justificativas arquiteturais (ligadas aos ADRs) | 🔵 EM ANDAMENTO | ADRs 001–016 existem; ligar ao código real |
| Trade-offs da coreografia | 🔵 EM ANDAMENTO | [ADR-001](adr/ADR-001-choreographed-saga.md) |
| Comparação com orquestração | ⚪ NÃO INICIADO | Base para o projeto futuro |
| Guia didático em PT-BR (30 tópicos) | ⚪ NÃO INICIADO | — |
| Roteiro técnico detalhado (8–15 min): narração, tempos, telas, classes, eventos, evidências e transições | ⚪ NÃO INICIADO | — |
| Roteiro resumido para o LinkedIn (3–5 min) | ⚪ NÃO INICIADO | — |
| Material visual reutilizável (diagramas exportados) | ⚪ NÃO INICIADO | — |
| Cenários de demonstração reproduzíveis (`scripts/demo-*.sh`) | ⚪ NÃO INICIADO | — |
| Verificação das ferramentas de captura e renderização disponíveis | ⚪ NÃO INICIADO | — |
| Vídeo demonstrativo (MP4), **somente se o ambiente permitir gerar um arquivo real** com demonstrações verificadas | ⚪ NÃO INICIADO | Caso contrário: roteiro, diagramas, capturas reais e plano de gravação |

## 14. Cronograma até 28/02/2027

| Fase | Janela planejada | Dependência | Estado |
|---|---|---|---|
| 0 — System Design | dez/2026 | — | Validada |
| 1 — Foundation | dez/2026 | Fase 0 | Parcial (CI) |
| 2 — Orders | 04/01 – 15/01/2027 | Autorização e D-GOV-03 (recomendado) | Não iniciada |
| 3 — Inventory | 18/01 – 29/01/2027 | Fase 2 (outbox e inbox) | Não iniciada |
| 4 — Payments & Saga | até 29/01/2027 (paralelizável com a 3 a partir do contrato) | Fases 2 e 3 | Não iniciada |
| 5 — Reliability | 01/02 – 10/02/2027 | Fase 4 | Não iniciada |
| 6 — Observability | 08/02 – 17/02/2027 | Fase 4 (pode sobrepor com a 5) | Não iniciada |
| 7 — Revisão & portfólio | 18/02 – 28/02/2027 | Fases 5 e 6 | Não iniciada |
| Documentação didática & vídeo | 22/02 – 28/02/2027 (em paralelo à 7) | Evidências das Fases 4–6 | Não iniciada |

O caminho crítico é Fase 2 → 3 → 4 → 5/6 → 7. As datas são metas, não autorização para relaxar qualidade.

## 15. Como atualizar este checklist

Ao fim de cada fase:

1. Reler o código real.
2. Verificar Git e PRs no GitHub (estado, merges, branch-base).
3. Confirmar o último commit de `main`.
4. Executar os testes.
5. Verificar o CI e registrar os links.
6. Atualizar os estados com a legenda da seção 3.
7. Anexar as evidências.
8. Registrar os problemas encontrados.
9. Registrar os riscos residuais.
10. Atualizar o README (status e roadmap).
11. Atualizar o status dos ADRs.
12. Registrar a próxima fase.
13. Listar as decisões que dependem do responsável.

Nunca atualizar o checklist com base apenas numa resposta textual: sempre consultar o repositório e as evidências.

## 16. Regras permanentes de governança

Estas regras valem para **todas as fases**, da Fase 2 até a entrega final e o material de vídeo.

1. **Checklist contínuo.** Este arquivo é atualizado **durante e ao final de cada fase**, como parte do workflow, sem depender de solicitação. Antes de abrir cada PR, ele precisa refletir exatamente o que foi implementado e o que ficou pendente. Depois de cada merge feito pelo responsável, o estado real do GitHub é registrado na próxima alteração documental.
2. **Workflow obrigatório:** implementar → reler os arquivos reais → buscar referências → revisar como Tech Lead → corrigir → testar → validar → documentar → atualizar o checklist → commit → PR → relatório.
3. **Critérios de revisão:** responsabilidade, coesão, acoplamento, testabilidade, extensibilidade, resiliência, observabilidade, segurança e manutenibilidade.
4. **Um PR por fase.** PRs menores são permitidos quando houver entregas independentes, mantendo um registro claro de que a fase foi concluída. O PR inclui evidências, links e o checklist da seção 16.1.
5. **Nunca fazer merge automaticamente.** O merge é sempre do responsável. Nada de push direto em `main`, e nenhum `git push --force` sem autorização específica.
6. **Branch-base confirmada** antes de abrir cada PR. Se a fase anterior ainda não estiver integrada, a dependência entre PRs fica explícita.
7. **Evidência antes de marcar.** Código escrito não é código funcional; teste existente não é teste executado; PR aberto não é PR integrado. Os seis estados da [seção 3](#3-legenda-de-estados) são os únicos válidos.
8. **Pendências nunca desaparecem.** Toda pendência termina como VALIDADO (com evidência) ou NÃO APLICÁVEL (com justificativa).
9. **CI honesto.** O workflow nunca é alterado para esconder falhas. Verificações de segurança não são desativadas para obter verde, e o CI só é chamado de verde quando **todos** os jobs obrigatórios passam.
10. **Idioma.** Todos os READMEs e a documentação de apresentação ficam em PT-BR. Código, identificadores, pacotes, APIs, eventos e mensagens de commit ficam em inglês (Conventional Commits).
11. **Execução na nuvem.** A validação é feita no Claude Code e no GitHub Actions, sempre indicando onde cada teste rodou. O notebook pessoal não é bloqueio.
12. **README fiel.** Nenhuma funcionalidade planejada aparece como implementada. O README é atualizado a cada fase concluída.

### 16.1. Checklist obrigatório na descrição de cada PR de fase

Marcar somente o que estiver comprovado. Um PR com bloqueio crítico não resolvido não é declarado pronto para merge.

```markdown
- [ ] Objetivo da fase atendido
- [ ] Código revisado após persistência
- [ ] Referências impactadas verificadas
- [ ] Testes unitários executados
- [ ] Testes de integração executados
- [ ] Testes E2E aplicáveis executados
- [ ] Tratamento de erros revisado
- [ ] Segurança revisada
- [ ] Arquitetura revisada
- [ ] Documentação atualizada
- [ ] Checklist mestre atualizado
- [ ] Pendências registradas
- [ ] Tech Lead Review concluído
- [ ] Product Manager Review concluído
- [ ] CI validado ou falha registrada
```

## 17. Registro por fase (20 pontos)

Cada fase iniciada ganha uma coluna, preenchida com evidências. As Fases 3 a 7 recebem a coluna quando forem iniciadas.

| Ponto | Fase 0 | Fase 1 | Fase 2 (preparação) |
|---|---|---|---|
| 1. Planejado | Discovery, produto, arquitetura, contratos, ADRs | Fundação: build, 3 serviços, bancos, Kafka, Compose, testes, CI | Lista da [seção 5 — Fase 2](#fase-2--orders-service--não-iniciada) |
| 2. Iniciado | Sim | Sim | Não (aguarda D-NEXT) |
| 3. Implementado | 26 documentos | Ver [Fase 1](#fase-1--foundation--infrastructure) | — |
| 4. Efetivamente testado | Links, Mermaid e consistência | 70 testes, smoke 27/27, recuperação ao vivo | — |
| 5. Validado | 33/34 itens | 38/41 itens | — |
| 6. Falta implementar | JSON Schemas (PEND-F0-01) | Spring profiles (PEND-F1-01) | Todos os itens |
| 7. Implementado, não validado | — | — | — |
| 8. Problemas identificados | — | Download do Maven no CI; *Dependency graph* desativado | — |
| 9. Correções necessárias | — | PEND-CI-01, PEND-CI-02 | — |
| 10. Débitos técnicos | — | PEND-F1-02, PEND-F1-03, PEND-F1-04, PEND-CI-04 | — |
| 11. Decisões pendentes | — | D-GOV-01 a D-GOV-06 | D-NEXT |
| 12. Testes a criar | — | — | Unitários, integração, concorrência, falha do Kafka, idempotência, E2E-13/14/05/15 |
| 13. Testes a executar | — | Run completo verde no CI (PEND-CI-03) | Todos |
| 14. Evidências | [phase-1.md](testing/evidence/phase-1.md) (Fase 0 validada na mesma sessão) | [phase-1.md](testing/evidence/phase-1.md); runs do CI na [seção 7](#7-quality-gates) | — |
| 15. Commits | `36770fb`…`25bd006` | `4da1db0`…`592c8f1` | — |
| 16. Pull Requests | [#2](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/2) (integrado) | [#1](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/1) (integrado); docs [#12](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/12) (integrado); CI [#14](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/14) (aberto) | PR próprio a abrir |
| 17. GitHub Actions | Não se aplica (só documentação) | `main`: build vermelho (download do Maven). Correção validada no #14 (run [49222564428](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222564428)). *Dependency review* bloqueado. | — |
| 18. Dependências entre fases | — | Fase 0 | Fase 1 integrada (sim); CI estável (recomendado) |
| 19. Riscos para a próxima fase | — | CI sem execução confiável; outbox com lease e fencing no caminho crítico | R-PLAN-01 |
| 20. Próximas tarefas | — | PEND-CI-01, depois PEND-CI-03 | Ver [Próximos passos](#próximos-passos-em-ordem-de-prioridade) |

