# Checklist Mestre — Saga Commerce

> Fonte de verdade do andamento do projeto. Atualizado **somente com base no repositório real e em evidências verificáveis** (commits, PRs, GitHub Actions, testes executados, arquivos). Procedimento de atualização na [seção 15](#15-como-atualizar-este-checklist).

## 1. Identificação

| Campo | Valor |
|---|---|
| Projeto | **Saga Commerce — Distributed Order Processing** |
| Repositório | [GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada) |
| Última atualização | 2027-01-02 (#55 integrado e correção da criação dos tópicos do Kafka) |
| Branch de referência | `main` |
| Commit de referência | [`feb0700`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/feb0700) (`main`: sincronização do README, [#55](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/55), sobre a varredura de dependências, [#54](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/54), sobre a auditoria final, [#53](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/53), sobre a revisão final completa, [#43](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/43), e as atualizações do Dependabot [#46](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/46), [#47](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/47), [#48](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/48), [#49](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/49), [#50](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/50), [#51](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/51) e [#52](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/52); CI de push verde no run [53302723027](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/53302723027)) |
| Branch de trabalho atual | `claude/fix-topic-provisioning-race` (atualizado com `main` `feb0700`): correção da criação dos tópicos do Kafka, [#56](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/56) contra `main` |
| Branch padrão no GitHub | **`main`** (API `default_branch=main`, conferido de novo no início da Fase 5) |
| Status global | **Revisão final integrada em `main`** (550 testes) · **Auditoria final integrada em `main`: 21 defeitos corrigidos, nenhum crítico**, e mais 3 de scripts e de teste na revalidação · **validação final em clone limpo (Linux) aprovada**, 578 testes · E2E **19 de 20** validados + 5 de observabilidade · **`main` protegida** (ruleset `main-protection`, sem bypass) · vídeo legendado produzido, **publicação no README pendente** (upload pelo responsável) |
| Prazo-alvo | **28/02/2027** |
| Regras de governança | [Seção 16 — obrigatórias para todas as fases](#16-regras-permanentes-de-governança) |
| O que falta | [Pendências e próximos passos](#pendências-e-próximos-passos) |

## 2. Resumo executivo

- **Criação dos tópicos do Kafka corrigida** (2027-01-02, PEND-CI-07). Falha intermitente, de efeito baixo nos serviços, que deixou vermelho o CI de um PR só de documentação. Causa reproduzida em broker real (34 falhas em 400; 0 depois), teste de regressão e suíte completa com **578 testes** ([final-audit.md §11](testing/evidence/final-audit.md)).
- **Validação de `main` `74f335c` e README sincronizado** (2027-01-02). Clone limpo, README na ordem, 575 testes, smokes 76/76 e 36/36, falhas reais e consistência final conferida nos três bancos ([final-audit.md §10](testing/evidence/final-audit.md)). No README: baseline no commit validado, uso e códigos de saída da varredura de dependências, tempo até a DLT (130 s a 171 s), cobertura e descrição das CVEs das imagens. Sem mudança de código.
- **Varredura de dependências corrigida** (2027-01-02). `scripts/check-dependency-vulnerabilities.sh` falhava em clone limpo: o módulo irmão `messaging-support` só era encontrado se um `mvn install` anterior o tivesse deixado no repositório local. A revisão achou também quatro situações em que o script responderia "sem vulnerabilidades" sem ter olhado tudo. Corrigido com teste de regressão no CI. Resultado em clone limpo: 156 dependências de *runtime* nos 6 módulos, **0 avisos**. Detalhes em [final-audit.md §9](testing/evidence/final-audit.md).
- **Validação final de `main` `acf048a`** (2027-01-02). Clone limpo com usuário novo e o README na ordem, sem passo manual: 575 testes, smokes 76/76 e 36/36, três desfechos conferidos nos bancos. Só em Linux (PEND-FA-01).
- **PRs #45, #51 e #53: diagnóstico e revalidação** (2027-01-02). Detalhes em [final-audit.md §8](testing/evidence/final-audit.md).
  - [#53](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/53) estava bloqueado por conflito no `pom.xml` com o [#52](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/52) (mesmas linhas) e, antes disso, por uma falha intermitente causada pelo próprio PR (`start-services.sh`, G-1). Conflito resolvido, causa raiz corrigida com teste que falhava sempre, suíte completa no commit `22252a8`.
  - [#51](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/51) (springdoc 3.3.1) já estava integrado. Correção de segurança confirmada sob concorrência: 382 de 28.367 respostas vazavam o `Host` de outro cliente na 3.3.0; 0 na 3.3.1.
  - [#45](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/45) (Jaeger 2.23.0) **não deve ser integrado**: não inicia com a configuração atual e, mesmo corrigida, quebra a busca de traces no Grafana 13.4.1. Mantida a 2.20.0 (PEND-F6-06). **Fechado sem merge** em 2027-01-02, com autorização do responsável; motivo e risco residual registrados no PR.
  - Smoke de observabilidade com **36 checagens**: as duas novas abrem e buscam traces pelo Grafana.
  - Causa de governança: a regra "branch atualizado" da proteção de `main` deixa os outros PRs atrasados a cada merge. Não é defeito; recomenda-se integrar um PR de cada vez.
- **Auditoria final de engenharia e de execução local** (2026-12-31). Base `5c099f1`; um único PR contra `main`. Detalhes, com reprodução, causa, correção e teste de cada defeito, em [final-audit.md](testing/evidence/final-audit.md).
  - Duas instalações do zero (usuário novo, clone do GitHub, `~/.m2` e Docker vazios), com os comandos do README na ordem e sem adaptação.
  - Cinco revisões independentes, a última só sobre as correções (7 achados, também corrigidos). **21 defeitos corrigidos** (2 de severidade alta, ambos de execução local: o README não funcionava no bash do macOS, e os serviços não subiam com o Docker Desktop). Nenhum permite cobrança dupla, venda acima do estoque ou `UNKNOWN` virar recusa.
  - Falhas exercitadas na stack real: Kafka, MySQL, PostgreSQL e telemetria parados, `kill -9` de serviços, reboot, evento duplicado e atrasado, DLT com replay auditado.
  - Gate do clone limpo: **575 testes, 0 falhas** (346 unitários e de arquitetura, 205 de integração, 24 E2E); SpotBugs 0; Spotless ok; smokes **76/76** e **34/34**.
  - Não validado: macOS, Windows/WSL e uma máquina de 4 GB de verdade (PEND-FA-01).
- **Revisão final, PR 3: apresentação do portfólio** (2026-12-15). Um único PR contra `main`, sem mudança de comportamento.
  - README reescrito por **capacidades**, sem a narrativa de fases: resumo de 30 segundos, guia para recrutadores e Tech Leads, arquitetura (SVG gerado por código), coreografia × orquestração, os três desfechos em diagramas de sequência, confiabilidade, observabilidade com 4 capturas reais, testes e medições vinculados ao commit, guia de execução verificado e roadmap visual sem percentuais.
  - `scripts/demo-saga-flows.sh` demonstra e confere os três desfechos; roteiros de vídeo de 3–4 e 10–15 min em [roteiros-video.md](presentation/roteiros-video.md). O vídeo **não** foi gravado.
  - Marcadores de fase retirados dos materiais públicos (READMEs, guias, comentários e mensagens do smoke); registros históricos preservados.
- **Revisão final, PR 2: segurança, arquitetura, performance e SLOs** (2026-12-15). Validada no Claude Code; um único PR contra `main`. Detalhes em [final-review-pr2.md](testing/evidence/final-review-pr2.md).
  - Três revisões independentes (A: segurança; B: arquitetura; C: performance e alertas) e triagem própria. **Corrigidos com teste de regressão:** porta de gerenciamento e API em loopback (PEND-F6-03), limite de corpo (413), *grants* MySQL sem curinga, mensagens do provedor sanitizadas, valor conferido na consulta de status, *checkpoint* da conferência com *settle lag*, replay só para o tópico de origem, CI endurecido, `snappy-java` e `lz4-java` corrigidos, INV-14, ArchUnit dos *listeners* e do `ops-cli`, contratos do lado consumidor no Orders.
  - **Alertas e SLOs** (PEND-F6-04, PEND-F7-01): SLIs, *burn rate*, 37 regras com testes `promtool` no CI ([slos.md](operations/slos.md)); disparo e recuperação observados na stack real.
  - **Performance medida** (PEND-F2-06, F3-06, F4-04): [performance-baseline.md](testing/evidence/performance-baseline.md). A medição achou o worker de pagamento limitando a saga a ~10/s (p95 de 66 s caiu para 2,1 s a 20 pedidos/s), a idade do outbox superestimada e o Jaeger morto por OOM; os três foram corrigidos.
  - Gate `ba06cf6`: 550 testes (+38), 0 falhas; SpotBugs 0; Spotless ok.
- **Revisão final, PR 1: correções e estabilização** (2026-12-15). Validada no Claude Code e aberta contra `main`. Detalhes em [final-review-pr1.md](testing/evidence/final-review-pr1.md).
  - Duas revisões independentes (só leitura) e triagem própria: **9 achados confirmados**, nenhum crítico ou alto. Os 6 de código e os 3 de teste foram corrigidos com teste de regressão; os 3 de alertas (F1 a F3) ficaram para a PR 2.
    - M1: relay estacionava evento depois de uma queda longa do broker.
    - M2: reconciliação do Orders segurava *locks* de todos os candidatos; medido 100 linhas devolvidas e 2.881 travadas.
    - L3: violação de integridade retentada e oferecida para replay.
    - F5: métricas do lote perdidas.
    - F6: `ops-cli` ignorava opções digitadas errado.
    - F9: *attempt* sem resultado.
    - F4 e F7: asserções verdadeiras por construção.
    - F8: *retry* do smoke.
  - **Pendências resolvidas:**
    - PEND-AUD-01: pagamento `PROCESSING` retomado para sempre → `UNKNOWN` com revisão manual e reconciliação pela mesma chave.
    - PEND-F5-01: conferência incremental, que também corrige a inanição além de 200 pagamentos.
    - E2E-15: teste único, sem *failpoint* em produção.
    - PEND-F1-03: falha rápida sem senha; a causa foi provada, o *binder* deixa o *placeholder* literal.
    - PEND-F1-04: *helpers* consolidados por módulo.
    - PEND-F6-02: `traceId` no RFC 9457 dos três serviços.
    - PEND-F6-08: appender de logs testado no CI.
  - Gate: `./mvnw clean verify` no commit `09ee230` (*worktree* limpo, término 2026-12-15T10:04:09Z): **512 testes, 0 falhas** (296 unitários e de arquitetura + 192 de integração + 24 E2E), SpotBugs 0, Spotless ok; smoke funcional **70/70** e de observabilidade **33/33** com os *jars* desse gate. Vermelho antes da correção: PEND-AUD-01 (2 testes), M1 e L3.
  - Migrations novas: orders 0007, inventory 0008, payments 0008 e 0009.
- **Fase 6 integrada em `main` pelo [#40](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/40)** (verificação pós-merge, 2026-12-15). Detalhes em [phase-6.md §9](testing/evidence/phase-6.md#10-verificação-depois-do-merge-main-db544e5).
  - Merge `db544e5` em 08:48:33Z pelo responsável, depois dos 4 checks verdes no head `0df688a` (runs [49494672223](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49494672223) e [49494776209](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49494776209)). A árvore de `db544e5` é idêntica à do head do PR (`git diff 0df688a db544e5` vazio).
  - CI de push de `main`: run [49501058071](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49501058071) **verde** (build, integração com o E2E e gitleaks; término 09:05:34Z; mesmas contagens do gate: 278 unitários + 186 de integração + 23 E2E, SpotBugs 0).
  - Gate repetido no código integrado (*worktree* limpo de `db544e5`): **487 testes, 0 falhas** (98+77+59+38+6 unitários e de arquitetura; 57+39+55+29+6 de integração; 23 E2E, com os 5 do `SagaObservabilityIT`); SpotBugs 0 nos 6 módulos; Spotless ok; BUILD SUCCESS em 15:21 (término 2026-12-15T09:06:34Z).
  - Configurações conferidas com os próprios binários: `otelcol validate`, `promtool check rules/config` (14 regras), `loki -verify-config`, `docker compose config` dos perfis `core` e `observability`; os 4 dashboards são JSON válidos e o `generate_dashboards.py` os reproduz byte a byte.
  - Achados da verificação: o appender OTel/Logback (`2.34.0-alpha`) está alinhado com o OTel 1.68.0 do Boot e é a versão mais recente publicada, mas **só o smoke de observabilidade o exercita** (nenhum teste no CI): nova PEND-F6-08. O comentário do `pom.xml` sobre o sufixo `-alpha` estava impreciso e foi corrigido. Registros desatualizados no README, no checklist e no prompt de continuidade foram corrigidos.
  - **Fase 7 planejada** com escopo fechado e critérios de aceite (seção 5). Não iniciada.
- **Fase 6 (Observability Engineering) — implementada e validada no Claude Code (2026-12-15); integrada pelo [#40](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/40).** Detalhes em [phase-6.md](testing/evidence/phase-6.md), [observability.md](operations/observability.md) e [ADR-010](adr/ADR-010-distributed-observability.md).
  - Pré-condições: `main` = `0bf5a4a` (#39), CI verde; proteção de `main` **ativa** (ruleset `main-protection`, 4 checks, sem bypass — mais restritiva que a proposta, nada reconfigurado).
  - **Um trace por pedido** nos três serviços, atravessando o outbox (contexto gravado com o fato, relay publicando num span filho), o Kafka, o worker de pagamentos (`payments.traceparent`) e até o replay de DLT. Logs JSON com MDC no Loki; métricas com histogramas p50/p95 no Prometheus, sem labels de alta cardinalidade; 4 dashboards e 14 alertas; perfil Compose `observability` separado.
  - Evidência real: traces dos fluxos A, B, C e da falha prolongada D (37 spans, 1 raiz, 0 órfãos, DLT e replay no mesmo trace), 61/63 consultas dos dashboards com dados, 13 capturas.
  - Gate: `./mvnw clean verify` **487 testes, 0 falhas** (278 + 186 + 23 E2E), SpotBugs 0; smoke de observabilidade **33/33**; smoke funcional **70/70**; `promtool`, `shellcheck`, `actionlint`, gitleaks ok.
  - Defeitos: 8 durante a fase (F6-D01 a D08: relay bloqueado pelo *cluster id*, Jaeger 2.23 incompatível com o Grafana, Grafana morto por OOM, histogramas faltando, métricas do Collector, entre outros) e 6 achados da **revisão independente** (R6-01 a R6-06; 1 médio), todos corrigidos ou cobertos por teste.
  - CI do PR: os 4 checks verdes no head `0df688a` (PEND-F6-01 ✅).
- **Registro do [#38](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/38) em `main`** (antes da Fase 6, conferido em 2026-12-15):
  - `main` = `3672149`, merge do #38 em 04:42:21Z. Ele foi integrado antes do fim do job de integração do PR; o run do PR [49464006426](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49464006426) e o *Dependency review* [49464006563](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49464006563) terminaram depois com os 4 checks verdes.
  - **A baseline atual é 426 testes**, conferida nos logs do run de push de `main` [49465146514](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49465146514): 62+74+59+33+6 unitários, 49+38+54+27+6 de integração e 18 E2E, todos verdes, SpotBugs 0. A contagem de 418 descreve a baseline anterior (`a1a4bd6` e o gate da Fase 5 em `8af2ab3`) e fica só nesses registros históricos.
  - **#27:** fechado sem merge desde 03:26:04Z. Nada a fazer.
  - **Proteção de `main`: não está ativa.** A API responde 404 para a proteção de branch, o ruleset `prr` está `disabled`, e `rules/branches/main` não retorna nenhuma regra. A configuração está pronta para importar (PEND-GOV-06).

- **Auditoria geral de `main` (2026-12-15)**, motivada pelos merges feitos durante o CI das Fases 2 a 5. Detalhes em [audit-2026-12-15.md](testing/evidence/audit-2026-12-15.md).
  - **Nenhuma implementação válida ficou fora de `main`**, conferido por conteúdo: o `67d1edd` entrou como `f42e981` com patch idêntico; as correções do [#27](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/27) estão em `main` ou foram substituídas de propósito, e o #27 foi **fechado sem merge**.
  - **Baseline `a1a4bd6`:** 418 testes verdes num *worktree* limpo; os quatro merges antecipados (13–19 s depois do início do CI) não deixaram regressão.
  - **Revisão independente:** nenhum defeito crítico ou alto. Corrigidos com teste vermelho → verde: D2 e D3 (anomalias classificadas como `NO_OP` no `Order`), D4 (retenção da Inbox no Orders e no Payments), D6 (portão de prontidão do replay). D1 e D5 eram desvios de documentação. Também corrigidos: 3 SC2337 nos scripts e a brecha do `Dependency review` pulado no push.
  - **Integrada em `main` pelo #38** (merge `3672149`).
  - **E2E:** entraram E2E-06 (os 8 grupos reconsumindo tudo, também **sem a Inbox**), E2E-18 (compensação com o Kafka fora) e E2E-19 (duas JVMs do Payments). Gate: `./mvnw clean verify` no branch da auditoria: **426 testes, 0 falhas** (234 unitários e de arquitetura + 174 de integração + 18 E2E), SpotBugs 0, Spotless ok. O único arquivo alterado depois (`ReliabilityIT`, `0d2bf3a`) foi validado rodando de novo o módulo E2E inteiro: 18/18, BUILD SUCCESS às 04:05:57Z.
  - **Proteção de `main`:** preparada e validada, mas o proxy da sessão recusou a escrita (HTTP 403). O responsável aplica pelo [procedimento](operations/main-protection.md).
- **Fase 5 (Reliability Engineering) — validada e integrada em `main` pelo [#37](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/37)** (merge `a1a4bd6` em 2026-12-15T02:42:09Z; run de PR [49448894094](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49448894094) com os 4 jobs verdes, terminado às 02:57:19Z, depois do merge; push de `main` verde em [49448944418](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49448944418)). Detalhes em [phase-5.md](testing/evidence/phase-5.md), [runbook](operations/dlt-runbook.md) e [ADR-017](adr/ADR-017-dlt-replay-operations.md).
  - Pré-condições confirmadas: `main` = `4c6d6d6` (#35 e #36 integrados; CI de push verde no run [49431538230](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49431538230), o que encerra o vermelho por 429 de `cf248f0`); regressão da Fase 4 em `main`: 393 testes verdes no Claude Code.
  - **A lacuna dos ~91 s está demonstrada e tratada sem aumentar retries:** depois de 8 entregas (1+2+4+8+16+30+30 s), a mensagem vai para a DLT e **continua lá** quando o banco volta. A recuperação é o replay **manual e auditado** pelo `ops-cli` (só erro `TECHNICAL`, até 3 replays, portão de prontidão, operador e motivo obrigatórios, auditoria em `saga.ops.dlt-replays`, replay em dúvida resolvido pelo tópico original). Não existe reprocessamento automático, e a documentação não diz que existe.
  - Reconciliação local nos três serviços que **só diagnostica** (`stalled_since`, reservas antigas e INV-13, `UNKNOWN`, revisão manual, atrasos, *leases* vencidos e divergência com o provedor), sem orquestrador e sem chamadas entre serviços. Nada é cancelado, liberado ou recusado por tempo.
  - Purga segura do outbox (só `SENT` com mais de 7 dias), reenfileiramento de `PARKED` por script, limites de tempo no banco (`socketTimeout`, validação de 2 s), pool de 4 threads para os jobs agendados e *gauges* de backlog, DLT e reconciliação (expostos por Prometheus na Fase 6).
  - **Injeção de falhas real** (`ReliabilityIT`, 6 cenários com os três jars, MySQL, PostgreSQL e Kafka): queda do PostgreSQL além do retry, evento inválido, Kafka fora, MySQL fora, `kill -9` do Inventory e do Payments, e Inventory fora durante a compensação.
  - Gate: `./mvnw clean verify` no commit `8af2ab3`: **418 testes, 0 falhas** (230 unitários e de arquitetura + 173 de integração + 15 E2E), SpotBugs 0, Spotless ok, BUILD SUCCESS em 12:36 (término 2026-12-15T02:20:10Z). Depois dele entrou só o `f439ef5` (log do `ops-cli`, verificação do smoke e documentação), validado pelo módulo `ops-cli` (6 + 6, SpotBugs 0) e pelo smoke; smoke **70/70** (stack Compose com volumes novos, 2026-12-15T02:23Z; repetido com 70/70 depois da demonstração); demonstração com a política de produção em 171 s até a DLT, replay auditado, pedido `CONFIRMED`, segundo replay sem efeito.
  - Defeitos: 3 durante a fase (F5-D01 a D03) e 13 achados da **revisão independente** (R5-01 a R5-13; 1 alto), 12 corrigidos ou mitigados com teste e 1 registrado (PEND-F5-01). Nenhum caminho de efeito de negócio duplicado foi encontrado.
- **Fase 4 (Payments e saga completa) — implementada, validada e integrada em `main` pelo [#35](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/35)** (aberto e integrado pelo responsável em 2026-12-15T00:12:42Z/00:13:00Z, head `f2e94c8`, merge `cf248f0`). O merge aconteceu antes de o CI do PR terminar; o run de PR [49426917991](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49426917991) terminou depois com **os 4 jobs verdes**, incluindo o *Dependency review*. Detalhes em [phase-4.md](testing/evidence/phase-4.md) e [payments-service.md](architecture/payments-service.md).
  - Pré-condições confirmadas: `main` = `2eb811a` (#34 integrado com os 9 commits da Fase 3; CI do PR com os 4 jobs verdes no run [49411281626](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49411281626); push de `main` verde no [49411330138](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49411330138)); branch padrão `main`; único PR aberto: #27.
  - Entregas: **Payments** (aggregate com `UNKNOWN`, worker em duas etapas com lease e *fencing*, provedor simulado determinístico, reconciliação por consulta, outbox de `payments.*`); **Orders** consome os 4 resultados da saga com Inbox e lock de linha e publica `orders.confirmed`; **perfis `demo` e `test`** (Swagger e cenários de falha fora da configuração base); módulo **`e2e-tests`** com os 3 jars reais.
  - **Os três fluxos de negócio validados de ponta a ponta** (E2E-01, 02 e 03), com estados e saldos consistentes nos três bancos, cadeia de eventos no Kafka, Inbox e Outbox.
  - Gate local: `./mvnw clean verify` com **393 testes, 0 falhas** (224 + 160 + 9 E2E), SpotBugs 0, Spotless ok; smoke **68/68** com volumes novos; CI do branch no mesmo commit (`f2e94c8`) **verde** em build, integração (com o E2E) e gitleaks ([49425382626](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49425382626), attempt 2).
  - Defeitos: 4 durante a fase (F4-D01 a D04) e 13 achados da **revisão independente** (R4-01 a R4-13), todos corrigidos com teste. Nenhum crítico ou alto. Incidentes de CI no branch: uma falha **real** de formatação (pega pelo Spotless, corrigida no `f2e94c8`) e uma falha **transitória** do Maven Central na resolução do POM pai (reexecutada, PEND-CI-06).
  - **CI de push de `main` em `cf248f0` vermelho (resolvido: `main` verde em `4c6d6d6`, run [49431538230](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49431538230), depois do #36)** ([49426960539](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49426960539), attempts 1 e 2): o Maven Central respondeu **HTTP 429** a todas as tentativas de baixar o POM pai. Causa raiz: o cache do repositório Maven do CI é indexado pelo hash dos POMs e não tem *fallback*; como a Fase 4 mudou os POMs, todo run começa frio ("maven cache is not found") e baixa tudo. O mesmo código passou no CI do PR e do branch. Correção no PR de registro (cache com *fallback*); **nenhum check foi desligado** (PEND-CI-06).
  - O commit final de registro da fase (`67d1edd`) não entrou no #35; foi trazido para o PR de registro, sem force push.
- **Fase 3 integrada em `main`:** [#34](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/34) integrado pelo responsável em 2026-12-14T22:41:15Z (merge `2eb811a`), com os 4 jobs do PR verdes no head `971bf53`. **PEND-F3-01 resolvido.**
- **Fase 3 (Inventory Service) — implementada e validada no ambiente de nuvem (2026-12-14); integrada pelo #34 (ver acima).** Detalhes em [phase-3.md](testing/evidence/phase-3.md) e [inventory-service.md](architecture/inventory-service.md).
  - Pré-condições confirmadas: `main` = `f2161fc` (#33 integrado), CI de push verde ([49286380936](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49286380936)), `clean verify` da Fase 2 íntegro (177 testes). O branch padrão ainda era o antigo e o responsável autorizou seguir com o PR explicitamente contra `main`; às 22:29Z o padrão **já era `main`**.
  - Entregas: domínio (`Product`, `StockLevel`, `StockReservation`, `ReservationPolicy`); migrations 0003–0006; consumo de `orders.created`, `orders.confirmed` e `payments.denied` com **Transactional Inbox** genérica (`JdbcInbox`, no `messaging-support`); **lock pessimista** com `lock_timeout` de 2s; **Outbox** com `inventory.reserved`, `inventory.insufficient-stock` e `inventory.released`; **retry bloqueante e DLT** por assinatura; API REST de catálogo, saldos, ajustes idempotentes e leitura de reservas; 5 JSON Schemas novos.
  - Gate local: `./mvnw clean verify` com **315 testes, 0 falhas** (182 + 133), SpotBugs 0, Spotless ok; smoke **48/48** (14 checks novos: Orders → Kafka → Inventory na stack real).
  - Concorrência real: 12 threads pelo último item → 1 reserva; 20 threads em 5 unidades → sem overselling; 8 entregas simultâneas do mesmo evento → 1 efeito (regressão do I1); confirmação × liberação → exatamente uma.
  - Defeitos encontrados e corrigidos: 5 durante a implementação (F3-D01 a D05, entre eles um `CHECK` que aceitava `NULL` e o 55P03 sem tradução) e 10 achados da **revisão independente** corrigidos ou cobertos por teste (R3-01 a R3-11); 3 riscos baixos aceitos e documentados. Nenhum crítico ou alto.
  - **Não validado ainda:** a saga de ponta a ponta (E2E-01/02/03), que depende do Payments e dos consumers do Orders (Fase 4); o CI do PR da Fase 3.
- **Auditoria final (2026-12-14, ~11:52Z), depois das mudanças de configuração do responsável:** detalhes na [seção 18.7](#187-auditoria-final-depois-das-mudanças-de-configuração-2026-12-14-1152z).
  - *Dependency graph* **ativo** (SBOM com 46 pacotes). Os jobs de *Dependency review* que tinham falhado só por isso foram reexecutados e passaram: runs de PR [49245885012](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49245885012) (#29), [49239400436](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49239400436) (#21) e [49240954681](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49240954681) (#22), todos com os 4 jobs verdes. **PEND-CI-02 e PEND-CI-03 resolvidos.**
  - `main` = `c4b41e3`, com #23, #24, #29 e #22 integrados entre 11:42Z e 11:45Z. CI de push em `c4b41e3` ([49278766443](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49278766443)): gitleaks, build e integração verdes. Os runs intermediários de `da4d4c4`, `7311834` e `37e3a2b` foram **cancelados por concorrência** (substituídos pelo seguinte), não falharam.
  - **Branch padrão continua `claude/inspiring-tesla-28d0jj`** (PEND-GOV-01): é o único bloqueio de governança que impede começar a Fase 3 com segurança.
  - #28 e #30 foram integrados no branch antigo (11:46Z); o #21 foi movido automaticamente para o branch antigo (*automatic_base_change*, 11:46:21Z) e **integrado lá** (11:47:35Z); o #27 teve a base trocada para `main` (11:46:45Z), em conflito e com código superado.
  - **A causa raiz se repetiu às 12:00Z:** o [#32](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/32) foi aberto pela interface a partir de `claude/governance-final-audit` com a base sugerida (o branch antigo) e integrado em 14 s. O mesmo conteúdo segue para `main` pelo [#33](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/33).
- **Diagnóstico de governança do GitHub (2026-12-14):** matriz de todos os PRs abertos, causa raiz dos bloqueios, ações do proprietário e conformidade arquitetural na [seção 18](#18-diagnóstico-de-governança-do-github-2026-12-14-0830z). **Resumo: nenhum bloqueio de código. Os bloqueios restantes são de configuração do repositório** (branch padrão, *Dependency graph*, proteção de `main`) e três PRs com base no branch antigo (#27, #28, #30).
- **`main` (`1aa3e65`)** contém as Fases 0, 1 e 2 e **todas as correções da revisão independente**. Linha do tempo de 2026-12-14:
  - 07:02Z: [#17](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/17) integrado com o head `3654fa9`, antes das correções;
  - 07:54Z: [#19](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/19), aberto pelo responsável, integrou o branch de correções no **branch antigo** (destino errado);
  - 08:04Z: [#20](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/20) (`actions/checkout` 5→7);
  - 08:05Z: **[#26](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/26) consolidou as correções em `main`**. Os 13 commits (os 11 do #19 mais o `9c3c3f8` e o `a41fdcb`) são ancestrais de `main`, confirmado com `git merge-base --is-ancestor`;
  - 08:06Z: [#25](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/25) (Maven 3.10.3).
  Por isso **nenhum PR de consolidação de código foi necessário**: só este registro. Nada do branch antigo entrou em `main` (imagens continuam 8.4.13/18.7/4.3.2).
- **CI de `main`:** push de `1aa3e65` ([run 49241068446](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49241068446)): gitleaks, build (Spotless + SpotBugs 0 + 102 testes) e integração (177 testes, Maven 3.10.3) verdes, artefatos de testes e cobertura publicados. O *Dependency review* só roda em PRs e continua falhando porque o *Dependency graph* está desativado (PEND-CI-02); por isso o CI não é chamado de totalmente verde. O #26 foi integrado **antes** de o próprio CI de PR terminar (build verde, integração em andamento): a evidência válida é o run de `main` e o gate local abaixo.
- **Fase 2 (Orders Service): integrada e consolidada em `main`.** O código efetivo de `main` foi verificado de novo nesta rodada.
  - Gate local no SHA efetivo de `main` (`1aa3e65`, Maven 3.10.3, término 2026-12-14T08:11:36Z, Claude Code): **177 testes, 0 falhas** (102 unitários/arquitetura + 75 integração), **SpotBugs 0 achados**, Spotless sem violações, JaCoCo gerado; smoke **34/34**.
  - A **revisão independente** encontrou 3 defeitos médios (M1, M2, M3) e 6 baixos; **8 testes falharam** contra o código do #17 e passam depois das correções; o agendador agora para de forma visível em erros fatais da JVM (sem `catch (Throwable)`) ([phase-2.md §7](testing/evidence/phase-2.md#7-revisão-independente-e-segunda-rodada-de-correções)).
  - Novos gates no `verify`: Spotless (formatação), SpotBugs (análise estática) e JaCoCo (cobertura informativa).
  - Entregas: aggregate `Order` com máquina de estados; `POST`/`GET /api/v1/orders` com idempotência durável (replay, 409, concorrência); `orders.created` v1 publicado via Transactional Outbox com lease e fencing; JSON Schema do evento.
  - Defeitos corrigidos: 6 na primeira entrega ([phase-2.md §5](testing/evidence/phase-2.md#5-defeitos-encontrados-e-corrigidos-durante-a-fase)), 8 na revisão independente (R2-01 a R2-08) + 1 fraqueza de teste (R2-09), 3 defeitos reais entre os 13 alertas do SpotBugs (e 1 risco de manutenção) e 1 de documentação (smoke relatado como 35/35; são 34 verificações, F2-D07).
- **Branch padrão divergente (crítico):** `claude/inspiring-tesla-28d0jj` recebeu os **8** PRs do Dependabot (#4–#11), o #13 e merges de `main` (#16, #18). Tem Compose com MySQL 26.10, PostgreSQL 19.0 e Kafka 4.4.0 contra testes em 8.4.13/18.7/4.3.2, e o CI está vermelho ([run 49235682263](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49235682263) em `f6006fc`). Nada disso está em `main` (PEND-GOV-05).
- **Próxima fase técnica:** Fase 3 (Inventory), depois da revisão e do merge da Fase 2, e com a sua autorização.

## Pendências e próximos passos

> Nenhuma pendência é excluída: quando for resolvida, muda de estado e ganha a evidência. Quando for descartada, vira **NÃO APLICÁVEL** com a justificativa. IDs são estáveis.

### A. Pendências críticas

| ID | Tarefa | Prioridade | Responsável | Fase | Motivo | Status | Evidência | Próxima ação |
|---|---|---|---|---|---|---|---|---|
| PEND-CI-01 | Corrigir o download do Maven pelo wrapper no GitHub Actions | Crítica | CI / build | 1 | Falhas em todos os runs da janela de ~05:13–05:40 e de novo às ~05:50 (run [49222485897](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222485897)) | ✅ VALIDADO e **integrado** ([PR #14](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/14), merge `f6f943e` em 2026-12-14T06:06:07Z) | Push em `main` `401aed1`: [49224531762](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49224531762), success em build, integração e gitleaks | Nenhuma; acompanhar os próximos runs |
| PEND-CI-02 | Ativar o *Dependency graph* para o *Dependency review* funcionar | Crítica | Repositório (configuração) | 1 | O check obrigatório falha com 403 (*Forbidden*); o endpoint SBOM responde 404 (verificado de novo em 2026-12-14 ~06:45Z) | ✅ VALIDADO: *Dependency graph* ativado pelo responsável; SBOM com 46 pacotes (~11:52Z); *Dependency review* verde nas reexecuções [49245885012](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49245885012), [49239400436](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49239400436) e [49240954681](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49240954681) | Antes: job *Dependency review* no run de PR [49225501395](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49225501395) e em todos os anteriores | Nenhuma; manter o check obrigatório |
| PEND-CI-03 | Obter um run completo verde (todos os jobs obrigatórios) | Crítica | CI | 1 | Sem um run verde não há garantia contínua de regressão | ✅ VALIDADO: primeiros runs de PR com **todos os 4 jobs verdes**: [49245885012](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49245885012) (#29, head `cb64cd8`), [49239400436](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49239400436) (#21) e [49240954681](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49240954681) (#22); push de `main` `c4b41e3` verde ([49278766443](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49278766443)) | Antes: push em `main` verde em todos os jobs de push ([49224531762](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49224531762)); nos PRs, só o *Dependency review* falha | Manter verde; proteger `main` com esses checks (PEND-GOV-06) |
| PEND-DOM-01 | Implementar Orders (Fase 2), Inventory (Fase 3) e Payments mais a saga completa (Fase 4) | Crítica | Os três serviços | 2–4 | As regras de negócio, a consistência e as compensações | ✅ VALIDADO: as três fases em `main` (Fase 4 pelo [#35](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/35), CI do PR com os 4 jobs verdes) | [phase-2.md](testing/evidence/phase-2.md), [phase-3.md](testing/evidence/phase-3.md), [phase-4.md](testing/evidence/phase-4.md) | Nenhuma |
| PEND-TEST-01 | Implementar e executar os cenários E2E-01 a E2E-19 | Crítica | Serviços e módulo `e2e-tests` | 2–5, revisão final | Critério global de qualidade | ✅ VALIDADO no Claude Code (revisão final, PR 1): **19 de 20** (E2E-01 a 19); E2E-20 não se aplica | [E2E_SCENARIOS.md](testing/E2E_SCENARIOS.md), [final-review-pr1.md](testing/evidence/final-review-pr1.md) | Confirmar no CI do PR e depois do merge |
| PEND-GOV-05 | Resolver a divergência entre `main` e o branch padrão `claude/inspiring-tesla-28d0jj` | Crítica | Repositório e infraestrutura | Governança | O branch padrão tinha Compose incompatível com os testes (`mysql:26.10.0.1`, `postgres:19.0`, `apache/kafka:4.4.0`) | ✅ VALIDADO (causa resolvida, 2026-12-15): o branch padrão é `main` desde 2026-12-14 (PEND-GOV-01), então quem clona recebe a stack testada. O branch antigo (`30fae09`) ficou só como histórico, com CI vermelho na guarda de tags; nada nele falta em `main` (auditoria geral, conferido por conteúdo). Apagá-lo é a PEND-GOV-07 | API `default_branch=main`; [auditoria](testing/evidence/audit-2026-12-15.md) | PEND-GOV-07 |

### B. Pendências importantes

| ID | Tarefa | Prioridade | Responsável | Fase | Motivo | Status | Evidência | Próxima ação |
|---|---|---|---|---|---|---|---|---|
| PEND-GOV-01 | Trocar o branch padrão para `main` | **Crítica** (era Alta) | Repositório | Governança | **Causa raiz de PRs com destino errado:** a interface do GitHub sugere o branch padrão como base; assim o [#19](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/19), o [#28](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/28) e o [#32](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/32) foram abertos contra o branch antigo. O Dependabot também lê a configuração do branch padrão. | ✅ VALIDADO: o responsável trocou o branch padrão; a API responde `default_branch=main` (2026-12-14T22:29:55Z). Às 16:12Z ainda era o antigo | API `repos/.../` → `default_branch: main` | Nenhuma; apagar o branch antigo quando quiser (D-GOV-01) |
| PEND-GOV-02 | Ajustar o `.github/dependabot.yml` (`target-branch: main`; só *patches* das imagens de banco e do Kafka) | Média | CI | Governança | Causa raiz das falhas dos PRs #4–#11: miravam o branch antigo, e bumps de imagem só no Compose reprovam a guarda de tags por desenho | ✅ VALIDADO: a configuração chegou ao branch padrão pelo [#19](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/19) (07:54Z), e os PRs seguintes do Dependabot (#20–#25) **miram `main`**, sem propostas de *major/minor* de MySQL, PostgreSQL ou Kafka | `.github/dependabot.yml`; PRs #20–#25 | Em `main` desde o [PR #26](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/26) |
| PEND-GOV-03 | Decidir os PRs do Dependabot | Média | CI e infraestrutura | Governança | Atualizações pendentes | ✅ VALIDADO: #20, #22, #23, #24 e #25 integrados em `main`; `actions/cache@v6` (#21) chegou a `main` pelo [#33](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/33) (12:29Z); #4–#11 só no branch antigo (decididos em PEND-GOV-05) | Seções 9.2 e 9.3 | Nenhuma; novos PRs do Dependabot agora miram `main` por padrão |
| PEND-GOV-04 | Definir a licença do repositório | Média | Repositório | Governança | Repositório público sem `LICENSE` | 🔴 BLOQUEADO (decisão do responsável). Comparação MIT × Apache-2.0 em [phase-5.md §10](testing/evidence/phase-5.md#10-licença-mit--apache-20-decisão-pendente) | — | Escolher MIT ou Apache-2.0 |
| PEND-F0-01 | Criar JSON Schemas versionados dos 7 eventos (`contracts/events/`) e os testes de contrato | Alta | Contratos | 2–4 | ADR-013: contrato verificável sem Schema Registry | ✅ VALIDADO (Fase 4): **7 de 7 schemas**, todos validados contra a mensagem real produzida e na cadeia de ponta a ponta | [contracts/README.md](../contracts/README.md), `PaymentEventContractTest`, `OrderSagaEventsIT`, `SagaFlowsIT.assertCausalChain` | Nenhuma; evolução pelo ADR-013 |
| PEND-F1-01 | Spring profiles (`test`, `demo`) | Média | Serviços | 4 | D11: cenários do simulador só nos perfis `demo` e `test`; também desligar o Swagger fora de `demo` (PEND-F2-03) | ✅ VALIDADO (Fase 4): `application-demo.yml` nos três serviços; `application-test.yml` só no classpath de teste; cenários do simulador **impedem a inicialização** fora de `demo`/`test`; `start-services.sh` usa `demo` por padrão | `SimulatorProfileGuardTest`, `*FoundationIT.apiDocsAreOffOutsideTheDemoProfile`, smoke | Nenhuma |
| PEND-F1-02 | Remover `allowEmptyShould(true)` das regras ArchUnit | Média | Os três serviços | 2–4 | As camadas estavam vazias na Fase 1 | ✅ VALIDADO (Fase 4): Orders, Inventory e **Payments** sem `allowEmptyShould` | `payments-service/.../HexagonalArchitectureTest` (5 regras, passando) | Nenhuma |
| PEND-F1-03 | Falha rápida e clara quando a senha do banco não estiver definida | Média | Serviços | Revisão final | Antes o erro aparecia como "Access denied" | ✅ VALIDADO no Claude Code (PR 1): a causa foi provada por teste (o *binder* do Boot deixa `${ORDERS_DB_PASSWORD}` literal como senha). `DatabaseCredentialsGuard` barra o pool antes de conectar, sem imprimir o valor; *jar* real testado com a variável ausente e vazia | `DatabaseCredentialsGuardTest`; [final-review-pr1.md](testing/evidence/final-review-pr1.md); commit `975a227` | — |
| PEND-F1-04 | Reduzir a duplicação dos helpers de teste (`bytes(UUID)`, consumo filtrado do Kafka, `RestClient` sem exceção) | Baixa | Testes | Revisão final | ~150 linhas repetidas | ✅ VALIDADO (PR 1), com decisão registrada: *codec* `BINARY(16)` único por módulo (`BinaryUuids` no Orders; classe base no Payments e no E2E). **Sem** módulo `test-support` entre serviços: acoplaria testes de serviços independentes por causa de *helpers* de duas linhas. Os leitores Kafka têm semânticas diferentes por teste e ficam locais | Commits `cfd6dae`, `1557dc5` | — |
| PEND-CI-04 | Atualizar ações com o aviso de depreciação do Node 20 (`upload-artifact@v4`, `dependency-review-action@v4`) | Média | CI | Governança | Risco de quebra futura | ✅ VALIDADO: `main` usa `checkout@v7`, `setup-java@v6`, `upload-artifact@v7`, `dependency-review-action@v5` e `actions/cache@v6` (#33); CI verde em todos os runs de `main` desde então | Runs de push de `main` (o último: [49501058071](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49501058071)) | — |
| PEND-OBS-01 | Stack de observabilidade (OTel, Jaeger, Loki, Prometheus, Grafana) | Alta | Plataforma | 6 | NFR-05 e demonstração | ✅ VALIDADO no Claude Code (Fase 6): perfil Compose `observability`, traces dos três fluxos no Jaeger, logs no Loki, métricas no Prometheus, 4 dashboards e 14 alertas, todos com dados reais (as regras foram substituídas na revisão final, PR 2: 37 regras, [slos.md](operations/slos.md)). Integração: PR da Fase 6 | [observability.md](operations/observability.md), [phase-6.md](testing/evidence/phase-6.md), `scripts/observability-smoke.sh`, `SagaObservabilityIT` | Revisão e merge do PR da Fase 6 |
| PEND-DOC-01 | Documentação didática e material de vídeo | Alta | Documentação | Final | Entrega final do projeto | 🔵 EM ANDAMENTO: material entregue na PR 3 da revisão final (README por capacidades, diagramas, capturas reais, `scripts/demo-saga-flows.sh`, roteiros A e B); vídeo legendado de 5 minutos produzido e entregue ao responsável fora do repositório; falta **publicá-lo no README**, o que depende do upload do MP4 pela interface do GitHub (P7-20) | [README](../README.md), [diagrams.md](architecture/diagrams.md), [roteiros-video.md](presentation/roteiros-video.md) | Upload do MP4 pelo responsável até 28/02/2027 |
| PEND-F2-01 | Transactional Inbox no `messaging-support` | Alta | Mensageria | 3 | A inbox estreia com o primeiro consumer (`orders.created` no Inventory) | ✅ VALIDADO (Fase 3): `JdbcInbox` em MySQL e PostgreSQL, com entregas concorrentes reais | `AbstractJdbcInboxIT` (9 + 9), `StockConcurrencyIT.concurrentDeliveriesOfTheSameEventProduceOneEffect`, [phase-3.md](testing/evidence/phase-3.md) | Usar nos consumers do Orders e do Payments (Fase 4) |
| PEND-F2-02 | `traceparent` no outbox e `traceId` no Problem Details | Média | Observabilidade | 6, revisão final | Correlação de ponta a ponta | ✅ VALIDADO no Claude Code: o outbox na Fase 6 (`OutboxWriter` grava o contexto do span ativo; o relay publica no mesmo trace) e o `traceId` no RFC 9457 na revisão final, PR 1 (PEND-F6-02) | [phase-6.md](testing/evidence/phase-6.md), [final-review-pr1.md](testing/evidence/final-review-pr1.md) | — |
| PEND-F2-03 | Desligar o Swagger UI e o `/v3/api-docs` fora do ambiente de demonstração | Média | Orders, Inventory e Payments (segurança) | 4 | O SpringDoc ficava habilitado por padrão | ✅ VALIDADO (Fase 4): `springdoc.*.enabled=false` na base, ligado só no perfil `demo`; sem perfil, `404` | `OrdersServiceFoundationIT` e `InventoryServiceFoundationIT` (`apiDocsAreOffOutsideTheDemoProfile`); `200` na stack com `demo` ([phase-4.md](testing/evidence/phase-4.md)) | Nenhuma |
| PEND-F2-04 | Política de retenção das linhas `SENT` do outbox (a tabela cresce sem limite) | Média | Mensageria | 5 | Linhas enviadas nunca são apagadas; `PARKED` e `PENDING` nunca podem ser | 🟢 Fase 5, VALIDADO no Claude Code (PR da Fase 5): `OutboxMaintenance` apaga só `SENT` com `published_at` anterior a 7 dias, em lotes; índice de apoio nos três bancos | `AbstractOutboxRelayIT.thePurgeDeletesOnlyOldSentRowsAndNeverAnUnpublishedOrParkedEvent` (MySQL e PostgreSQL) | Merge do PR da Fase 5 |
| PEND-F2-05 | Reprocessamento manual de eventos `PARKED` (runbook e comando seguro) | Média | Mensageria e operação | 5 | `PARKED` é visível, mas ainda não há procedimento para reenfileirar | 🟢 Fase 5, VALIDADO no Claude Code: `scripts/outbox-requeue.sh` (só `PARKED` → `PENDING`, motivo validado e registrado) e runbook §4 | [dlt-runbook.md](operations/dlt-runbook.md#4-evento-parked-no-outbox) | Merge do PR da Fase 5 |
| PEND-F2-06 | Baseline de capacidade do `POST /api/v1/orders` (pool Hikari de 5 conexões, latência p50/p95) | Baixa | Orders | 5/7 | Sem baseline medida; sob carga, a falta de conexão vira 503 com `Retry-After` (tratado) | ✅ VALIDADO no Claude Code (PR 2 da revisão final): `POST /api/v1/orders` com p95 de 11 ms a 21 ms e p99 ≤ 36 ms no servidor, de 5 a 20 pedidos/s; nenhuma *thread* esperou conexão em regime (pool de 5); nenhuma resposta diferente de 201 em 8.404 pedidos | [performance-baseline.md](testing/evidence/performance-baseline.md) §2 | — |
| PEND-F2-08 | Incluir `stalled_since` no `OrderSnapshot` e proteger atualizações de pedidos (lock pessimista ou `@Version`) | Média | Orders | 4 | A primeira atualização (Fase 4) não podia apagar `stalled_since` nem perder atualizações concorrentes | ✅ VALIDADO (Fase 4): `stalledSince` no snapshot; coluna `updatable = false`; cada evento trava a linha (`SELECT ... FOR UPDATE`) antes do domínio decidir | `OrderSagaEventsIT.anUpdateNeverWritesStalledSince…`, `transitionsPreserveStalledSince`, `contradictoryEventsDeliveredConcurrentlyLeaveOneCoherentOutcomePerOrder` | Nenhuma; a reconciliação da Fase 5 grava a coluna por JDBC |
| PEND-F2-09 | CI do código consolidado da Fase 2 | Crítica | CI | 2 | Nenhuma fase é declarada validada com check obrigatório vermelho | ✅ VALIDADO: run de PR [49245885012](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49245885012) (attempt 2) com os 4 jobs verdes no head `cb64cd8` (#29), que contém todo o código consolidado; push de `main` `c4b41e3` verde | push de `1aa3e65` ([run 49241068446](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49241068446)): gitleaks, build (Spotless + SpotBugs 0 + 102 testes) e integração (177 testes, Maven 3.10.3) verdes, artefatos de testes e cobertura publicados | Nenhuma |
| PEND-CI-05 | Download do Maven limitado por taxa (HTTP 429) quando muitos runs começam juntos | Alta | CI | 2 | PRs #21 e #25 falharam no provisionamento: 4 × 429 do `repo.maven.apache.org` com ~14 runs simultâneos; o script ignorava o `Retry-After` | 🟢 IMPLEMENTADO / NÃO VALIDADO em CI real (validado localmente): `Retry-After` respeitado (teto de 120 s) + jitter | `scripts/test-ci-provision-maven.sh` (servidor local 429; falhava antes), commit `9c3c3f8`; logs dos runs [49239391713](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49239391713) e [49239434974](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49239434974) | Observar o próximo 429 real (as reexecuções do #21 e do #24 passaram) |
| PEND-QA-01 | Gates de formatação e análise estática no `verify` | Alta | Build | 2 | Regra de 2026-12-14: nenhum PR com falha conhecida de formatação ou análise estática | ✅ VALIDADO | Spotless + SpotBugs (0 achados) + JaCoCo no `clean verify` de `main` `1aa3e65` (08:11:36Z) e no CI de push de `main`; única exclusão restrita a 2 classes, justificada em `config/spotbugs/exclude.xml` | Manter em todas as fases |
| PEND-GOV-07 | Apagar os branches remotos já integrados (`claude/*` das fases, da auditoria e de registros), o branch antigo `claude/inspiring-tesla-28d0jj` e os branches do Dependabot sem PR aberto | Baixa | Repositório | 7 | 23 branches remotos, a maioria já integrada; poluem a lista e confundem a base de novos PRs | ⚪ NÃO INICIADO (**só com autorização do responsável**: apagar branch é irreversível pela API) | `git ls-remote` em 2026-12-15 | Conferir por conteúdo que nenhum tem trabalho exclusivo; apagar com autorização (P7-13) |
| PEND-GOV-06 | Proteger `main` com checks obrigatórios | Alta | Repositório | Governança | `main` não tinha proteção ativa | ✅ VALIDADO (conferido pela API autenticada em 2026-12-15, início da Fase 6): ruleset **`main-protection`** (id 29554232) `enforcement: active`, alvo `~DEFAULT_BRANCH`; regras `deletion`, `non_fast_forward`, `pull_request` e `required_status_checks` (strict) com os 4 checks — `Build, unit and architecture tests`, `Integration tests (Testcontainers)`, `Secret scan (gitleaks)`, `Dependency review` (integration 15368). **Divergência em relação ao JSON proposto, mais restritiva:** `bypass_actors: []` (`current_user_can_bypass: never`); o proposto tinha bypass do admin só via PR. O ruleset antigo `prr` continua `disabled`. Nada foi reconfigurado pela sessão | `gh api repos/.../rules/branches/main`, `gh api repos/.../rulesets/29554232` | Nenhuma. Se quiser o bypass do admin, ajustar no GitHub (decisão do responsável) |
| PEND-F2-07 | Registrar o CI da Fase 2 | Crítica | CI | 2 | O checklist só marca o CI com evidência | ✅ VALIDADO (falha registrada): #17 no head `fa6b9f9`/`3654fa9` e `main` em `f843e80` com build, integração e gitleaks verdes; só o *Dependency review* falhou | Runs [49230516137](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49230516137), [49231893588](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49231893588) | O CI do branch de correções fica em PEND-F2-09 |
| PEND-F3-01 | CI do PR da Fase 3 (todos os jobs, incluindo o *Dependency review*) no último commit | Crítica | CI | 3 | Nenhuma fase é declarada validada com check obrigatório vermelho | ✅ VALIDADO: run de PR [49411281626](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49411281626) com os 4 jobs verdes no head `971bf53`; #34 integrado (`2eb811a`) | Seção 9.1 | Nenhuma |
| PEND-F3-02 | Reconciliação de reservas `RESERVED` antigas e verificação periódica de INV-13 (`stock_invariant_violations`) | Alta | Inventory | 5 | Hoje INV-13 é garantida por transação e verificada nos testes, mas não monitorada em execução; reservas nunca expiram (D14) | 🟢 Fase 5, VALIDADO no Claude Code: `ReconcileInventoryUseCase` aponta reservas `RESERVED` antigas e verifica INV-13 sem liberar estoque | `InventoryReconciliationIT` (2) | Merge do PR da Fase 5; alertas na Fase 6 |
| PEND-F3-03 | Replay seguro das DLTs (Inventory, e desde a Fase 4 também Orders e Payments) | Alta | Mensageria e operação | 5 | **8 DLTs** existem e recebem mensagens com `x-error-category`, mas ainda não há procedimento de replay | 🟢 Fase 5, VALIDADO no Claude Code: replay manual e auditado das **8 DLTs** pelo `ops-cli` ([ADR-017](adr/ADR-017-dlt-replay-operations.md)) | `DltReplayerIT` (6), `ReliabilityIT`, demonstração em [phase-5.md](testing/evidence/phase-5.md) | Merge do PR da Fase 5 |
| PEND-F3-04 | Expor `saga.anomalies`, `inbox.duplicates` e métricas de DLT (Prometheus) | Média | Observabilidade | 6 | Os contadores existiam no Micrometer, sem `/actuator/prometheus` | ✅ VALIDADO no Claude Code (Fase 6): `/actuator/prometheus` nos três serviços (só `health`, `info` e `prometheus` expostos); `saga_anomalies_total`, `inbox_duplicates_total`, `saga_dlt_records`, `saga_dlt_published_total` raspados pelo Prometheus | `*FoundationIT.prometheusIsExposedNextToHealthAndInfoAndNothingElse`, `SagaObservabilityIT.metricsAreExposedWithBoundedLabelsOnly`, smoke de observabilidade | Nenhuma |
| PEND-F3-05 | Desativação de produtos por API (`PRODUCT_INACTIVE` só é alcançável direto no banco) | Baixa | Inventory | Pós-v1 | O blueprint não prevê endpoint; o domínio e o contrato já tratam o caso | ⚪ NÃO INICIADO (fora do escopo da v1) | `ReservationPolicyAndCatalogTest.rejectsAnInactiveProductEvenWithStock` | Avaliar se a demonstração precisar |
| PEND-F3-06 | Baseline de contenção no produto concorrido (lock pessimista, R-01) | Baixa | Inventory | 5/7 | O teste de concorrência prova corretude, não vazão; a única medida é indicativa (~103 ms do `POST` à reserva) | ✅ VALIDADO no Claude Code (PR 2): com todos os pedidos no mesmo produto (`hot-product`, 20/s), saga p95 2,11 s contra 2,13 s com 200 produtos; `stock.reserve` p95 6,1 ms contra 5,0 ms. O *lock* não é gargalo nessa carga | [performance-baseline.md](testing/evidence/performance-baseline.md) §2 | Reavaliar acima de 20 pedidos/s (não testado) |
| PEND-F4-01 | CI do PR da Fase 4 (os 4 jobs, incluindo o *Dependency review*) no último commit | Crítica | CI | 4 | Nenhuma fase é declarada validada com check obrigatório vermelho | ✅ VALIDADO: run de PR [49426917991](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49426917991) com os 4 jobs verdes no head `f2e94c8` ([#35](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/35)); o CI de push do mesmo código no branch também verde (run [49425382626](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49425382626), attempt 2) | Seção 9.1 | Nenhuma; o CI de push de `main` fica em PEND-CI-06 |
| PEND-F4-02 | Painel e runbook para pagamentos `UNKNOWN` marcados para revisão manual | Alta | Payments e operação | 5 | Depois de 30 min o pagamento é marcado (`requires_manual_review`), mas não há tela nem procedimento; ele continua reconciliando sozinho | 🟢 Fase 5, VALIDADO no Claude Code: *gauges* `saga.payments.unknown` e `.manual.review` com WARN, e runbook §5; o pagamento **nunca** vira recusa. Painel visual na Fase 6 | `PaymentWorkerIT.reconciliationReports…`, [runbook §5](operations/dlt-runbook.md#5-sinais-da-reconciliação-local-o-que-olhar) | Painel no Grafana (Fase 6) |
| PEND-F4-03 | Reconciliação local do Orders (`stalled_since`) | Alta | Orders | 5 | A coluna existe e é preservada; ninguém a grava ainda | 🟢 Fase 5, VALIDADO no Claude Code: `ReconcileStalledOrdersUseCase` marca `stalled_since` (renovado se o pedido parar de novo) sem mudar o status | `OrderSagaEventsIT.reconciliationMarksStalledOrdersWithoutEverChangingTheirStatus` | Merge do PR da Fase 5 |
| PEND-F4-04 | Baseline de latência da saga (p50/p95 do `POST` ao estado final) | Baixa | Plataforma | 5/7 | Só existe uma medição isolada (~1,5 s, dominada pelo *polling* de 1 s do worker e dos relays) | ✅ VALIDADO no Claude Code (PR 2): saga p50 1,45 s a 1,52 s e p95 2,06 s a 2,20 s de 5 a 20 pedidos/s, por desfecho; o tempo é dominado pelos *polls* (relay de 500 ms por salto, worker de 1 s). A medição achou e corrigiu o limite de ~10 pagamentos/s do worker | [performance-baseline.md](testing/evidence/performance-baseline.md); commit `16a52b4` | — |
| PEND-F5-01 | Janela incremental na conferência com o provedor | Média | Payments | Revisão final | Antes: a última hora a cada minuto, e **nunca** os pagamentos além dos 200 mais antigos | ✅ VALIDADO no Claude Code (PR 1): *checkpoint* com paginação *keyset* `(finalized_at, id)` e índice (payments 0008); cada pagamento conferido uma vez | `ReconcilePaymentsUseCaseTest` (5), `PaymentWorkerIT` (MySQL); commit `eccc092` | — |
| PEND-AUD-01 | Worker de pagamento: exceção que não seja `ProviderCallException` mantém o pagamento em `PROCESSING` e o retoma a cada *lease* (30 s) | Alta | Payments | Revisão final | Fluxo de dinheiro | ✅ VALIDADO no Claude Code (PR 1): `AttemptResult.Failed` → `UNKNOWN` com revisão manual na hora, *backoff* e reconciliação pela **mesma chave**; nunca `DENIED`, nunca segunda autorização. Mais estrita que o critério P7-01 | 2 testes vermelhos antes; `PaymentFlowIT` com `sim-bug-` (MySQL); commit `936e7d3` | — |
| PEND-AUD-02 | E2E-15 num único teste de ponta a ponta (queda do relay entre o ack do broker e o `SENT`) | Baixa | Mensageria e testes | Revisão final | Antes, só prova por composição | ✅ VALIDADO no Claude Code (PR 1), **sem** *failpoint* em produção: o teste cria no banco o estado exato de um relay morto depois do *ack*, e o relay vivo republica o mesmo `eventId` | `ReliabilityIT.aRelayThatDiedAfterTheBrokerAckRepublishesAndTheSagaIgnoresTheDuplicate`; commit `c982f0d` | — |
| PEND-F5-02 | CI do PR da Fase 5 (os 4 jobs) no último commit | Crítica | CI | 5 | Nenhuma fase é declarada validada com check obrigatório vermelho | ✅ VALIDADO: run de PR [49448894094](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49448894094) com os 4 jobs verdes no head `279e255` (#37); push de `main` `a1a4bd6` verde ([49448944418](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49448944418)) | Seção 9.1 | Nenhuma |
| PEND-CI-06 | Maven Central limitando a taxa (HTTP 429) quando o cache do repositório Maven do CI está frio | **Crítica** | CI | 4 | `main` em `cf248f0` ficou vermelho ([49426960539](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49426960539), attempts 1 e 2) e a attempt 1 do run [49425382626](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49425382626) também. Logs: "maven cache is not found" e 4 × 429 no POM pai até "absent". O cache do `setup-java` (`cache: maven`) é indexado pelo hash dos POMs **sem fallback**: toda mudança de POM esfria todos os runs | ✅ VALIDADO: no CI da Fase 5 (POMs alterados), o cache foi restaurado pelo *fallback* (`Cache hit for restore-key: maven-repository-Linux-ee1a…`); `main` verde desde `4c6d6d6` | Log do job de build do run [49447902413](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49447902413) | Nenhuma |
| PEND-CI-07 | Falha intermitente do `TopicProvisionerIT` no CI: `describe topics failed` | Média | `messaging-support` / CI | Pós-auditoria | Run [53305367301](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/53305367301), num PR só de documentação. O controlador do Kafka confirma a criação antes de o broker que responde à consulta conhecer o tópico. Nos serviços, o agendador tentava de novo em 1 s e se recuperava, com um aviso no log | 🟢 IMPLEMENTADO: `TopicProvisioner` repete só a resposta "tópico desconhecido", dentro do timeout que já existia. Broker real com pouca CPU: 34 falhas em 400 antes, 0 em 400 depois. Regressão em `TopicProvisionerTest` (3) | Conferir os 4 checks do PR e o CI de `main` |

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

1. **Responsável:** integrar o [#56](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/56) depois dos 4 checks; escolher a licença (PEND-GOV-04; recomendação: Apache-2.0); decidir a limpeza de branches (PEND-GOV-07).
2. **Publicação do vídeo (P7-20):** upload do MP4 legendado pelo responsável e inclusão no README; até **28/02/2027**.
3. **Validação em outros ambientes** (PEND-FA-01) e baixa severidade, sem prazo obrigatório: PEND-F7-02 a PEND-F7-05; PEND-F7-06 a cada *patch* novo das imagens.

### Classificação dos débitos herdados das Fases 0 e 1 (revisão de 2026-12-14)

| Item | Classificação | Situação depois da Fase 2 |
|---|---|---|
| JSON Schemas dos eventos (PEND-F0-01) | Dependência da Fase 2, só para `orders.created` | `orders.created` ✅; os demais acompanham seus produtores |
| Spring profiles (PEND-F1-01) | Débito não bloqueante | Fica para a Fase 4, junto com o simulador |
| *Dependency graph* e *Dependency review* (PEND-CI-02) | **Bloqueio crítico** (de CI, não de código) | ✅ Resolvido (graph ativado; *Dependency review* verde) |
| `allowEmptyShould` no ArchUnit (PEND-F1-02) | Dependência da Fase 2 | Resolvido no Orders |
| Credenciais de banco no startup (PEND-F1-03) | Débito não bloqueante | Sem mudança |
| Duplicação de helpers de teste (PEND-F1-04) | Débito não bloqueante | Cresceu um pouco; ver o item |
| Divergência de imagens Docker (PEND-GOV-05) | **Bloqueio crítico** para quem usa o branch padrão; não afeta `main` | Piorou (MySQL 26.10 entrou); depende do responsável |
| PRs do Dependabot (PEND-GOV-03) | Débito não bloqueante para `main` | Todos integrados só no branch antigo |
| Licença (PEND-GOV-04) | Melhoria de governança, não bloqueante | Depende do responsável |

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
| 1 — Foundation & Infrastructure | dez/2026 | **Validada** (o *Dependency review* e o CI verde vieram com o graph ativo) | 42 / 42 (PEND-F1-01 entregue na Fase 4) | PR #1 ([`8f4593f`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/8f4593f)) → `main` via #2; CI corrigido no #14 |
| 2 — Orders Service | início de jan/2027 (antecipada para dez/2026) | **Validada** (#17 + #26 em `main`; CI de PR com os 4 jobs verdes) | 59 / 59 | [#17](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/17) e [#26](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/26) integrados; `main` `1aa3e65` |
| 3 — Inventory Service | jan/2027 (antecipada para dez/2026) | **Validada** (#34 em `main`; CI do PR com os 4 jobs verdes) | 35 / 35 | [#34](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/34) integrado; `main` `2eb811a` |
| 4 — Payments & Saga | fim de jan/2027 (antecipada para dez/2026) | **Validada** ([#35](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/35) em `main`; CI do PR com os 4 jobs verdes) | 39 / 39 | [#35](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/35) integrado; `main` `cf248f0` (CI de push vermelho por 429, PEND-CI-06) |
| 5 — Reliability | início de fev/2027 (antecipada para dez/2026) | **Validada** ([#37](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/37) em `main`; CI do PR com os 4 jobs verdes) | 32 / 32 | [#37](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/37) integrado; `main` `a1a4bd6` |
| 6 — Observability | fev/2027 (antecipada para dez/2026) | **Validada** ([#40](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/40) em `main`; CI do PR com os 4 jobs verdes) | 14 / 14 grupos (seção 5) | [#40](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/40) integrado; `main` `db544e5` |
| 7 — Revisão final & Portfólio | até 28/02/2027 | **Em andamento** (autorizada em 2026-12-15): 7A validada no Claude Code e em PR; 7B e 7C pendentes | 7 / 20 (P7-01 a P7-07) | [#41](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/41) → `main` (aberto) |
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
| JSON Schemas versionados dos eventos | 🔵 | `orders.created` v1 ✅ na Fase 2 ([schema](../contracts/events/orders.created/v1.schema.json)); os outros 6 acompanham seus produtores (Fases 3–4) |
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
| Maven Wrapper | ✅ | [`mvnw`](../mvnw), Maven 3.10.3 (era 3.9.11 até o #25) |
| Java 21 | ✅ | `maven-enforcer` `[21,)`; JDK 21.0.13 no Claude Code e Temurin 21 no CI |
| Spring Boot (4.2.0) | ✅ | BOM 4.2.0, versões resolvidas conferidas em 2026-12-14 |
| Orders Service | ✅ | Inicia em ~9,6 s; `OrdersServiceFoundationIT` |
| Inventory Service | ✅ | Inicia em ~8,7 s; `InventoryServiceFoundationIT` |
| Payments Service | ✅ | Inicia em ~9,4 s; `PaymentsServiceFoundationIT` |
| Messaging Support | ✅ | [`messaging-support/`](../messaging-support/README.md): 19 testes unitários e 6 de integração na Fase 1 (29 e 22 depois da Fase 2) |
| Arquitetura hexagonal (estrutura) | ✅ | Pacotes `domain`, `application` e `infrastructure` com `package-info` |
| Regras ArchUnit | ✅ | `HexagonalArchitectureTest` (×3) e `MessagingSupportArchitectureTest`. No Orders, camadas vazias deixaram de ser aceitas na Fase 2; no Inventory e no Payments, nas Fases 3 e 4 (PEND-F1-02). |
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
| Dependency review | ✅ | *Dependency graph* ativado; verde nos runs de PR [49245885012](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49245885012), [49239400436](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49239400436) e [49240954681](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49240954681) |
| README e runbook | ✅ | [README](../README.md) (PT-BR), [runbook](operations/phase-1-runbook.md) |
| Testes reais em ambiente executável | ✅ | Nuvem do Claude Code (16 GB / 4 vCPU) |
| Análise de logs | ✅ | 0 linhas WARN/ERROR nos 3 serviços (2026-12-14) |
| Revisão de segurança (básica, ambiente local) | ✅ | Portas em 127.0.0.1, menor privilégio, sem segredos. A revisão completa fica para a Fase 7. |
| Tech Lead Review | ✅ | 9 defeitos corrigidos (D-01 a D-09), descritos no [PR #1](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/1) |
| Product Review | ✅ | [PR #1](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/1) |
| Commits | ✅ | 9 commits (Conventional Commits) |
| PR integrado | ✅ | `8f4593f` e depois `1b9bd6c` em `main` |
| Download do Maven no CI (PEND-CI-01) | ✅ | [PR #14](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/14) integrado; push em `main` verde ([49224531762](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49224531762)) |
| CI completamente verde | ✅ | Run de PR [49245885012](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49245885012) (attempt 2): os 4 jobs verdes; push de `main` `c4b41e3` ([49278766443](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49278766443)) verde |

### Fase 2 — Orders Service (✅ validada e integrada em `main`)

Entrega: [#17](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/17) (integrado, head `3654fa9`) · Correções da revisão: [#26](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/26) (integrado em `main` às 08:05:36Z; o [#19](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/19) as tinha levado por engano ao branch antigo) · Evidências: [phase-2.md](testing/evidence/phase-2.md) · Arquitetura implementada: [orders-service.md](architecture/orders-service.md). Última execução de todos os testes: **Claude Code**, `./mvnw clean verify` no SHA efetivo de `main` `1aa3e65`, término 2026-12-14T08:11:36Z.

| Grupo | Item | Estado | Evidência |
|---|---|---|---|
| Domínio | Aggregate `Order` | ✅ | `domain/order/Order.java`; `OrderTest` (17) |
| Domínio | Produto e quantidade (1 produto por pedido, quantidade de 1 a 100) | ✅ | `ProductId`, `Quantity`; `ValueObjectsTest` |
| Domínio | Value Objects | ✅ | `OrderId`, `CustomerId`, `ProductId`, `Quantity`, `PaymentType`, `PaymentId`, `Money` |
| Domínio | Invariantes (INV-06, 07 e 08) | ✅ | `Order.checkInvariants`, `OrderTest.restoreRejectsSnapshotsThatBreakInvariants` |
| Domínio | Máquina de estados | ✅ | Todas as transições do [state-machines.md §1](architecture/state-machines.md#1-order-orders-service) |
| Domínio | Validação das transições (`APPLIED`/`NO_OP`/`ANOMALY`) | ✅ | `OrderTest.guardedTransitionsLeaveTheOrderUntouched` (11 casos) |
| Domínio | Exceções de domínio | ✅ | `DomainValidationException` → 400 |
| Domínio | Testes de domínio | ✅ | 30 testes (`OrderTest` e `ValueObjectsTest`) |
| Application | `PlaceOrderUseCase` (CreateOrder) | ✅ | `PlaceOrderUseCaseTest` (6), `OrderApiIT` |
| Application | `GetOrderUseCase` | ✅ | `OrderApiIT`, `OrderControllerTest` |
| Application | Ports de saída (`OrderRepository`, `IdempotencyKeyStore`, `OrderEventOutbox`, `OrderIdGenerator`) | ✅ | `application/port/out`. Os casos de uso concretos fazem o papel dos ports de entrada (sem interfaces artificiais). |
| Application | Modelos de aplicação | ✅ | `PlaceOrderCommand`, `PlaceOrderResult`, `OrderView` (records) |
| Application | Testes de casos de uso | ✅ | `PlaceOrderUseCaseTest` com adapters em memória |
| REST | `POST /api/v1/orders` | ✅ | `OrderControllerTest`, `OrderApiIT`, smoke |
| REST | `GET /api/v1/orders/{orderId}` | ✅ | idem |
| REST | DTOs separados (records) | ✅ | `CreateOrderRequest`, `CreateOrderResponse`, `OrderResponse` |
| REST | Bean Validation | ✅ | `invalidFieldsAre400WithValidationErrors` |
| REST | HTTP 201 com `Location` | ✅ | `createdOrderReturns201WithRelativeLocationAndPendingBody` |
| REST | HTTP 404 | ✅ | `unknownOrderIs404ProblemDetail` |
| REST | HTTP 409 | ✅ | `sameKeyWithAnotherPayloadIs409AndChangesNothing` |
| REST | RFC 9457 | ✅ | `ApiExceptionHandler`; `type`, `title`, `status`, `detail`, `instance`, `code`, `timestamp`, `validationErrors` (sem `traceId` até a Fase 6, PEND-F2-02) |
| REST | OpenAPI | ✅ | `openApiDescribesTheAsynchronousContract`; [captura](testing/evidence/img/phase-2-orders-openapi.png) |
| REST | Testes de controllers | ✅ | `OrderControllerTest` (12) |
| Persistência | Tabelas de pedidos | ✅ | `0003-create-orders.sql` |
| Persistência | Liquibase | ✅ | Changesets 0003 e 0004 aplicados (`OrdersServiceFoundationIT`, smoke) |
| Persistência | Constraints (CHECKs de INV-06/07 que tratam NULL) | ✅ | `checkConstraintsGuardTheInvariantsBelowTheDomain` |
| Persistência | Índices | ✅ | `ix_orders_status_created`, `ix_order_idempotency_keys_expires` |
| Persistência | Repositories e adapters | ✅ | `JpaOrderRepository` (validado com `ddl-auto: validate`), `JdbcIdempotencyKeyStore` |
| Persistência | Persistência transacional | ✅ | `OrderPlacementTransactions.create` (pedido, chave e outbox numa transação) |
| Idempotência | Header `Idempotency-Key` | ✅ | Obrigatório; 400 se ausente ou malformado |
| Idempotência | Persistência durável | ✅ | `order_idempotency_keys`; sobrevive a reinício (`OrderOutboxResilienceIT`) |
| Idempotência | Constraint única | ✅ | PK `idempotency_key` (collation binária) e `UNIQUE(order_id)` |
| Idempotência | Fingerprint canônico do payload | ✅ | `RequestFingerprint` (SHA-256); JSON reordenado e UUID em maiúsculas produzem o mesmo fingerprint |
| Idempotência | Mesma chave e mesmo payload | ✅ | Resposta idêntica + `Idempotent-Replayed: true` (E2E-13) |
| Idempotência | Mesma chave e payload diferente (409) | ✅ | E2E-14 |
| Idempotência | Requisições concorrentes | ✅ | 10 simultâneas → 1 pedido e 1 evento |
| Idempotência | Recuperação após perda da resposta HTTP | ✅ | O replay reconstrói a resposta original a partir da chave persistida; o relógio em microssegundos garante a igualdade |
| Outbox | Pedido e outbox na mesma transação | ✅ | `OutboxWriter` falha sem transação; commit e rollback testados |
| Outbox | Relay | ✅ | `OutboxRelay` + `OutboxRelayScheduler` (thread própria) |
| Outbox | Lease | ✅ | Recuperação de lease expirado testada |
| Outbox | Fencing | ✅ | `republishesWithTheSameEventIdAfterACrashAndFencesTheStaleRelay` |
| Outbox | Retry | ✅ | Backoff de 1 s a 60 s com jitter; erros retriáveis nunca vão para `PARKED` |
| Outbox | Recuperação após crash | ✅ | Lease expirado e reinício do serviço (`OrderOutboxResilienceIT`) |
| Outbox | Publicação de `orders.created` | ✅ | Registro consumido e validado contra o JSON Schema |
| Outbox | Nenhuma perda após o commit | ✅ | Broker pausado: `PENDING` até voltar; nunca `SENT` sem ack |
| Outbox | Tolerância a publicação duplicada | ✅ | Mesmo `eventId` em toda republicação (a tolerância do consumidor é da Fase 3) |
| Qualidade | Testes unitários | ✅ | 55 no Orders e 29 no `messaging-support`, 0 falhas |
| Qualidade | Testes de integração | ✅ | 25 no Orders e 22 no `messaging-support`, 0 falhas |
| Qualidade | Testes concorrentes | ✅ | Mesma chave (HTTP) e dois relays concorrentes |
| Qualidade | Testes de falha do Kafka | ✅ | Broker pausado (relay isolado nos dois bancos e no serviço real) |
| Qualidade | Testes de retry | ✅ | `attempts` e `last_error` verificados; log `RETRIABLE` confirmado |
| Qualidade | Smoke tests | ✅ | 34/34 na stack Compose (07:22:49Z) |
| Qualidade | Code review (Tech Lead) | ✅ | 6 defeitos encontrados e corrigidos ([phase-2.md §5](testing/evidence/phase-2.md#5-defeitos-encontrados-e-corrigidos-durante-a-fase)) |
| Qualidade | Revisão independente (2ª rodada) | ✅ | 9 achados confirmados e corrigidos com testes vermelho → verde ([phase-2.md §7](testing/evidence/phase-2.md#7-revisão-independente-e-segunda-rodada-de-correções)) |
| Qualidade | Formatação e análise estática | ✅ | Spotless e SpotBugs no `verify`, 0 achados; JaCoCo: 85,2% de linhas no `messaging-support`, 94,9% no Orders |
| Qualidade | Product review | ✅ | Descrição do PR da Fase 2 |
| Qualidade | Documentação | ✅ | READMEs (PT-BR), `orders-service.md`, `contracts/README.md`, este checklist, E2E |
| Qualidade | Evidências | ✅ | [phase-2.md](testing/evidence/phase-2.md) |
| Qualidade | PR e CI | ✅ | Run de PR [49245885012](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49245885012) (#29, head `cb64cd8`, attempt 2) com os 4 jobs verdes, incluindo o *Dependency review*; push de `main` `c4b41e3` verde ([49278766443](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49278766443)). Histórico: #17 e #26 integrados em `main`. Jobs de código verdes (push de `1aa3e65` ([run 49241068446](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49241068446)): gitleaks, build (Spotless + SpotBugs 0 + 102 testes) e integração (177 testes, Maven 3.10.3) verdes, artefatos de testes e cobertura publicados); o *Dependency review* ficou vermelho até o graph ser ativado (PEND-CI-02, resolvido). |

### Fase 3 — Inventory Service (✅ validada e integrada em `main`)

| Item | Estado | Evidência |
|---|---|---|
| Domínio: `Product`, `StockLevel` (`available`/`reserved`/`sold`), `StockReservation` com snapshot de preço, `ReservationPolicy`, `TransitionResult` | ✅ | `StockLevelTest`, `StockReservationTest`, `ReservationPolicyAndCatalogTest` |
| Invariantes INV-01 a INV-04 no domínio **e** no banco | ✅ | Testes de domínio e `InventorySchemaIT` (9) |
| Casos de uso: `ReserveStock`, `ConfirmStockReservation`, `ReleaseStockReservation`, `CreateProduct`, `AdjustStock`, `CatalogQueries` (ListProducts, GetProduct, GetProductStock, GetReservationByOrder) | ✅ | `InventoryUseCasesTest` (14) |
| Migrations 0003–0006 (Liquibase, SQL do PostgreSQL), índices, `UNIQUE(order_id)`, `UNIQUE(idempotency_key)` | ✅ | `InventoryServiceFoundationIT`, `InventorySchemaIT`, smoke |
| Persistência JDBC com `SELECT ... FOR UPDATE` e `lock_timeout` de 2s; ordem `stock_levels` → `stock_reservations` | ✅ | `StockConcurrencyIT` (6); nota no ADR-007 |
| Transactional Inbox genérica (`JdbcInbox`, `messaging-support`) | ✅ | `AbstractJdbcInboxIT` (MySQL e PostgreSQL) |
| Consumer de `orders.created`: decisão durável `RESERVED`/`REJECTED` | ✅ | `InventoryEventFlowIT`, smoke |
| Consumers de `orders.confirmed` e `payments.denied` (confirmação e compensação) | ✅ com eventos dos testes; na Fase 4, com os produtores reais (`SagaFlowsIT`) | `InventoryEventFlowIT`, compensação manual na stack ([phase-3.md §3.5](testing/evidence/phase-3.md#35-compensação-com-o-evento-entregue-duas-vezes)) |
| Outbox do Inventory: `inventory.reserved`, `inventory.insufficient-stock`, `inventory.released` (chave `orderId`, `causationId` do evento consumido) | ✅ | `InventoryEventContractTest`, `InventoryEventFlowIT`, smoke |
| Prevenção de overselling e concorrência pelo último item (E2E-09) | ✅ | `StockConcurrencyIT` (12 e 20 threads) |
| Eventos duplicados, inclusive concorrentes (regressão do I1, E2E-04) | ✅ (parte do Inventory) | `aDuplicatedOrdersCreatedHasNoSecondEffect`, `concurrentDeliveriesOfTheSameEventProduceOneEffect` |
| Eventos fora de ordem / anomalias (`CONFIRMED` + denied, `RELEASED` + confirmed) | ✅ (parte do Inventory) | `InventoryEventFlowIT` |
| Reserva inexistente, divergente ou `REJECTED` nunca compensa (DLT semântica) | ✅ | `InventoryEventFlowIT`, `InventoryUseCasesTest` |
| Retry bloqueante (1s → 30s, 8 entregas) e DLT por assinatura; offset não confirmado se a DLT falhar | ✅ | `DeadLetterErrorHandlersIT`, `InventoryEventFlowIT` |
| Falha do Kafka depois do commit (E2E-05) e reentrega depois de reinício do consumer (E2E-06) | ✅ (parte do Inventory) | `InventoryKafkaOutageIT`, `redeliveryAfterAConsumerRestartIsAbsorbedByTheInbox` |
| Contratos: JSON Schemas dos 3 eventos produzidos e dos 2 consumidos (lado consumidor) | ✅ | `InventoryEventContractTest`, `ConsumedEventContractTest` |
| API REST §17.2: catálogo paginado, saldos, ajustes idempotentes, leitura de reservas; RFC 9457; OpenAPI | ✅ | `InventoryApiIT` (9), smoke |
| ArchUnit sem `allowEmptyShould` (PEND-F1-02 no Inventory) | ✅ | `HexagonalArchitectureTest` (5) |
| Testes unitários, de integração, concorrência, contratos e smoke | ✅ | 315 testes (0 falhas); smoke 48/48 |
| Spotless, SpotBugs (0) e JaCoCo | ✅ | `clean verify` |
| Tech Lead Review e revisão independente (achados tratados) | ✅ | [phase-3.md §5](testing/evidence/phase-3.md#5-revisão-independente-e-correções) |
| Product Review | ✅ | Relatório da fase e descrição do PR |
| Documentação: READMEs (principal, Inventory, `messaging-support`), arquitetura implementada, catálogo, contratos, ADR-006/007/014, E2E, evidências | ✅ | Este PR |
| Gitleaks e guarda de tags de imagem | ✅ | `check-secrets.sh`, `check-image-versions.sh` |
| CI do PR da Fase 3 (4 jobs) | ✅ | Run [49411281626](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49411281626) |
| Merge em `main` (pelo responsável) | ✅ | [#34](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/34), `2eb811a` (2026-12-14T22:41:15Z) |

### Fase 4 — Payments Service e Saga completa (✅ validada e integrada em `main`)

| Item | Estado | Evidência |
|---|---|---|
| Aggregate `Payment` (`PENDING`, `PROCESSING`, `AUTHORIZED`, `DENIED`, `UNKNOWN`) e value objects em Java puro | ✅ | `PaymentTest` (10); `HexagonalArchitectureTest` (5) |
| Invariantes: um pagamento por pedido; decisão final exclusiva e nunca sobrescrita; `UNKNOWN` não é recusa; valor = total reservado em BRL e centavos | ✅ | Domínio + `UNIQUE(order_id)` + 9 `CHECK`s + `UPDATE` condicionado ao estado (`PaymentWorkerIT.theDatabaseRefusesContradictoryPaymentStates`) |
| Migrations 0003–0005 do Payments (pagamentos, tentativas, provedor simulado) | ✅ | `PaymentsServiceFoundationIT`, smoke |
| Consumer de `inventory.reserved` com Inbox, validação do contrato e DLT | ✅ | `PaymentFlowIT` (duplicata, valor inconsistente na DLT) |
| Processamento em duas etapas: claim com `SKIP LOCKED` e lease, provedor sem transação aberta, *fencing* por `attempt_count` | ✅ | `PaymentWorkerIT` (4 workers concorrentes, crash depois da resposta, worker vencido descartado) |
| Provedor simulado determinístico: aprovado, recusado, timeout, falha temporária, resposta perdida, consulta de status | ✅ | `PaymentFlowIT`, `SagaResilienceIT` |
| `UNKNOWN`: reconciliação por consulta; reenvio só com `NOT_FOUND` e a mesma chave; revisão manual depois de 30 min sem mudar o estado | ✅ (o mínimo seguro; painel e runbook na Fase 5, PEND-F4-02) | `PaymentUseCasesTest`, `e2e10…` |
| `payments.authorized` e `payments.denied` pela outbox (chave `orderId`, `causationId` = `inventory.reserved`) e JSON Schemas | ✅ | `PaymentEventContractTest`, `PaymentFlowIT` |
| Perfis `demo` e `test`; Swagger e cenários de falha fora da base (PEND-F1-01, PEND-F2-03) | ✅ | `SimulatorProfileGuardTest`, `*FoundationIT` |
| Orders consome `inventory.insufficient-stock`, `payments.authorized`, `payments.denied`, `inventory.released` com Inbox e 4 DLTs | ✅ | `OrderSagaEventsIT` (9), `OrderSagaUseCasesTest` (8) |
| Lock de linha nas atualizações e `stalled_since` preservado (PEND-F2-08) | ✅ | `OrderSagaEventsIT` |
| `orders.confirmed` pela outbox com `causationId` = `payments.authorized` | ✅ | `OrderSagaEventsIT`, `SagaFlowsIT` |
| Intercalações: `released` antes de `denied`; duplicatas; `authorized` atrasado depois do cancelamento; `denied` atrasado depois da confirmação | ✅ | `OrderSagaEventsIT`, `OrderTest` |
| Eventos contraditórios concorrentes no mesmo pedido → exatamente um vence | ✅ | `OrderSagaEventsIT.contradictoryEventsDeliveredConcurrently…` |
| Módulo `e2e-tests` (3 jars reais + MySQL, PostgreSQL e Kafka) | ✅ | `SagaFlowsIT` (4), `SagaResilienceIT` (5) |
| **Fluxo A (E2E-01)**: confirmado, reserva confirmada, unidades vendidas | ✅ | `SagaFlowsIT`, smoke |
| **Fluxo B (E2E-02)**: estoque insuficiente, sem pagamento | ✅ | `SagaFlowsIT`, smoke |
| **Fluxo C (E2E-03)**: recusa, liberação uma vez, cancelamento só depois da liberação | ✅ | `SagaFlowsIT`, smoke |
| Concorrência pela última unidade de ponta a ponta (E2E-09) | ✅ | `SagaResilienceIT` |
| Resposta perdida do provedor, aprovada e recusada (E2E-10), e provedor indisponível | ✅ | `SagaResilienceIT` |
| Payments parado com o evento em voo e retomada (E2E-07, parte) | ✅ (parada limpa; crash no meio da transação na Fase 5) | `SagaResilienceIT` |
| Smoke estendido (fluxos A, B e C) | ✅ | 68/68 |
| Testes unitários, integração, concorrência, contratos e E2E | ✅ | 393 testes, 0 falhas |
| Spotless, SpotBugs (0) e JaCoCo | ✅ | `clean verify` |
| Tech Lead Review e revisão independente (13 achados tratados) | ✅ | [phase-4.md §5](testing/evidence/phase-4.md#5-revisão-independente-e-correções) |
| Product Review | ✅ | Relatório da fase e descrição do PR |
| Documentação: READMEs (principal, Orders, Inventory, Payments, `e2e-tests`), `payments-service.md`, máquinas de estado, catálogo, contratos, ADR-009/014, estratégia de testes, E2E, evidências | ✅ | Este PR |
| Gitleaks e guarda de tags de imagem | ✅ | `check-secrets.sh` antes de cada commit; CI do branch |
| CI de push do branch (build, integração com E2E, gitleaks) | ✅ | [49425382626](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49425382626) (attempt 2) |
| CI do PR da Fase 4 (4 jobs) | ✅ | Run [49426917991](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49426917991) no head `f2e94c8` |
| Merge em `main` (pelo responsável) | ✅ | [#35](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/35), `cf248f0` (2026-12-15T00:13:00Z) |

### Fase 5 — Reliability Engineering (✅ validada e integrada em `main`)

| Itens | Estado | Evidência |
|---|---|---|
| Classificação de erros (`TECHNICAL`, `CONTRACT`, `SEMANTIC`); retry com backoff; limite de retentativas (8 entregas, ~91 s, **inalterado**); DLT; diagnóstico de mensagens inválidas; reprocessamento controlado (`ops-cli`) | ✅ | `DeadLetterErrorHandlersTest`, `DltReplayerIT`, `ReliabilityIT`, [ADR-017](adr/ADR-017-dlt-replay-operations.md) |
| Timeouts (`socketTimeout`, validação, pool); pagamento `UNKNOWN` (nunca vira recusa); reconciliação de pagamentos, de pedidos `PENDING`, de cancelamentos e de reservas — **só diagnóstico** | ✅ | `ReliabilityIT.aShortMySqlOutage…`, `OrderSagaEventsIT`, `InventoryReconciliationIT`, `PaymentWorkerIT` |
| Recuperação do outbox (`PARKED` reenfileirável); retenção segura; *leases* expirados e *fencing* sob concorrência (Fase 2, revalidados) | ✅ | `AbstractOutboxRelayIT` (MySQL e PostgreSQL), `scripts/outbox-requeue.sh` |
| Falhas do Kafka, do MySQL e do PostgreSQL; serviços com `kill -9`; duplicação; falha durante a compensação; reinício | ✅ | `ReliabilityIT` (6 cenários), [phase-5.md §3](testing/evidence/phase-5.md#3-falhas-reproduzidas-e-o-que-se-observou) |
| Fault injection; evidências dos estados finais; documentação operacional ([runbook](operations/dlt-runbook.md)); Tech Lead Review (revisão independente, R5-01 a R5-13); Product Review | ✅ | [phase-5.md](testing/evidence/phase-5.md) |
| PR e CI | ✅ | [#37](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/37), run de PR [49448894094](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49448894094) com os 4 jobs verdes; push de `main` verde |

### Fase 6 — Observability Engineering (✅ validada e integrada em `main` pelo [#40](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/40))

Entregas **obrigatórias**, reafirmadas pelo responsável em 2026-12-15. Evidências: [phase-6.md](testing/evidence/phase-6.md); operação: [observability.md](operations/observability.md); decisão: [ADR-010](adr/ADR-010-distributed-observability.md).

| Grupo | Itens | Estado | Evidência |
|---|---|---|---|
| OpenTelemetry | Instrumentação dos três serviços; **propagação do contexto entre Orders, Inventory e Payments** (HTTP, `traceparent` gravado no outbox e levado nos headers Kafka, reconstruído no consumidor, no worker de pagamentos e após restart) | ✅ | `MessageTracing`, `AbstractOutboxRelayIT` (+4), `OrderOutboxResilienceIT`, `PaymentFlowIT`, `SagaObservabilityIT` |
| Jaeger | **Traces reais dos três fluxos** e de uma falha prolongada com DLT e replay (cenário D: 37 spans, 1 raiz, 0 órfãos) | ✅ | [phase-6.md §2](testing/evidence/phase-6.md#2-traces-reais-dos-quatro-cenários-jaeger-api-v3), capturas A–D |
| Loki | **Logs JSON** com MDC; **correlação por `traceId`** nos 3 serviços; `orderId`, `eventId`, `correlationId`; sem dados sensíveis | ✅ | smoke de observabilidade (Loki por `trace_id` e por `orderId`), capturas |
| Prometheus | `/actuator/prometheus` nos três serviços com métricas coletadas; *gauges* e contadores da Fase 5 expostos | ✅ | `*FoundationIT.prometheusIsExposedNextToHealthAndInfoAndNothingElse`, smoke (`up == 1`) |
| Instrumentação | Kafka (producer/consumer, lag do broker, rebalances), Inbox (duplicatas), Outbox (estado, idade, publicações, atraso fato→ack), DLT (enviados, retidos, replays), reconciliação | ✅ | catálogo em [observability.md §5](operations/observability.md#5-métricas) |
| Métricas de negócio e erros | Compensações (`stock.release`), anomalias, erros por consumidor, pagamentos `UNKNOWN`, **duração da saga** por desfecho | ✅ | `saga.step`, `saga.duration`, dashboards |
| Histogramas | p50/p95 da saga, dos passos, do consumidor, do provider, do outbox (`histogram_quantile`) | ✅ | F6-D03 corrigido; consulta p95 no smoke |
| Cardinalidade | Nenhum id como label; ids só em spans e logs | ✅ | `SagaStepObserverTest`, `SagaObservabilityIT.metricsAreExposedWithBoundedLabelsOnly` |
| Grafana | 3 datasources (healthy), 4 dashboards como código com **dados reais** (61/63 consultas com dados, 0 inválidas) | ✅ | capturas; F6-D05 (OOM) e F6-D06 corrigidos |
| Alertas | 14 regras, limiares justificados ou marcados *DEMO*, sem canal externo | ✅ | `promtool check config` SUCCESS; captura `/alerts` |
| Compose | Perfil **`observability`** separado; perfil padrão inalterado; imagens fixadas; portas em `127.0.0.1`; senha do Grafana no `.env` | ✅ | smoke; `check-image-versions.sh` |
| Resiliência da telemetria | Backend de traces fora não afeta o negócio; exportação assíncrona com timeouts | ✅ | `SagaObservabilityIT.theSagaCompletesNormallyWhileTheTraceBackendIsDown`; F6-D01 corrigido |
| Testes | **E2E provando a propagação entre os três serviços** (5 testes); nenhuma regressão | ✅ no Claude Code (487 testes, 0 falhas) | gate completo |
| Entrega | README, READMEs dos módulos, ADR-010, diagramas, guia, roteiro, evidências e capturas; Tech Lead e Product Review; PR contra `main` | ✅ [#40](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/40) integrado (`db544e5`), 4 checks verdes | seção 9.1 |

**Pendências da Fase 6 (registradas, não descartadas):**

| ID | Tarefa | Prioridade | Fase | Status | Próxima ação |
|---|---|---|---|---|---|
| PEND-F6-01 | CI do PR da Fase 6 (os 4 jobs) no último commit | Crítica | 6 | ✅ VALIDADO: os 4 checks verdes no head `0df688a` (runs 49494672223 e 49494776209); merge `db544e5`; push de `main` verde | — |
| PEND-F6-02 | `traceId` no Problem Details (RFC 9457) das APIs | Baixa | 7 | ✅ VALIDADO no Claude Code (PR 1): nos três serviços, assertado em 400, 404 e 409 reais; commit `ed2afc0` | — |
| PEND-F6-03 | `/actuator/prometheus` numa porta de gerência ou rede interna em produção | Média | Pós-v1 | ✅ VALIDADO no Claude Code (PR 2): `management.server.port` 9081 a 9083; a porta da API responde 404 em `/actuator/**` e escuta só em loopback; Prometheus coleta pela porta de gerenciamento. Testes: `*FoundationIT`, `SagaObservabilityIT`, smoke 76/76 | — |
| PEND-F6-04 | Limiares *DEMO* dos alertas → SLOs medidos | Média | 7 | ✅ VALIDADO no Claude Code (PR 2): SLIs e SLOs candidatos com *burn rate*; os limiares que continuam *DEMO* estão justificados com os números do benchmark ([slos.md](operations/slos.md)) | Recalibrar com tráfego real |
| PEND-F6-05 | Jaeger persistente e *tail sampling* no Collector | Baixa | Pós-v1 | ⚪ NÃO INICIADO | Reavaliar fora do ambiente local |
| PEND-F6-06 | Voltar ao Jaeger mais recente quando o datasource Jaeger do Grafana usar a API v3 | Baixa | Pós-v1 | ⚪ NÃO INICIADO (fixado em 2.20.0, F6-D04). Reavaliado em 2027-01-02 com Grafana 13.4.1 e Jaeger 2.23.0: ainda incompatível na busca ([final-audit.md](testing/evidence/final-audit.md) §8.3) | Reavaliar a cada versão do Grafana |
| PEND-F6-08 | Teste automatizado do appender OTel/Logback (`2.34.0-alpha`) no CI | Média | 7 | ✅ VALIDADO no Claude Code (PR 1): `OpenTelemetryLogExportIT` com o `logback-spring.xml` real (registro exportado, trace e span corretos, MDC configurado sim, MDC não listado não); commit `df23043` | — |
| PEND-F7-01 | Alertas apontados pela revisão (F1 a F3): `DeadLetterRecordsRetained` dispara pelo nível e não pelo aumento; o `increase()` perde o primeiro evento de um contador criado no primeiro uso; faltam alertas de divergência com o provedor, *leases* vencidos e pagamentos atrasados | Média | 7 (PR 2) | ✅ VALIDADO no Claude Code (PR 2): chegadas novas na DLT por contador, nível só como informação; série nova detectada sem falso positivo após restart do Prometheus; alertas de divergência, *leases* vencidos, atrasos, compensação parada e falha do provedor. `alerts-test.yml` no CI; disparo e recuperação na stack real | — |
| PEND-F7-02 | Uniformizar as verificações de "mesmo fato" entre os serviços (revisão B, D4) | Baixa | 7+ | ⚪ NÃO INICIADO (registrado na PR 2) | Avaliar se a demonstração precisar |
| PEND-F7-03 | *Outcomes* da Inbox e dos casos de uso do Payments como *enum*, como no Orders e no Inventory (revisão B, D8) | Baixa | 7+ | ⚪ NÃO INICIADO | Um erro de digitação compilaria e pularia a métrica de anomalia |
| PEND-F7-04 | Exigir `causationId == null` em `orders.created` no Inventory e cruzar `aggregateId` com o *payload* nos consumidores (revisão B, D9) | Baixa | 7+ | ⚪ NÃO INICIADO | Os testes de contrato do produtor já cobrem o lado de quem publica |
| PEND-F7-05 | Métrica de atraso de consumo (tempo entre a publicação e o processamento) (revisão C, N6) | Baixa | Pós-v1 | ⚪ NÃO INICIADO | O *lag* em registros e o atraso do outbox existem |
| PEND-F7-06 | CVEs de pacotes do sistema e de binários auxiliares nas imagens de terceiros (Trivy: Kafka, Grafana, Jaeger, MySQL, PostgreSQL, Kafka UI) | Média | Contínuo | 🟡 RISCO ACEITO para a demo local (portas em `127.0.0.1`); reavaliado em 2026-12-31 com a base do dia ([final-audit.md](testing/evidence/final-audit.md) §6). Jaeger 2.20.0 medido de novo em 2027-01-02: 51 HIGH e 0 CRITICAL, todos com correção publicada, mas só em versões incompatíveis (PEND-F6-06) | Revisar a cada *patch* novo das linhas fixadas |
| PEND-FA-01 | Executar o README em macOS, em Windows/WSL e numa máquina com 4 GB | Média | Pós-auditoria | 🟢 IMPLEMENTADO / NÃO VALIDADO: bash 3.2 real e rede do Docker Desktop simulada, só em Linux | Rodar os passos 1 a 5 do README numa máquina de cada tipo e registrar o resultado |
| PEND-FA-02 | Higiene achada na auditoria do README: `scripts/benchmark/__pycache__/*.pyc` versionado e fora do `.gitignore`; lista de módulos sem `ops-cli` em `infrastructure-and-capacity.md` §5; tempo até a DLT (147 s a 171 s) desatualizado em `roteiros-video.md` | Baixa | Pós-auditoria | ⚪ NÃO INICIADO | Sem efeito na execução. Fica fora do PR do README para não misturar assuntos |
| PEND-F6-07 | Fragilidade de *timing* do portão de prontidão sob carga (F6-D08) | Baixa | 7 | ✅ investigado: sem carga concorrente, 9/9 nos dois gates; o portão falha fechado (seguro). Mantido como risco de ambiente | Ver phase-6.md §6 |

### Fase 7 — Revisão final de engenharia e portfólio

**Estado:** 🔵 em andamento. 7A integrada em `main` (#41); 7B integrada em `main` (#42, merge `44ecfb8`); 7C validada no Claude Code e num PR contra `main`; só falta a gravação do vídeo (P7-20).

**Só começa com autorização explícita do responsável.** O plano abaixo vem da verificação de `main` `db544e5`, depois do merge do [#40](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/40). Nenhum item está implementado. Cada frente cita as pendências de origem; nenhuma pendência some deste checklist sem evidência.

**Regras da fase:**
- **Escopo fechado:** nada de funcionalidade nova. Só correções de defeitos registrados, revisões com evidência e material de apresentação.
- **Arquitetura:** coreografia, contratos Kafka, bancos por serviço e mecanismos de confiabilidade não mudam. Uma mudança material exige ADR e aprovação.
- **Defeito de código:** teste vermelho → correção → teste verde → regressão completa.
- **Entrega:** **três PRs contra `main`, nesta ordem**, cada um com o gate completo e os 4 checks verdes.
  - **7A:** correções de código.
  - **7B:** revisões, *baseline* de performance e SLOs.
  - **7C:** material de apresentação.
  - Se o responsável preferir um único PR, vale a regra de "um PR por fase".

#### 7A — Correções de código (PR 1)

**Estado (2026-12-15):** P7-01 a P7-07 ✅ **validados no Claude Code** (gate `09ee230`: 512 testes, 0 falhas; smoke 70/70 e 33/33). PR [#41](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/41) aberto contra `main`, aguardando os 4 checks e o merge. Mais 9 achados da revisão independente corrigidos ou registrados ([final-review-pr1.md](testing/evidence/final-review-pr1.md)).

| ID | Escopo | Origem | Prioridade | Critério de aceite (verificável) | Evidência esperada |
|---|---|---|---|---|---|
| P7-01 | Worker de pagamento: exceção que não seja `ProviderCallException` deixa de retomar o pagamento para sempre | PEND-AUD-01 | **Alta** (fluxo de dinheiro) | 1) Teste que falha antes: o provedor lança `RuntimeException` → hoje o pagamento fica `PROCESSING` e é retomado a cada *lease*. 2) Depois da correção: no máximo N retomadas (N configurável, padrão documentado); em seguida o pagamento vai para **revisão manual** (`saga.payments.manual.review` sobe). 3) **Nunca** vira `DENIED` nem `AUTHORIZED` sem decisão do provedor. 4) Nenhuma segunda chamada com chave nova (a chave idempotente continua estável). 5) ADR-009/014 atualizados | `PaymentUseCasesTest` e `PaymentFlowIT` (MySQL real); regressão E2E-03/10 |
| P7-02 | Conferência incremental com o provedor | PEND-F5-01 | Média | 1) A reconciliação consulta só decisões novas desde a última marca, com orçamento de tempo por execução. 2) Teste que conta as chamadas ao provedor: com X decisões antigas já conferidas, a execução seguinte faz 0 chamadas a elas. 3) A divergência com o provedor continua detectada (teste existente da Fase 5 verde). 4) Reinício do serviço não pula decisões (marca durável ou janela de segurança documentada) | Testes do `ReconcilePaymentsUseCase` e IT |
| P7-03 | E2E-15 (queda do relay entre o *ack* do broker e o `SENT`) | PEND-AUD-02, D-AUD-01 | Média | **Decisão do responsável antes de codificar:** (a) *failpoint* só no perfil `test`, protegido por ArchUnit e por teste que prova que a configuração de produção não o carrega, com o E2E-15 num único teste; ou (b) aceitar a prova por composição já existente, com o E2E-15 marcado como validado por composição e a justificativa registrada | `E2E_SCENARIOS.md` com 19/20 validados (E2E-20 não aplicável) |
| P7-04 | Falha rápida sem senha do banco | PEND-F1-03 | Média | Os três serviços **não sobem** com a senha ausente ou vazia, com mensagem clara que diz qual variável falta (sem imprimir valor). Teste por serviço (contexto que falha com a mensagem esperada). O `init-env.sh` e o fluxo normal não mudam | Testes de configuração nos 3 serviços |
| P7-05 | `traceId` no Problem Details (RFC 9457) | PEND-F6-02 | Baixa | Toda resposta de erro 4xx/5xx dos três serviços traz `traceId` igual ao trace corrente quando o tracing está ativo, e não traz o campo (ou traz vazio, conforme o contrato decidido) quando não está. OpenAPI e exemplos atualizados | `*ControllerTest` e IT com tracing |
| P7-06 | Teste automatizado do appender OTel/Logback no CI | PEND-F6-08 (nova, verificação pós-merge) | Média | Teste que instala o `OpenTelemetryAppender` num SDK com exportador em memória e prova: 1) o registro de log carrega `trace_id`/`span_id` do span corrente; 2) só as chaves MDC de `captureMdcAttributes` viram atributos; 3) sem endpoint OTLP, o log no console continua. Ele quebra se um *bump* da linha `-alpha` mudar esse comportamento | Teste novo no `messaging-support`; CI verde |
| P7-07 | Helpers de teste duplicados | PEND-F1-04 | Baixa | Módulo `test-support` (só escopo `test`) com `bytes(UUID)`, consumo filtrado do Kafka e `RestClient` sem exceção. Refatoração **só de testes**, em commit próprio. **Mesma contagem de testes antes e depois**; ArchUnit prova que nenhum código de produção depende do módulo | `clean verify` com a contagem idêntica |

#### 7B — Revisões, performance e SLOs (PR 2)

**Estado (2026-12-15):** P7-08 a P7-12 e P7-14 ✅ **validados no Claude Code** (gate `ba06cf6`: 550 testes, 0 falhas; smoke 76/76 e 34/34; benchmarks e alertas na stack real), num único PR contra `main`. P7-13 continua **bloqueado** pelas decisões do responsável (licença e branches). Achados e evidências: [final-review-pr2.md](testing/evidence/final-review-pr2.md). A evidência de performance ficou em [performance-baseline.md](testing/evidence/performance-baseline.md), e não no `phase-7-performance.md` citado abaixo.

| ID | Escopo | Origem | Prioridade | Critério de aceite (verificável) | Evidência esperada |
|---|---|---|---|---|---|
| P7-08 | *Baseline* de performance | PEND-F2-06, PEND-F3-06, PEND-F4-04 | Média | Carga controlada e repetível (ferramenta escolhida e justificada, script versionado, 3 execuções). Medidas de p50/p95/p99 tiradas dos histogramas do Prometheus da Fase 6: `POST /api/v1/orders`, duração da saga por desfecho e contenção no produto concorrido. Ambiente e limites registrados (nuvem compartilhada ≠ produção). **Nenhum ajuste sem medida antes e depois** | `docs/testing/evidence/phase-7-performance.md` com números, método e consultas PromQL |
| P7-09 | Limiares dos alertas → SLOs medidos | PEND-F6-04 | Média | Cada alerta *DEMO* vira um limiar derivado da P7-08, com a fórmula registrada, ou continua *DEMO* com justificativa. `promtool` SUCCESS; smoke de observabilidade verde | `alerts.yml`, `observability.md §alertas` |
| P7-10 | Revisão de segurança | ADR-015, PEND-F6-03 | Alta | 1) Ameaças revisadas no ADR-015 (API sem autenticação, Actuator, Grafana, Kafka sem TLS, portas). 2) PEND-F6-03 decidido: porta de gerência separada documentada e testada **ou** registrada como pós-v1 com o risco. 3) Logs e spans sem dado sensível (consulta no Loki e no Jaeger por padrões de senha e cartão). 4) Varredura de vulnerabilidades das dependências e das imagens uma vez, como evidência de revisão; o achado alto/crítico vira pendência. 5) gitleaks no histórico completo | Seção de segurança na evidência da fase |
| P7-11 | Revisão final de arquitetura | Blueprint, ADR-001 a 017 | Alta | Matriz requisito → código → teste para os 3 serviços, a mensageria e a confiabilidade, com desvios justificados. ADRs com status atualizado. Regras ArchUnit cobrindo domínio sem infraestrutura e sem OpenTelemetry. Diagramas C4 e de componentes conferidos contra as classes reais | Matriz na evidência; `diagrams.md` |
| P7-12 | Revisão de dependências | Fase 6 (verificação pós-merge) | Média | Tabela de compatibilidade do Boot 4.2.0 e das linhas gerenciadas. Appender `2.34.0-alpha` ↔ OTel 1.68.0. Jaeger 2.20.0 fixado (PEND-F6-06). Imagens fixadas (`check-image-versions.sh` verde). Nenhuma troca de versão sem motivo, teste e registro | Tabela na evidência |
| P7-13 | Governança do repositório | PEND-GOV-04, PEND-GOV-07 | Média | 1) Licença escolhida pelo responsável e aplicada (`LICENSE` e seção no README). 2) Branches integrados e os do Dependabot sem PR apagados **só com autorização**, depois de conferir que não há trabalho exclusivo | API do GitHub |
| P7-14 | Consistência da documentação | Regras da seção 16 | Alta | README e READMEs dos módulos em PT-BR coerentes com o código. Contagens de testes só do último gate. Validadores de links e de Mermaid com 0 falhas. Nenhuma fase descrita com estado antigo | Saída dos validadores |

#### 7C — Material de apresentação (PR 3)

**Estado (2026-12-15):** P7-15 a P7-19 ✅ entregues no PR 3 (README, [diagramas](architecture/diagrams.md), [roteiros](presentation/roteiros-video.md), `scripts/demo-saga-flows.sh` executado na stack real, seção coreografia × orquestração no README). P7-20 (vídeo): ⚪ **não gravado**; roteiros, capturas reais e plano de gravação prontos. Escolha da licença (P7-13) segue com o responsável.

| ID | Escopo | Origem | Critério de aceite (verificável) |
|---|---|---|---|
| P7-15 | Guia didático em PT-BR | PEND-DOC-01, seção 13 | Cada conceito (saga, outbox, inbox, idempotência, concorrência, compensação, reconciliação, DLT/replay, observabilidade) ligado a classe e método, evento, teste e evidência real |
| P7-16 | Diagramas finais | Seção 13 | C4 (contexto, containers, componentes), sequências A/B/C, compensação, outbox/inbox, estados, recuperação e observabilidade, conferidos contra o código. Mermaid 0 falhas; versão exportada (PNG/SVG) para o vídeo |
| P7-17 | Roteiros | Seção 13 | Técnico (8–15 min) e LinkedIn (3–5 min): narração, tempos, telas, classes, eventos e a evidência de cada afirmação. Reaproveitam `observability-demo-script.md` e as 13 capturas da Fase 6 |
| P7-18 | Demonstrações reproduzíveis | Seção 13 | `demo-*.sh` para os fluxos A/B/C, falha prolongada → DLT → replay e investigação de um pedido, executados na nuvem com saída real registrada |
| P7-19 | Comparação com orquestração | Seção 13, FUT-07 | Seção com quando escolher cada uma, ligada ao ADR-001 e aos trade-offs medidos |
| P7-20 | Vídeo | Seção 13 | Ferramentas de captura e renderização verificadas. MP4 **só** se o ambiente gerar um arquivo real com demonstrações verificadas; senão, roteiro, diagramas, capturas e plano de gravação |

#### Gate final da Fase 7 (critério de conclusão do projeto)

1. `./mvnw clean verify` verde no último commit de cada PR (Spotless, SpotBugs 0, ArchUnit, Testcontainers, E2E).
2. `scripts/smoke-test.sh --with-services` e `scripts/observability-smoke.sh` verdes; `demo-*.sh` executados.
3. E2E 19/20 (ou E2E-15 decidido e registrado) e E2E-20 não aplicável.
4. Os 4 checks obrigatórios verdes em cada PR e o CI de push de `main` verde depois de cada merge.
5. Nenhuma pendência crítica ou alta aberta sem decisão registrada.
6. README, checklist, ADRs, diagramas e evidências coerentes com o código.
7. Material de vídeo entregue até **28/02/2027**.

**Fora da Fase 7 (pós-v1, registrados):**
- PEND-F6-03, se decidido como pós-v1 na P7-10.
- PEND-F6-05 (Jaeger persistente e *tail sampling*).
- PEND-F6-06 (Jaeger mais novo).
- PEND-F3-05 (desativação de produto).
- FUT-01 a FUT-09.

## 6. Tarefas por estado

| Estado | Tarefas |
|---|---|
| ✅ Concluídas e validadas | Fases 0 a 6, revisão final em 3 PRs; auditoria final (em `main` `acf048a`, CI verde); validação final em clone limpo; auditoria geral; branch padrão = `main`; proteção de `main` ativa; JSON Schemas 7/7; perfis Spring; *Dependency review* |
| 🔵 Em andamento | Correção da varredura de dependências: PR em revisão no GitHub; vídeo produzido, publicação no README pendente |
| ⚪ Pendentes | P7-20 (publicação do vídeo); PEND-FA-01; PEND-FA-02 e PEND-F7-02 a F7-06 (baixa severidade) |
| 🔴 Bloqueadas (decisão do responsável) | Licença (PEND-GOV-04); apagar branches antigos (PEND-GOV-07) |

## 7. Quality gates

| Gate | Onde | Último resultado | Estado |
|---|---|---|---|
| Build e testes unitários e de arquitetura | Claude Code (código de `main`) | 28/28, 2026-12-14T05:27:17Z | ✅ |
| Testes de integração (Testcontainers) | Claude Code (código de `main`) | 42/42, BUILD SUCCESS em 1min33s | ✅ |
| Build e integração | GitHub Actions, run de PR sobre `1b9bd6c` | [49217757576](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49217757576): jobs de build e integração com *success*. O run como um todo é *failure* por causa do Dependency review. | ✅ (jobs) |
| Build no GitHub Actions — `main` | GitHub Actions | Push em `401aed1` (depois do #14): [49224531762](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49224531762), success em gitleaks, build e integração; *Dependency review* não roda em push. O push anterior em `d8cfb70` ([49222485897](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222485897)) falhou no download do Maven (workflow antigo). | ✅ (jobs de push) |
| Build no GitHub Actions — correção do #14 | GitHub Actions | Push [49222564428](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222564428): success em todos os jobs do push. PR [49222991497](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49222991497): build, integração e gitleaks em success; *Dependency review* falhou. | ✅ (no branch do #14) |
| Branch padrão antigo | GitHub Actions | [49225667068](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49225667068) em `beb60be`: a guarda de tags reprovou (mysql 26.10.0.1, postgres 19.0 e kafka 4.4.0 só no Compose); continua igual em `09f0fc6` ([49278899111](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49278899111)) | 🔴 (PEND-GOV-05) |
| **Fase 2** — build, unitários, arquitetura e integração | Claude Code (`main` `1aa3e65`, Maven 3.10.3) | `./mvnw clean verify`: **177 testes** (102 + 75), 0 falhas, término 2026-12-14T08:11:36Z | ✅ |
| **Fase 2** — formatação (Spotless) e análise estática (SpotBugs) | Claude Code (mesmo `verify`) | Spotless sem violações; SpotBugs **0 achados** nos 4 módulos | ✅ |
| **Fase 2** — cobertura (JaCoCo, informativa) | Claude Code (`main` `1aa3e65`) | Linhas: `messaging-support` 85,7%, `orders-service` 95,3% | ✅ (sem meta) |
| **Fase 2** — smoke test com o fluxo de pedidos | Claude Code (stack Compose, `main` `1aa3e65`) | **34/34** (o relato anterior de "35/35" contava a linha de resumo; F2-D07) | ✅ |
| **Fase 2** — varredura de segredos | Claude Code | `check-secrets.sh` limpo antes de cada commit (arquivos *staged*); na árvore de trabalho, achados só em arquivos ignorados pelo git (`.env` local e `target/`) | ✅ |
| **Fase 3** — build, unitários, contrato, arquitetura e integração | Claude Code (branch da Fase 3, base `f2161fc`) | `./mvnw clean verify`: **315 testes** (182 + 133), 0 falhas, término 2026-12-14T22:33:45Z | ✅ |
| **Fase 3** — formatação e análise estática | Claude Code (mesmo `verify`) | Spotless sem violações; SpotBugs **0 achados** (8 `EI_EXPOSE_REP2` corrigidos com construtores *fail-fast*; exclusão `CT_CONSTRUCTOR_THROW` estendida às 6 classes `@Transactional` exatas) | ✅ |
| **Fase 3** — cobertura (JaCoCo, informativa) | Claude Code | Linhas: `messaging-support` 89,4%, `inventory-service` 95,7% (ramos 82,6%) | ✅ (sem meta) |
| **Fase 3** — concorrência real (PostgreSQL) | Claude Code (Testcontainers) | `StockConcurrencyIT` 6/6 (último item, overselling, duplicata concorrente, corrida confirmação × liberação, `lock_timeout`) | ✅ |
| **Fase 3** — smoke com o fluxo Orders → Kafka → Inventory | Claude Code (stack Compose, volumes recriados, 22:36:57Z) | **48/48** | ✅ |
| **Fase 3** — varredura de segredos e tags de imagem | Claude Code | `check-secrets.sh` limpo (arquivos *staged* e histórico); `check-image-versions.sh` ok | ✅ |
| **Fase 3** — CI do PR | GitHub Actions | [49411281626](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49411281626): os 4 jobs verdes no head `971bf53` | ✅ |
| **Fase 4** — build, unitários, contrato, arquitetura, integração e E2E | Claude Code (branch da Fase 4, commit `f2e94c8`) | `./mvnw clean verify`: **393 testes** (224 + 160 + 9 E2E), 0 falhas, término 2026-12-15T00:11:15Z | ✅ |
| **Fase 4** — formatação e análise estática | Claude Code (mesmo `verify`) | Spotless sem violações; SpotBugs **0 achados** (3 `CT_CONSTRUCTOR_THROW` do Payments na exclusão já existente, classes exatas) | ✅ |
| **Fase 4** — cobertura (JaCoCo, informativa) | Claude Code | Linhas: Orders 93,9%, Inventory 95,0%, Payments 87,8%, `messaging-support` 89,4% | ✅ (sem meta) |
| **Fase 4** — smoke com os fluxos A, B e C | Claude Code (stack Compose, volumes recriados, 2026-12-15T00:14Z) | **68/68** | ✅ |
| **Fase 4** — CI de push do branch | GitHub Actions | Push de `6f11167` ([49425068542](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49425068542)): **falha real** do Spotless (corrigida no `f2e94c8`). Push de `f2e94c8` ([49425382626](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49425382626)): attempt 1 falhou ao resolver o POM pai no Maven Central (transitório, PEND-CI-06); **attempt 2 verde** em build, integração (os mesmos 393 testes, com o E2E) e gitleaks | ✅ (attempt 2) |
| **Fase 4** — CI do PR #35 | GitHub Actions (head `f2e94c8`) | [49426917991](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49426917991): os 4 jobs verdes (o *Dependency review* também) | ✅ |
| **Fase 4** — CI de push de `main` (`cf248f0`) | GitHub Actions | [49426960539](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49426960539): build falhou nas attempts 1 e 2 por **HTTP 429 do Maven Central** (cache do repositório frio); integração não rodou; gitleaks verde | 🔴 (PEND-CI-06, sem defeito de código) |
| **Fase 4** — CI de push de `main` (`4c6d6d6`, depois do #36) | GitHub Actions | [49431538230](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49431538230): build, integração e gitleaks verdes | ✅ |
| **Fase 5** — regressão da Fase 4 antes de começar | Claude Code (`main` `4c6d6d6`) | `./mvnw clean verify`: 393 testes, 0 falhas | ✅ |
| **Fase 5** — build, unitários, contrato, arquitetura, integração e E2E | Claude Code (commit `8af2ab3`) | `./mvnw clean verify` no commit `8af2ab3`: **418 testes, 0 falhas** (230 unitários e de arquitetura + 173 de integração + 15 E2E), SpotBugs 0, Spotless ok, BUILD SUCCESS em 12:36 (término 2026-12-15T02:20:10Z). Depois dele entrou só o `f439ef5` (log do `ops-cli`, verificação do smoke e documentação), validado pelo módulo `ops-cli` (6 + 6, SpotBugs 0) e pelo smoke | ✅ |
| **Fase 5** — formatação e análise estática | Claude Code (mesmo `verify`) | Spotless sem violações; SpotBugs **0 achados** nos 7 módulos (2 `CT_CONSTRUCTOR_THROW` corrigidos tornando as classes `final`; **nenhuma exclusão nova**) | ✅ |
| **Fase 5** — cobertura (JaCoCo, informativa) | Claude Code | Linhas (ramos): `messaging-support` 82,1% (74,7%), Orders 92,4% (71,9%), Inventory 94,0% (80,8%), Payments 85,7% (69,0%), `ops-cli` 75,9% (58,2%). A queda no `messaging-support` (89,4% na Fase 4) vem dos jobs novos, exercitados nos serviços e no E2E e não nos testes do próprio módulo | ✅ (sem meta) |
| **Fase 5** — smoke com os fluxos A, B e C e as verificações da Fase 5 | Claude Code (stack Compose) | **70/70** (stack Compose com volumes novos, 2026-12-15T02:23Z; repetido com 70/70 depois da demonstração) | ✅ |
| **Fase 5** — demonstração da falha prolongada com a política de produção (~91 s) | Claude Code (stack Compose, `scripts/demo-long-outage.sh`) | 171 s até a DLT, replay auditado, pedido `CONFIRMED`, segundo replay sem efeito | ✅ |
| **Fase 5** — gates intermediários | Claude Code | Gate #1 parou no SpotBugs (F5-D02); #2 interrompido de propósito para aplicar a revisão (4 módulos de serviço verdes); #3 com 3 falhas no `ReliabilityIT` (F5-D01 e F5-D03, regressão de teste corrigida) | Registrado |
| **Fase 5** — CI do PR | GitHub Actions | [49448894094](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49448894094): os 4 jobs verdes no head `279e255`; o #37 foi integrado antes do fim (02:42:09Z × 02:57:19Z) | ✅ |
| **Fase 5** — CI de push de `main` (`a1a4bd6`) | GitHub Actions | [49448944418](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49448944418): build, integração e gitleaks verdes | ✅ |
| **Auditoria** — baseline de `main` | Claude Code (*worktree* limpo de `a1a4bd6`) | `./mvnw clean verify`: 418 testes, 0 falhas, SpotBugs 0 (término 03:44:17Z) | ✅ |
| **Auditoria** — gate com as correções | Claude Code | `./mvnw clean verify` no branch da auditoria: **426 testes, 0 falhas** (234 unitários e de arquitetura + 174 de integração + 18 E2E), SpotBugs 0, Spotless ok. O único arquivo alterado depois (`ReliabilityIT`, `0d2bf3a`) foi validado rodando de novo o módulo E2E inteiro: 18/18, BUILD SUCCESS às 04:05:57Z | ✅ |
| **Auditoria** — `actionlint` e `shellcheck` | Claude Code | `actionlint` 1.7.12 sem achados; `shellcheck` com 3 SC2337 corrigidos, depois sem achados | ✅ |
| **Auditoria** — smoke | Claude Code (stack Compose) | **70/70** com volumes novos (04:10Z), com os scripts corrigidos (SC2337); demonstração da falha prolongada repetida: DLT em 147 s, replay auditado → `CONFIRMED`, segundo replay sem efeito | ✅ |
| **Auditoria** — CI do PR #38 | GitHub Actions | [49464006426](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49464006426) (build, integração, gitleaks) e [49464006563](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49464006563) (*Dependency review*, workflow próprio): os 4 verdes no head `c292946`, terminados depois do merge | ✅ |
| **Fase 6** — `./mvnw clean verify` | Claude Code (branch `claude/phase-6-observability`, término 2026-12-15T08:03:55Z) | **487 testes, 0 falhas** (98+77+59+38+6 unitários; 57+39+55+29+6 integração; 23 E2E); SpotBugs 0 nos 5 módulos; Spotless ok; 15:06 min | ✅ |
| **Fase 6** — smoke de observabilidade | Claude Code (stack Compose `core` + `observability`, jars do gate) | **33/33** (`scripts/observability-smoke.sh`); 60/63 consultas dos dashboards com dados logo depois do restart, 0 inválidas | ✅ |
| **Fase 6** — smoke funcional com a instrumentação ligada | Claude Code | **70/70** (`smoke-test.sh --with-services`, perfis `demo,observability`) | ✅ |
| **Fase 6** — alertas, scripts e workflows | Claude Code | `promtool check config` SUCCESS (14 regras); `shellcheck -x` sem achados; `actionlint` 1.7.12 sem achados; `check-image-versions.sh` ok (Jaeger incluído) | ✅ |
| **Revisão final, PR 1** — `./mvnw clean verify` | Claude Code (*worktree* limpo, commit `09ee230`, término 2026-12-15T10:04:09Z) | **512 testes, 0 falhas** (296 + 192 + 24 E2E); SpotBugs 0; Spotless ok | ✅ |
| **Revisão final, PR 1** — smoke funcional e de observabilidade | Claude Code (stack Compose com volumes novos, *jars* do gate) | **70/70** e **33/33** | ✅ |
| **Revisão final, PR 1** — `actionlint`, `shellcheck`, imagens, links, Mermaid, gitleaks | Claude Code | Sem achados; 534 links, 0 quebrados | ✅ |
| **Revisão final, PR 1** — CI do PR | GitHub Actions | Aguardando os 4 checks | 🔵 |
| **Fase 6** — CI do PR #40 | GitHub Actions (head `0df688a`) | Push [49494672223](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49494672223) e PR [49494776209](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49494776209): os 4 checks verdes; `mergeable_state: clean` antes do merge | ✅ |
| **Fase 6** — CI de push de `main` (`db544e5`, depois do #40) | GitHub Actions | [49501058071](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49501058071): **verde** (build, integração com o E2E e gitleaks; término 09:05:34Z; mesmas contagens do gate: 278 unitários + 186 de integração + 23 E2E, SpotBugs 0) | ✅ |
| **Fase 6** — gate repetido no código integrado | Claude Code (*worktree* limpo de `db544e5`) | `./mvnw clean verify`: **487 testes, 0 falhas** (98+77+59+38+6 unitários e de arquitetura; 57+39+55+29+6 de integração; 23 E2E, com os 5 do `SagaObservabilityIT`); SpotBugs 0 nos 6 módulos; Spotless ok; BUILD SUCCESS em 15:21 (término 2026-12-15T09:06:34Z) | ✅ |
| **Fase 6** — configurações da observabilidade no código integrado | Claude Code (binários das próprias imagens) | `otelcol validate` ok; `promtool check rules` e `check config` SUCCESS (14 regras); `loki -verify-config` ok; `docker compose config` dos perfis `core` e `observability` ok; dashboards JSON válidos e reproduzidos byte a byte pelo gerador | ✅ |
| **Revisão final, PR 2** — `./mvnw clean verify` | Claude Code (*worktree* limpo de `ba06cf6`, término 2026-12-15T12:59:58Z, 16:35 min) | **550 testes, 0 falhas** (330 unitários e de arquitetura, 196 de integração, 24 E2E); SpotBugs 0; Spotless ok; JaCoCo de linhas entre 76,0% e 94,5% | ✅ |
| **Revisão final, PR 2** — smokes | Claude Code (stack recriada com volumes novos, perfis `demo,observability`, código final) | Funcional **76/76**; observabilidade **34/34** (depois da correção do Jaeger; antes, 33/34 pelo OOM) | ✅ |
| **Revisão final, PR 2** — alertas, dependências, scripts e workflows | Claude Code | `check-alert-rules.sh` (37 regras, testes `promtool` aprovados); disparo e recuperação na stack real; OSV 0 avisos; `actionlint`, `shellcheck`, `check-image-versions.sh`, `docker compose config` e gitleaks sem achados | ✅ |
| **Revisão final, PR 3** — `./mvnw clean verify` | Claude Code (*worktree* limpo de `6823442`, término 2026-12-15T18:33:04Z; os commits seguintes só alteram Markdown) | **550 testes, 0 falhas** (330 unitários e de arquitetura, 196 de integração, 24 E2E); SpotBugs 0 nos 5 módulos; JaCoCo de linhas 76,0 % (ops-cli) a 94,5 % (Inventory); Spotless aprovado |
| **Revisão final, PR 3** — stack real | Claude Code (volumes novos, perfis `demo,observability`) | Smoke funcional **76/76**; observabilidade **34/34**; `demo-saga-flows.sh` A/B/C conferidos (saldo `{3,0,0}` → `{2,0,1}`); `demo-long-outage.sh`: DLT em 152 s, nada reprocessa sozinho, 1 replay auditado → `CONFIRMED`, segundo replay publica 0 |
| **Revisão final, PR 3** — estáticos e documentação | Claude Code | shellcheck e actionlint 0; `docker compose config` (núcleo e `observability`); `check-alert-rules.sh` aprovado; OSV 156 dependências, 0 avisos; gitleaks antes de cada commit; links relativos 0 quebrados; Mermaid 16 blocos renderizados, 0 falhas; SVGs gerados e renderizados para conferência |
| **Auditoria final** — revalidação sobre `main` `eda1fa7` (commit `22252a8`) | Claude Code (clone limpo e stack Compose) | `./mvnw clean verify`: **575 testes, 0 falhas** (346 + 205 + 24 E2E), SpotBugs 0; smoke funcional **76/76** e de observabilidade **36/36**; três desfechos; DLT com 1 replay manual auditado; scripts em bash 5.2 e 3.2; 2027-01-02T05:33:18Z | ✅ |
| **Validação de `main` `74f335c`** | Claude Code (clone limpo e stack Compose) e GitHub Actions ([53302723027](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/53302723027)) | **575 testes, 0 falhas** nos dois ambientes; smokes **76/76** e **36/36**; três desfechos, DLT e 7 exercícios de falha; varredura com saídas 0, 1 e 2 ([final-audit.md §10](testing/evidence/final-audit.md)); 2027-01-02 | ✅ |
| **Baseline atual** — CI de push de `main` (`3672149`) | GitHub Actions | [49465146514](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49465146514): **426 testes** (234 + 174 + 18 E2E), SpotBugs 0, gitleaks verde | ✅ |
| **Fase 2** — CI do PR #17 | GitHub Actions (head `fa6b9f9`) | Push [49230509850](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49230509850): success em todos os jobs. PR [49230516137](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49230516137): gitleaks, build (29+55+3+3 testes) e integração (22+25+13+9) com success; *Dependency review* com failure: "Dependency graph is not enabled" | ✅ (jobs de código) · 🔴 Dependency review |
| Smoke test (stack completa, Fase 1) | Claude Code | 27/27, 2026-12-14T05:28:35Z | ✅ |
| Consistência de tags de imagem | CI e local | OK em `main` e no branch da Fase 2 (8.4.13, 18.7, 4.3.2); barra corretamente o branch antigo | ✅ |
| Varredura de segredos (gitleaks v8.30.1) | CI e local | Sem achados | ✅ |
| Dependency review | GitHub Actions | ✅ depois da ativação do graph: [49245885012](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49245885012), [49239400436](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49239400436), [49240954681](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49240954681). Antes: 403 *Forbidden*, run [49225501395](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49225501395) | ✅ |
| Secret scanning e push protection do GitHub | Configuração do repositório | Ativados | ✅ |
| Alertas do Dependabot e atualizações de segurança | Configuração do repositório | Desativados (a API responde 403) | ⚪ (D-GOV-02) |
| Execução no notebook pessoal | — | Não executado (não é requisito) | ⚫ |

## 8. Evidências

| Evidência | Local |
|---|---|
| Execução real da Fase 1 (build, testes, Compose, smoke, recuperação, memória, defeitos) | [testing/evidence/phase-1.md](testing/evidence/phase-1.md) |
| Revalidação do código de `main` (2026-12-14): 70 testes e 27/27 smoke | Esta seção e o PR de documentação |
| Execução real da Fase 2 (177 testes, smoke 34/34, análise estática, exemplos HTTP/MySQL/Kafka, logs, defeitos e revisão independente) | [testing/evidence/phase-2.md](testing/evidence/phase-2.md) |
| Arquitetura do Orders como implementada (diagramas e mapa de classes) | [architecture/orders-service.md](architecture/orders-service.md) |
| Contrato `orders.created` v1 | [contracts/events/orders.created/v1.schema.json](../contracts/events/orders.created/v1.schema.json) |
| Execução real da Fase 3 (315 testes, smoke 48/48, concorrência, Inbox, Outbox, DLT, exemplos HTTP/PostgreSQL/Kafka, defeitos e revisão independente) | [testing/evidence/phase-3.md](testing/evidence/phase-3.md) |
| Arquitetura do Inventory como implementada (sequências, locks, garantias com testes, mapa de classes) | [architecture/inventory-service.md](architecture/inventory-service.md) |
| Contratos dos eventos do Inventory e do lado consumidor | [contracts/README.md](../contracts/README.md) |
| Execução real da Fase 4 (393 testes, smoke 68/68, os três fluxos de ponta a ponta, cadeia de eventos, resposta perdida do provedor, defeitos e revisão independente) | [testing/evidence/phase-4.md](testing/evidence/phase-4.md) |
| Arquitetura do Payments como implementada (estados, duas etapas, falhas, provedor simulado) | [architecture/payments-service.md](architecture/payments-service.md) |
| Execução real da Fase 5 (falha prolongada → DLT → replay, injeção de falhas, reconciliação, revisão independente, proteção de `main` e licença) | [testing/evidence/phase-5.md](testing/evidence/phase-5.md) |
| Operação: retry, DLTs, replay, `PARKED`, reconciliação e retenção | [operations/dlt-runbook.md](operations/dlt-runbook.md) |
| Runs do GitHub Actions | [Página de Actions](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/workflows/ci.yml) |
| Versões efetivamente resolvidas | Spring Boot 4.2.1 · Spring 7.1.1 · Spring Kafka 4.2.1 · kafka-clients 4.4.0 · Hibernate 7.4.18 · Liquibase 5.0.5 · Jackson 3.1.9 · Tomcat 11.0.30 · HikariCP 7.1.0 · springdoc 3.3.1 · json-schema-validator 3.0.9 (só testes, Fase 2) · Testcontainers 2.0.5 · JUnit 6.1.3 · Mockito 5.24.0 · ArchUnit 1.5.1 · Maven 3.10.3 · imagens `apache/kafka:4.3.2`, `mysql:8.4.13`, `postgres:18.7` |
| Execução real da Fase 6 (traces A–D, Loki, Prometheus, Grafana, smoke, testes, defeitos, revisão independente) e verificação depois do merge (`db544e5`) | [testing/evidence/phase-6.md](testing/evidence/phase-6.md) |
| Revisão final, PR 1: revisão independente, achados, correções e gate | [final-review-pr1.md](testing/evidence/final-review-pr1.md) |
| Revisão final, PR 2: segurança, arquitetura, dependências, performance, SLOs e gate | [final-review-pr2.md](testing/evidence/final-review-pr2.md), [performance-baseline.md](testing/evidence/performance-baseline.md), [slos.md](operations/slos.md), [benchmark/](testing/evidence/benchmark/) |
| Revisão final, PR 3: apresentação do portfólio | [README](../README.md), [diagrams.md](architecture/diagrams.md), [roteiros-video.md](presentation/roteiros-video.md), [docs/assets/](assets/), [`scripts/demo-saga-flows.sh`](../scripts/demo-saga-flows.sh) |
| Auditoria final: instalação limpa, defeitos, falhas na stack real, gate e CVEs | [final-audit.md](testing/evidence/final-audit.md) |
| Operação da observabilidade e roteiro de demonstração | [operations/observability.md](operations/observability.md), [operations/observability-demo-script.md](operations/observability-demo-script.md) |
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
| [#14](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/14) Correção do download do Maven (PEND-CI-01) | `claude/ci-maven-wrapper-download` → `main` | Integrado (2026-12-14T06:06:07Z) | `f6f943e` |
| [#15](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/15) Sincronização deste checklist | `claude/docs-checklist-sync` → `main` | Integrado (06:07:12Z) | `401aed1` |
| [#16](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/16) `main` no branch antigo (aberto pelo responsável) | `main` → `claude/inspiring-tesla-28d0jj` | Integrado (06:16:11Z), **só no branch antigo** | `beb60be` |
| [#17](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/17) Fase 2 — Orders Service | `claude/phase-2-orders-service` → `main` | Integrado (2026-12-14T07:02:32Z, head `3654fa9`) | `f843e80` |
| [#19](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/19) branch de correções no branch antigo (aberto pelo responsável) | `claude/phase-2-review-fixes` → `claude/inspiring-tesla-28d0jj` | Integrado (07:54:46Z), **só no branch antigo**; foi o que ativou o novo `dependabot.yml` (o Dependabot lê o branch padrão) | `ade0b18` |
| [#18](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/18) `main` no branch antigo (aberto pelo responsável) | `main` → `claude/inspiring-tesla-28d0jj` | Integrado (07:29:46Z), **só no branch antigo**; o run do PR falhou na guarda de tags ([49235638014](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49235638014)) | `f6006fc` |
| [#26](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/26) Correções da revisão independente e gates de qualidade | `claude/phase-2-review-fixes` → `main` | Integrado (2026-12-14T08:05:36Z, head `a41fdcb`), **antes** de o CI de PR terminar | `18c54e2` |
| [#28](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/28) branch de registro → branch antigo (aberto pela interface às 08:19:06Z) | `claude/phase-2-consolidation-record` → `claude/inspiring-tesla-28d0jj` | Integrado pelo responsável (11:46:22Z), **só no branch antigo**; nada a fazer em `main` | — |
| [#29](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/29) Registro da consolidação da Fase 2 (só documentação) | `claude/phase-2-consolidation-record` → `main` | Integrado (2026-12-14T11:44:05Z); o run de PR reexecutado depois da ativação do graph ficou com os 4 jobs verdes ([49245885012](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49245885012)) | `37e3a2b` |
| [#30](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/30) `main` → branch antigo (aberto pelo responsável) | `main` → `claude/inspiring-tesla-28d0jj` | Integrado (11:46:19Z), **só no branch antigo**; o run do PR falhou na guarda de tags ([49278782204](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49278782204)), como esperado | `09f0fc6` |
| [#27](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/27) `claude/phase-2-orders-service` → `main` (base trocada pelo responsável às 11:46:45Z; antes mirava o branch antigo) | `claude/phase-2-orders-service` (`e9a9fdf`) → `main` | **Aberto**, `mergeable=false` (conflito). Comparado com `main`: 25 arquivos, +127/−549. Integrá-lo **removeria** o `OutboxRelayHealthIndicator`, os testes de regressão e o teste do 429, e **traria de volta** o `catch (Throwable)` e as exclusões amplas do SpotBugs. Não tem trabalho exclusivo: os 5 commits próprios têm versões revisadas em `main` (#26) | **Fechar sem merge** |
| [#32](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/32) branch da auditoria → branch antigo (aberto pela interface às 12:00:14Z) | `claude/governance-final-audit` → `claude/inspiring-tesla-28d0jj` | Integrado (12:00:28Z), **só no branch antigo**: repetição da causa raiz (PEND-GOV-01) | `30fae09` |
| [#33](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/33) Auditoria final de governança + `actions/cache@v6` | `claude/governance-final-audit` → `main` | Integrado (2026-12-14T12:29:03Z); push de `main` verde ([49286380936](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49286380936)) | `f2161fc` |
| [#34](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/34) Fase 3 — Inventory Service (aberto pelo responsável pela interface) | `claude/phase-3-inventory-service` → `main` | Integrado (2026-12-14T22:41:15Z, head `971bf53`); run de PR [49411281626](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49411281626) com os 4 jobs verdes | `2eb811a` |
| [#35](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/35) Fase 4 — Payments e saga completa (aberto pelo responsável pela interface) | `claude/phase-4-payments-saga` → `main` | Integrado (2026-12-15T00:13:00Z, head `f2e94c8`, 18 s depois da abertura); o run de PR [49426917991](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49426917991) terminou às 00:22:55Z com os 4 jobs verdes | `cf248f0` |
| [#36](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/36) Registro da Fase 4 e cache do CI com *fallback* | `claude/phase-4-records-…` → `main` | Integrado (2026-12-15T00:42:23Z); CI de push de `main` verde ([49431538230](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49431538230)) | `4c6d6d6` |
| [#37](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/37) Fase 5 — Reliability Engineering (aberto pelo responsável pela interface) | `claude/phase-5-reliability` → `main` | Integrado (2026-12-15T02:42:09Z, head `279e255`, 23 s depois da abertura); run de PR [49448894094](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49448894094) verde (4/4) | `a1a4bd6` |
| [#27](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/27) `claude/phase-2-orders-service` → `main` | — | **Fechado sem merge** (2026-12-15, auditoria): conteúdo válido já em `main` ou substituído de propósito; ver o comentário no PR | — |
| [#38](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/38) Auditoria geral: correções e cobertura E2E | `claude/audit-consolidation` → `main` | Integrado (2026-12-15T04:42:21Z, head `c292946`, antes do fim do job de integração do PR); os 4 checks terminaram verdes | `3672149` |
| [#39](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/39) Registros antes da Fase 6 (baseline 426, proteção, requisitos) | `claude/main-baseline-records` → `main` | Integrado (2026-12-15T05:18:09Z, head `fd45074`); push de `main` verde ([49469894557](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49469894557)) | `0bf5a4a` |
| [#40](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/40) Fase 6 — Observability Engineering | `claude/phase-6-observability` → `main` | Integrado pelo responsável (2026-12-15T08:48:33Z, head `0df688a`) **depois** dos 4 checks verdes (runs 49494672223 e 49494776209); push de `main` verde ([49501058071](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49501058071)) | `db544e5` |
| [#41](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/41) Revisão final, PR 1: correções e estabilização (aberto pelo responsável pela interface às 09:11:47Z) | `claude/phase-7-final-review` → `main` | Integrado (2026-12-15T10:43:14Z; árvore idêntica ao head `ec3c5fc`); push de `main` verde nos 3 jobs ([49521551100](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49521551100)) | `06b978b` |
| [#42](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/42) Revisão final, PR 2: segurança, arquitetura, performance e SLOs | `claude/final-review-pr2` → `main` | Integrado (2026-12-15T17:55:24Z, head `3da0baa`) depois dos 4 checks verdes; push de `main` verde nos 3 jobs ([49608443515](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49608443515)) | `44ecfb8` |
| [#43](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/43) Revisão final, PR 3: apresentação do portfólio | `claude/final-portfolio-presentation` → `main` | Integrado (2026-12-15T19:12:57Z, `bada129`) | — |
| [#44](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/44) Projeto do vídeo técnico de 5 minutos | `claude/video-presentation` → `main` | **Fechado sem merge** por decisão do responsável: o projeto de renderização não entra em `main` | — |
| [#53](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/53) Auditoria final de engenharia e de execução local | `claude/final-audit-fixes` → `main` | Integrado pelo responsável (2027-01-02T05:59:44Z; árvore idêntica ao head `0987b8f`) depois dos 4 checks verdes; push de `main` verde nos 3 jobs ([53257280368](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/53257280368)) | `acf048a` |
| [#54](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/54) Varredura de dependências em clone limpo | `claude/fix-dependency-scan-clean-clone` → `main` | Integrado pelo responsável (2027-01-02T13:17:33Z; árvore idêntica ao head `5e2cf51`) depois dos 4 checks verdes; push de `main` verde nos 3 jobs ([53302723027](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/53302723027)) | `74f335c` |
| [#55](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/55) Sincronização do README | `claude/readme-sync-final` → `main` | Integrado pelo responsável (2027-01-02T14:09:58Z; árvore idêntica ao head `4f89dd9`) com os 4 checks verdes; o job de integração do push falhou uma vez (PEND-CI-07) e passou na única reexecução | `feb0700` |
| [#56](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/56) Criação dos tópicos do Kafka | `claude/fix-topic-provisioning-race` → `main` | Aberto contra `main` nesta entrega. Não integrado | — |

### 9.2. PRs do Dependabot — análise

Todos têm como destino o branch padrão antigo (`claude/inspiring-tesla-28d0jj`), e **todos os 8 foram integrados lá** pelo responsável. **Nenhum está em `main`**: cada atualização só entra em `main` por um PR específico, depois de análise de compatibilidade.

| PR | Atualização | Situação | Análise | Recomendação / próximo passo |
|---|---|---|---|---|
| [#4](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/4) | `actions/upload-artifact` 4 → 7 | Integrado no branch antigo (`e976e79`) | *Major* em ação de CI; remove o aviso de depreciação do Node 20 | Trazer para `main` num PR `ci:` coordenado (o #14 já está integrado) |
| [#5](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/5) | `apache/kafka` 4.3.2 → 4.4.0 | Integrado no branch antigo (`fced007`); **reprova a guarda de tags ali** | Só o Compose mudou; os testes continuam na 4.3.2. D15 havia fixado a 4.3.2. | Não levar para `main` assim. Se adotar a 4.4.x: PR coordenado (Compose e testes) com os testes de integração verdes |
| [#6](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/6) | `actions/checkout` 5 → 7 | Integrado no branch antigo (`4ca67da`) | *Major* em ação de CI | Igual ao #4 |
| [#7](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/7) | `actions/dependency-review-action` 4 → 5 | Integrado no branch antigo | Não resolve a causa (o *Dependency graph* desativado) | Reavaliar depois de PEND-CI-02 |
| [#8](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/8) | `postgres` 18.7 → **19.0** | Integrado no branch antigo (`b310e15`); **reprova a guarda de tags ali** | *Major* do PostgreSQL: exige migrar os dados (`pg_upgrade` ou dump/restore); versão `.0` recente | Manter a 18.x em `main` na v1 (PEND-GOV-05) |
| [#9](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/9) | `actions/setup-java` 5 → 6 | Integrado no branch antigo (`a86ba51`) | *Major* em ação de CI | Igual ao #4 |
| [#10](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/10) | `mysql` 8.4.13 → **26.10.0.1** | Integrado no branch antigo; **reprova a guarda de tags ali** | Troca de linha de versão; sai da LTS 8.4; driver e Liquibase não avaliados | **Não levar para `main`**; manter a LTS 8.4 na v1 |
| [#11](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/11) | Maven 3.9.11 → 3.10.3 (wrapper) | Integrado no branch antigo | *Minor* do Maven; o enforcer aceita; a chave do cache do #14 muda junto | Candidato a PR próprio a partir de `main`, com o build completo verde |

Sugestão complementar (D-GOV-04): no `.github/dependabot.yml`, definir `target-branch: main` e ignorar atualizações *major* das imagens de banco e do Kafka.

### 9.3. PRs do Dependabot contra `main` (#20–#25)

Abertos depois que o `dependabot.yml` corrigido chegou ao branch padrão (#19). Todos alteram só CI ou o wrapper. Estado verificado na API em 2026-12-14 ~11:52Z.

| PR | Atualização | CI | Classificação | Recomendação |
|---|---|---|---|---|
| [#20](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/20) | `actions/checkout` 5 → 7 | build e integração ✅ | Compatível | **Integrado em `main`** (08:04:21Z, `4a051d5`) |
| [#21](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/21) | `actions/cache` 4 → 6 | 4 jobs ✅ contra `main` ([49239400436](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49239400436), attempt 2); depois o GitHub trocou a base para o branch antigo (*automatic_base_change*, 11:46:21Z) e o novo head `a9e4e5f` falha na guarda de tags do branch antigo ([49278899111](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49278899111)) | Compatível; a falha atual é do branch de destino, não da atualização | Integrado pelo responsável **no branch antigo** (11:47:35Z); a atualização chega a `main` pelo [#33](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/33) |
| [#22](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/22) | `actions/setup-java` 5 → 6 | 4 jobs ✅ ([49240954681](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49240954681), attempt 2) | Compatível | **Integrado em `main`** (11:45:35Z, `c4b41e3`) |
| [#23](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/23) | `actions/dependency-review-action` 4 → 5 | build e integração ✅ | Compatível | **Integrado em `main`** (11:42:42Z, `7311834`) |
| [#24](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/24) | `actions/upload-artifact` 4 → 7 | build e integração ✅ | Compatível; o rebase cobriu também o passo de cobertura do #26 (`main` tem 3 × `upload-artifact@v7`) | **Integrado em `main`** (11:42:27Z, `da4d4c4`) |
| [#25](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/25) | Maven 3.9.11 → 3.10.3 (wrapper) | um run ✅; outro 🔴 por HTTP 429 (infraestrutura) | Compatível com o enforcer e os plugins | **Integrado em `main`** (08:06:50Z, `1aa3e65`); gate local completo com 3.10.3 nesta rodada |
| [#46](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/46) | Spring Boot 4.2.0 → 4.2.1 | 4 jobs ✅ | *Patch*; Spring 7.1.1, Spring Kafka 4.2.1, Liquibase 5.0.5 | **Integrado em `main`** (2026-12-21, `7560568`) |
| [#47](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/47) | `lz4-java` 1.11.4 → 1.16.0 | 4 jobs ✅ | Compatível | **Integrado em `main`** (2026-12-25, `657ea03`) |
| [#48](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/48) | `snappy-java` 1.1.10.9 → 1.1.10.12 | 4 jobs ✅ | Compatível | **Integrado em `main`** (2026-12-27, `5c099f1`) |
| [#45](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/45) | `jaeger` 2.20.0 → 2.23.0 | *Build* 🔴 (guarda de tags) | **Incompatível**, testado na stack real: não inicia (`enable_mcp`) e, corrigido, a busca de traces do Grafana 13.4.1 responde 404 | **Fechado sem merge** (2027-01-02T10:12:00Z), com autorização do responsável; [motivo e risco residual](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/45#issuecomment-8304485247) (PEND-F6-06) |
| [#49](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/49) | Grafana 13.4.0 → 13.4.1 | 4 jobs ✅ | Compatível com o Jaeger 2.20.0 | **Integrado em `main`** (2026-12-31) |
| [#50](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/50) | `maven-wrapper` 3.3.4 → 3.4.0 | 4 jobs ✅ | Compatível; verificação SHA-256 preservada | **Integrado em `main`** (2026-12-31) |
| [#52](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/52) | `snappy-java` 1.1.10.12 → 1.1.10.13 | 4 jobs ✅ | Compatível | **Integrado em `main`** (2026-12-31) |
| [#51](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/51) | springdoc 3.3.0 → 3.3.1 | 4 jobs ✅ | Compatível; corrige o GHSA-x95v-pjqx-w86x | **Integrado em `main`** (2027-01-02, `eda1fa7`) |

## 10. Decisões pendentes

| ID | Decisão | Recomendação |
|---|---|---|
| D-GOV-01 | Branch padrão do repositório | ✅ **Decidida**: `main` é o branch padrão desde 2026-12-14. Apagar os branches já integrados e o antigo é a PEND-GOV-07, só com autorização |
| D-GOV-02 | Ativar o *Dependency graph* (e, opcionalmente, os alertas e as atualizações de segurança do Dependabot) | ✅ **Graph ativado** (2026-12-14); *Dependency review* verde. Alertas e atualizações de segurança do Dependabot continuam desativados (opcional: Settings → Code security → *Dependabot alerts*) |
| D-GOV-03 | Correção do download do Maven no CI | ✅ **Decidida**: PR #14 integrado (`f6f943e`) |
| D-GOV-04 | Configuração do Dependabot | `target-branch: main` e regras `ignore` para *major* das imagens de banco e do Kafka |
| D-GOV-05 | Licença do repositório (público, ainda sem `LICENSE`) | Escolher uma licença (por exemplo, MIT ou Apache-2.0). Sem licença, terceiros não têm permissão de reutilização. |
| D-GOV-06 | Tratamento dos 8 PRs do Dependabot integrados só no branch antigo | Ver PEND-GOV-03, PEND-GOV-05 e a seção 9.2 |
| D-NEXT | Início da Fase 2 (Orders Service) | ✅ Autorizada em 2026-12-14 e executada (integrada pelos #17 e #26) |
| D-GOV-07 | Registro do [#32](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/32) | Integrado só no branch antigo (`30fae09`); nada a desfazer, porque o mesmo conteúdo vai para `main` pelo #33 |
| D-NEXT-3 | Início da Fase 3 (Inventory Service) | ✅ Autorizada em 2026-12-14 (opção 2: começar com o PR explicitamente contra `main`) e executada |
| D-NEXT-4 | Início da Fase 4 (Payments e saga completa) | ✅ Autorizada em 2026-12-14 e executada (integrada pelo #35) |
| D-NEXT-5 | Início da Fase 5 (Reliability Engineering) | ✅ Autorizada em 2026-12-15 e executada (PR da Fase 5) |
| D-GOV-08 | Proteção de `main` (ruleset com os 4 checks) | ✅ **Aplicada pelo responsável**: ruleset `main-protection` ativo, conferido pela API no início da Fase 6 e de novo em 2026-12-15 depois do #40 (4 checks `strict`, sem *force push*, sem exclusão, sem *bypass*) |
| D-NEXT-6 | Início da Fase 6 (Observability) | ✅ Autorizada em 2026-12-15 e executada (integrada pelo [#40](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/40)) |
| D-AUD-01 | Ponto de falha injetável no relay para o E2E-15 (PEND-AUD-02) | ✅ **Resolvida** (2026-12-15): o responsável autorizou um *failpoint* só de teste; não foi necessário, porque o estado de um relay morto depois do *ack* é reproduzido no banco e o relay vivo age sobre ele. Nenhum código de teste em produção |
| D-NEXT-7 | Início da Fase 7 e formato da entrega | ✅ **Autorizada** em 2026-12-15: três PRs sequenciais (correções; segurança, arquitetura e performance; README e apresentação), cada um a partir do `main` atualizado depois do merge do anterior |
| D-SEC-01 | `/actuator/prometheus` em produção (PEND-F6-03) | Recomendação: documentar e testar `management.server.port` separado num perfil sem efeito no ambiente local, ou registrar como pós-v1 com o risco. Decidir na P7-10 |

## 11. Riscos

| ID | Risco | Impacto | Mitigação |
|---|---|---|---|
| R-CI-01 | Download do Maven pelo wrapper falhando em rajadas no GitHub Actions | O build não roda no CI | **Mitigado**: PR #14 integrado (cache e tentativas limitadas com código HTTP registrado) |
| R-CI-02 | Dependency review bloqueado | Não há verificação automática de vulnerabilidades nos PRs | **Mitigado**: graph ativado, check verde |
| R-GOV-01 | Branch padrão divergente de `main` | Dependabot e novos PRs apontam para o branch errado | **Mitigado**: o branch padrão é `main` desde 2026-12-14 (PEND-GOV-01) |
| R-GOV-02 | Repositório público sem licença | Portfólio sem permissão clara de reutilização | D-GOV-05 |
| R-GOV-03 | Branch padrão com Compose incompatível (MySQL 26.10, PostgreSQL 19 e Kafka 4.4 só no Compose) | Quem clona o repositório pelo branch padrão recebe uma stack que não bate com os testes; volumes do PostgreSQL 18 não abrem no 19 | **Mitigado**: o branch padrão é `main` (PEND-GOV-05 ✅); o branch antigo fica só como histórico até a PEND-GOV-07 |
| R-CI-03 | Ações em versões *major* antigas (avisos de depreciação do Node 20) | Quebra futura do CI | **Mitigado** em `main` (#20, #22, #23, #24); `actions/cache@v6` no PR da auditoria final |
| R-01 | Linha de estoque concorrida sob lock pessimista | Throughput no mesmo produto | [Blueprint §24](architecture/phase-0-blueprint.md#24-risks-and-trade-offs) |
| R-02 | Estoque preso enquanto um pagamento está `UNKNOWN` | Disponibilidade de estoque | Reconciliação por consulta (Fase 4) e sinais `saga.payments.unknown`/`saga.inventory.reservations.aged` (Fase 5); nada é liberado por tempo (D14); FUT-04 |
| R-PLAN-01 | Outbox com lease e fencing no caminho crítico (Fase 2) | Atraso no cronograma | **Mitigado**: outbox validado na Fase 2 nos dois bancos; a Inbox fica para o início da Fase 3 |
| R-F2-01 | Tabela `outbox_events` cresce sem limite (linhas `SENT` nunca apagadas) | Disco e tempo de claim no longo prazo | **Mitigado** na Fase 5 (PEND-F2-04): purga de `SENT` com mais de 7 dias, com índice de apoio |
| R-F2-02 | Swagger UI exposto em qualquer ambiente | Superfície de ataque se o serviço for publicado | **Mitigado** na Fase 4 (PEND-F2-03): só no perfil `demo` |
| R-F2-03 | Pedidos ficam `PENDING` até a Fase 4 | Demonstração parcial da saga | **Resolvido** na Fase 4: os três fluxos terminam `CONFIRMED` ou `CANCELLED` |
| R-12 | Hardware pessoal limitado | Demonstração local restrita | Validação e capturas na nuvem |
| R-F3-01 | Produto quente serializado no lock pessimista (R-01) | Vazão menor no mesmo produto; sob contenção forte, `lock_timeout` vira retry | Aceito no ADR-007; PEND-F3-06 mede antes de mudar |
| R-F3-02 | Indisponibilidade do banco maior que ~91s manda para a DLT as mensagens em retry | Sagas paradas até o replay | **Tratado** na Fase 5: replay manual auditado (`ops-cli`, ADR-017) e sinais (`saga.dlt.records`, `stalled_since`). Continua **manual**, por decisão |
| R-F3-03 | Saga incompleta até a Fase 4 (`inventory.reserved` sem consumidor; pedidos `PENDING`) | Demonstração parcial; reservas `RESERVED` acumulam no ambiente de demo | **Resolvido** na Fase 4 |
| R-F4-01 | Pagamento `UNKNOWN` por muito tempo segura a reserva (R-02) | Estoque preso enquanto o provedor não responde | Reconciliação automática (5 s → 5 min) e marcação para revisão manual depois de 30 min; painel e runbook na Fase 5 (PEND-F4-02); TTL com anulação é pós-v1 (FUT-04) |
| R-F4-02 | Saga leva ~1,5 s no caminho feliz por causa do *polling* (worker 1 s, relays) | Latência percebida na demonstração | Aceito (D12, ADR-005); CDC (FUT-02) e baseline (PEND-F4-04) ficam para depois |
| R-F4-03 | Maven Central limitando a taxa (429) com o cache do CI frio (PEND-CI-06) | `main` vermelho sem defeito de código | **Mitigado**: `main` verde em `4c6d6d6`; *fallback* do cache conferido no CI do PR da Fase 5 |
| R-F5-01 | Replay chega a todos os grupos do tópico original | Um evento reprocessado pode estacionar na DLT de outro serviço | Inbox descarta duplicatas; runbook manda conferir o `inventory` depois do replay (ADR-017) |
| R-F5-02 | Tópico de auditoria com fator de replicação 1 | Perder o tópico faz todo registro parecer nunca reprocessado | A Inbox continua impedindo o efeito duplicado; replicação 3 em produção |
| R-F5-03 | Conferência com o provedor repete consultas (PEND-F5-01) | Carga num provedor real | Janela incremental antes de um provedor real (P7-02) |
| R-F6-01 | Appender OTel/Logback numa linha `-alpha` (2.34.0-alpha) | Um *bump* pode mudar configuração ou atributos e parar a exportação de logs sem nenhum check vermelho | Versão fixada e alinhada com o OTel 1.68.0 do Boot; o log no console não depende dele; teste no CI (PEND-F6-08, P7-06) |
| R-F6-02 | Jaeger fixado na 2.20.0 pela compatibilidade com o Grafana 13.4 | Sem as correções das versões mais novas (Trivy: 51 avisos HIGH na 2.20.0 contra 25 na 2.23.0, nenhum CRITICAL) | Reavaliar a cada versão do Grafana (PEND-F6-06); traces guardados só em memória no ambiente local |

## 12. Próxima ação

1. **Responsável:** revisar e integrar o PR da varredura de dependências depois dos 4 checks verdes. Escolher a licença (PEND-GOV-04) e autorizar ou não a limpeza de branches (PEND-GOV-07).
2. **Publicar o vídeo** no README (P7-20): depende do upload do MP4 pelo responsável. Nada mais de código está planejado para a v1; os itens de baixa severidade (PEND-F7-02 a F7-06), PEND-FA-01 e as melhorias futuras ficam registrados.

## 13. Preparação da documentação e do vídeo

Etapa executada **depois** das fases técnicas, com evidências obtidas no ambiente de nuvem. A demonstração não depende de rodar a stack completa no notebook. Cada explicação precisa corresponder ao código realmente implementado. O material final ainda não foi produzido; as Fases 2, 3 e 4 já preservaram evidências reais reutilizáveis.

| Entregável | Estado | Observação |
|---|---|---|
| Diagrama C4 (contexto e containers) | 🔵 EM ANDAMENTO | Versões de design em [diagrams.md](architecture/diagrams.md); atualizar com o código real |
| Arquitetura dos microsserviços (componentes internos) | 🔵 EM ANDAMENTO | Versão de design; atualizar com classes reais |
| Diagramas de sequência dos três fluxos (sucesso, falha de estoque, falha de pagamento) | 🔵 EM ANDAMENTO | Conferidos contra o código e exercitados pelos E2E na Fase 4 ([diagrams.md §4–7](architecture/diagrams.md)); sequência das duas etapas do pagamento em [payments-service.md §3](architecture/payments-service.md#3-processamento-em-duas-etapas-adr-009-d12); falta a versão didática |
| Kafka e contratos de eventos | 🔵 EM ANDAMENTO | [event-catalog.md](events/event-catalog.md); exemplo real de `orders.created` (headers, chave e valor) em [phase-2.md §3.4](testing/evidence/phase-2.md#34-registro-no-kafka-orderscreated); schema v1 |
| Transactional Outbox (diagrama e explicação) | 🔵 EM ANDAMENTO | Diagramas de sequência e de estados, e tabela de garantias com testes, em [orders-service.md §2–3](architecture/orders-service.md#2-criação-de-um-pedido-http--mysql--kafka); falta a versão didática |
| Transactional Inbox (diagrama e explicação) | 🔵 EM ANDAMENTO | Sequências com a Inbox e o caso de duplicata em [inventory-service.md §2–3](architecture/inventory-service.md#2-reserva-orderscreated--decisão-durável); exemplo real da 2ª entrega descartada em [phase-3.md §3.5](testing/evidence/phase-3.md#35-compensação-com-o-evento-entregue-duas-vezes) |
| Controle de concorrência | 🔵 EM ANDAMENTO | Ordem dos locks, porquê da consulta depois do lock e `StockConcurrencyIT` em [inventory-service.md](architecture/inventory-service.md); falta a versão didática |
| Idempotência (HTTP, consumo, provedor) | 🔵 EM ANDAMENTO | As três implementadas e demonstradas: HTTP (Fase 2), Inbox nos três consumidores (Fases 3–4), chave estável no provedor com resposta perdida reconciliada sem segunda cobrança ([phase-4.md §3.5](testing/evidence/phase-4.md#35-resposta-do-provedor-perdida-perfil-demo-customerid-com-sim-timeout-)); falta a versão didática |
| Compensações | 🔵 EM ANDAMENTO | Fluxo completo demonstrado na stack real (Fase 4): recusa → liberação uma vez → cancelamento só depois da evidência ([phase-4.md §3.4](testing/evidence/phase-4.md#34-fluxo-c--pagamento-recusado-e-compensação)); falta a versão didática |
| Reconciliação | 🔵 EM ANDAMENTO | Implementada e demonstrada na Fase 5: [diagrama 9](architecture/diagrams.md#9-reconciliação-local--diagnostica-não-decide), [runbook §5](operations/dlt-runbook.md#5-sinais-da-reconciliação-local-o-que-olhar) e log real do pedido parado em [phase-5.md §1.1](testing/evidence/phase-5.md#11-a-mesma-falha-com-a-política-de-produção-stack-compose); falta a versão didática |
| Observabilidade (traces, logs, métricas) | ✅ VALIDADO (Fase 6) | Traces reais dos cenários A–D, Loki por `trace_id`/`orderId`, 4 dashboards com dados reais e alertas: [phase-6.md](testing/evidence/phase-6.md), capturas em [img/](testing/evidence/img/), roteiro em [observability-demo-script.md](operations/observability-demo-script.md) |
| Testes de falha demonstráveis | 🔵 EM ANDAMENTO | Fase 2: broker pausado e reinício; Fase 4: resposta perdida do provedor, provedor indisponível e Payments parado; **Fase 5:** falha prolongada → DLT → replay ([diagrama 8](architecture/diagrams.md#8-sequência--falha-prolongada--dlt--replay-auditado-e2e-12)), Kafka, MySQL e PostgreSQL congelados, `kill -9` e compensação com o Inventory fora (`ReliabilityIT`, [phase-5.md](testing/evidence/phase-5.md)) |
| Evidências reais (capturas, logs e traces sem segredos) | 🔵 EM ANDAMENTO | Fase 2: HTTP, MySQL, Kafka, logs e [captura do OpenAPI](testing/evidence/img/phase-2-orders-openapi.png). Fase 6: 13 capturas reais (5 do Jaeger, 4 dashboards, 2 do Loki, 2 do Prometheus) em [img/](testing/evidence/img/), conferidas em `main` `db544e5`. Falta a seleção final para o roteiro (P7-17) |
| Explicação das principais classes (com caminho e método) | 🔵 EM ANDAMENTO | Mapas em [orders-service.md §4](architecture/orders-service.md#4-mapa-para-a-explicação-em-vídeo), [inventory-service.md §6](architecture/inventory-service.md#6-mapa-para-a-explicação-em-vídeo) e [payments-service.md §6](architecture/payments-service.md#6-mapa-para-a-explicação-em-vídeo) |
| Justificativas arquiteturais (ligadas aos ADRs) | 🔵 EM ANDAMENTO | ADRs 001–017 existem (017: replay auditado das DLTs); ligar ao código real |
| Trade-offs da coreografia | 🔵 EM ANDAMENTO | [ADR-001](adr/ADR-001-choreographed-saga.md) |
| Comparação com orquestração | ⚪ NÃO INICIADO | Base para o projeto futuro |
| Guia didático em PT-BR (30 tópicos) | ⚪ NÃO INICIADO | — |
| Roteiro técnico detalhado (8–15 min): narração, tempos, telas, classes, eventos, evidências e transições | ⚪ NÃO INICIADO | — |
| Roteiro resumido para o LinkedIn (3–5 min) | ⚪ NÃO INICIADO | — |
| Material visual reutilizável (diagramas exportados) | ⚪ NÃO INICIADO | — |
| Cenários de demonstração reproduzíveis (`scripts/demo-*.sh`) | 🔵 EM ANDAMENTO | `scripts/demo-long-outage.sh` (Fase 5): congela o PostgreSQL, mostra a DLT, a ausência de recuperação automática e o replay auditado com a política de produção; saída real em [phase-5.md §1.1](testing/evidence/phase-5.md#11-a-mesma-falha-com-a-política-de-produção-stack-compose) |
| Verificação das ferramentas de captura e renderização disponíveis | ⚪ NÃO INICIADO | — |
| Vídeo demonstrativo (MP4), **somente se o ambiente permitir gerar um arquivo real** com demonstrações verificadas | ⚪ NÃO INICIADO | Caso contrário: roteiro, diagramas, capturas reais e plano de gravação |

## 14. Cronograma até 28/02/2027

| Fase | Janela planejada | Dependência | Estado |
|---|---|---|---|
| 0 — System Design | dez/2026 | — | Validada |
| 1 — Foundation | dez/2026 | Fase 0 | Validada |
| 2 — Orders | 04/01 – 15/01/2027 (executada em 14/12/2026) | Autorização (recebida) e D-GOV-03 (integrada) | Validada e integrada em `main` (#17 + #26) |
| 3 — Inventory | 18/01 – 29/01/2027 (executada em 14/12/2026) | Fase 2 (outbox) | Validada e integrada em `main` (#34) |
| 4 — Payments & Saga | até 29/01/2027 (executada em 14–15/12/2026) | Fases 2 e 3 | Validada e integrada em `main` (#35) |
| 5 — Reliability | 01/02 – 10/02/2027 (executada em 15/12/2026) | Fase 4 | Validada e integrada em `main` (#37) |
| 6 — Observability | 08/02 – 17/02/2027 | Fase 4 (pode sobrepor com a 5) | Validada e integrada em `main` ([#40](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/40), 2026-12-15, antecipada) |
| 7 — Revisão & portfólio | 18/02 – 28/02/2027 (pode começar antes, com autorização) | Fases 5 e 6 (integradas) | Não iniciada; plano P7-01 a P7-20 na seção 5 |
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
12. **README fiel.** Nenhuma funcionalidade planejada aparece como implementada. O README principal e os dos módulos afetados são revisados **em toda entrega** (funcionalidade, endpoint, contrato, migration, configuração, tecnologia, teste ou correção relevante), sem esperar pedido. Números de testes e comandos sempre atuais.
13. **Nenhum PR com erro conhecido (regra de 2026-12-14).** Antes de abrir ou atualizar um PR: `./mvnw spotless:apply`, `./mvnw clean verify` (compilação, testes unitários e de integração, ArchUnit, Spotless, SpotBugs, JaCoCo), `scripts/check-image-versions.sh`, `scripts/check-secrets.sh`, smoke test com os serviços rodando, links da documentação, releitura dos arquivos e busca de referências impactadas. Se algo falhar: causa raiz, correção, teste de regressão e novo gate completo. Nunca remover testes, enfraquecer asserções, usar `continue-on-error` ou desativar verificações para obter verde.
14. **Checks de PR.** Depois de abrir o PR, conferir os jobs exclusivos de PR (ex.: *Dependency review*) **no último commit**. Com qualquer check obrigatório vermelho, o PR fica marcado como não pronto e o merge não é solicitado; se a causa for configuração do GitHub, o procedimento é registrado aqui.
15. **Padrões de engenharia.** Clean Code, SOLID, DDD e arquitetura hexagonal revisados em toda entrega (responsabilidade, coesão, acoplamento, testabilidade, extensibilidade, resiliência, observabilidade, segurança, manutenibilidade), com ArchUnit onde for possível e revisão independente em mudanças críticas (idempotência, concorrência, transações, compensações).

16. **Sem PRs desnecessários (regra de 2026-12-14).** Antes de abrir um PR, auditar os abertos. Registro de resultados e documentação acompanham o PR existente da mudança, nunca um PR só para isso. Um PR novo só com escopo distinto, base `main` explícita e justificativa. Bloqueios são corrigidos no próprio PR.

### 16.1. Checklist obrigatório na descrição de cada PR de fase

Marcar somente o que estiver comprovado. Um PR com bloqueio crítico não resolvido não é declarado pronto para merge.

```markdown
- [ ] Objetivo da fase atendido
- [ ] Código revisado após persistência
- [ ] Referências impactadas verificadas
- [ ] Testes unitários executados
- [ ] Testes de integração executados
- [ ] Testes de contrato aplicáveis executados
- [ ] Testes E2E aplicáveis executados
- [ ] Smoke test executado com os serviços rodando
- [ ] Formatação (Spotless) e análise estática (SpotBugs) aprovadas
- [ ] Tratamento de erros revisado
- [ ] Segurança revisada
- [ ] Arquitetura revisada
- [ ] Documentação atualizada
- [ ] Checklist mestre atualizado
- [ ] Pendências registradas
- [ ] Tech Lead Review concluído
- [ ] Product Manager Review concluído
- [ ] README e READMEs dos módulos revisados
- [ ] Segredos verificados (gitleaks)
- [ ] CI do **último commit** verificado, incluindo os jobs exclusivos de PR
- [ ] Nenhum check obrigatório vermelho (senão: PR marcado como não pronto e bloqueio registrado)
```

## 17. Registro por fase (20 pontos)

Cada fase iniciada ganha uma coluna, preenchida com evidências. As Fases 5 a 7 recebem a coluna quando forem iniciadas.

| Ponto | Fase 0 | Fase 1 | Fase 2 | Fase 3 | Fase 4 |
|---|---|---|---|---|---|
| 1. Planejado | Discovery, produto, arquitetura, contratos, ADRs | Fundação: build, 3 serviços, bancos, Kafka, Compose, testes, CI | 59 itens da [seção 5 — Fase 2](#fase-2--orders-service--validada-e-integrada-em-main) (57 planejados + revisão independente e gates estáticos) | 35 itens da [seção 5 — Fase 3](#fase-3--inventory-service--validada-e-integrada-em-main) | 39 itens da [seção 5 — Fase 4](#fase-4--payments-service-e-saga-completa--validada-e-integrada-em-main) |
| 2. Iniciado | Sim | Sim | Sim (2026-12-14, autorizado) | Sim (2026-12-14, autorizado com o PR explicitamente contra `main`) | Sim (2026-12-14, autorizado; branch a partir de `main` `2eb811a`) |
| 3. Implementado | 26 documentos | Ver [Fase 1](#fase-1--foundation--infrastructure) | Domínio, casos de uso, REST, MySQL, idempotência, outbox (writer e relay no `messaging-support`), contrato `orders.created` v1, smoke | Domínio, casos de uso, migrations 0003–0006, JDBC com lock, Inbox, Outbox, 3 consumers, retry/DLT, REST, 5 JSON Schemas, smoke | Payments completo (domínio, worker em duas etapas, provedor simulado, migrations, outbox), 4 consumers do Orders com lock, `orders.confirmed`, perfis, `e2e-tests`, smoke dos 3 fluxos |
| 4. Efetivamente testado | Links, Mermaid e consistência | 70 testes, smoke 27/27, recuperação ao vivo | 177 testes no total (107 novos), smoke 34/34, broker pausado, reinício, concorrência, análise estática | 315 testes no total (138 novos), smoke 48/48, concorrência real, broker pausado, reinício do consumer, DLT | 393 testes no total (78 novos), 9 E2E com os jars reais, smoke 68/68, concorrência real nos 3 serviços |
| 5. Validado | 33/34 itens | 39/42 itens | 58/59 itens (falta o PR: bloqueado pelo *Dependency review*) | 33/35 itens (faltam o CI do PR e o merge) | 39/39 itens |
| 6. Falta implementar | JSON Schemas restantes (PEND-F0-01) | Spring profiles (PEND-F1-01) | Nenhum item da fase; Inbox é da Fase 3 (PEND-F2-01) | Nenhum item da fase; reconciliação e replay da DLT são da Fase 5 (PEND-F3-02, F3-03) | Nenhum item da fase; reconciliações operacionais, replay de DLT e injeção de falhas são da Fase 5 (PEND-F4-02, F4-03, F3-03) |
| 7. Implementado, não validado | — | — | — | Confirmação e compensação com produtores reais (só com eventos dos testes até a Fase 4) | — |
| 8. Problemas identificados | — | Download do Maven no CI (resolvido no #14); *Dependency graph* desativado | 6 na entrega (F2-D01 a D06), 9 na revisão independente (R2-01 a R2-09), 4 do SpotBugs e 1 de documentação (F2-D07); todos corrigidos | 5 na implementação (F3-D01 a D05) e 14 na revisão independente (R3-01 a R3-14) | 4 na fase (F4-D01 a D04) e 13 na revisão independente (R4-01 a R4-13); 1 falha real de formatação no CI do branch |
| 9. Correções necessárias | — | PEND-CI-02 | Nenhuma em aberto | Nenhuma em aberto (3 riscos baixos aceitos e documentados) | Nenhuma em aberto |
| 10. Débitos técnicos | — | PEND-F1-03, PEND-F1-04, PEND-CI-04 | PEND-F2-02 a PEND-F2-06 e PEND-F2-08; PEND-F1-04 cresceu | PEND-F3-02 a PEND-F3-06; PEND-F1-04 | PEND-F1-03 e PEND-F1-04 (adiados de novo, com justificativa); PEND-F4-02 a F4-04 |
| 11. Decisões pendentes | — | D-GOV-01, 02, 04, 05 e 06 | D-NEXT-3, PEND-GOV-06 | D-NEXT-4, PEND-GOV-04, PEND-GOV-06 | PEND-GOV-04, PEND-GOV-06; autorização da Fase 5 |
| 12. Testes a criar | — | — | Nenhum da fase. Os consumidores dos cenários E2E-05/07/15 entram nas Fases 3–5. | E2E de ponta a ponta (Fase 4) | E2E-11, 12 e 18 e as partes de falha de E2E-05/06/07/15/19 (Fase 5) |
| 13. Testes a executar | — | Run completo verde no CI (PEND-CI-03) | Nenhum; o run de PR completamente verde depende de PEND-CI-02 | CI do PR da Fase 3 | CI de push de `main` depois do PR de registro (PEND-CI-06) |
| 14. Evidências | [phase-1.md](testing/evidence/phase-1.md) | [phase-1.md](testing/evidence/phase-1.md); runs na [seção 7](#7-quality-gates) | [phase-2.md](testing/evidence/phase-2.md); [orders-service.md](architecture/orders-service.md) | [phase-3.md](testing/evidence/phase-3.md); [inventory-service.md](architecture/inventory-service.md) | [phase-4.md](testing/evidence/phase-4.md); [payments-service.md](architecture/payments-service.md) |
| 15. Commits | `36770fb`…`25bd006` | `4da1db0`…`592c8f1`; CI `79acabc` | #17: `a76d365`…`3654fa9`; revisão: `5cab529` (style) … `a41fdcb`, integrados por #26 | Ver o PR da Fase 3 (commits separados por responsabilidade) | `4a1ac29`…`f2e94c8` (contratos, Payments, Orders, Inventory, E2E, scripts, docs, estilo), integrados pelo #35; registro final e correção do cache no PR de registro |
| 16. Pull Requests | [#2](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/2) (integrado) | [#1](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/1), [#12](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/12), [#14](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/14), [#15](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/15) (integrados) | [#17](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/17) e [#26](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/26) (integrados em `main`); [#19](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/19) (branch antigo) | PR da Fase 3 → `main` (aberto)  | [#35](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/35) (integrado); PR de registro → `main` (aberto) |
| 17. GitHub Actions | Não se aplica (só documentação) | `main` verde nos jobs de push; *Dependency review* bloqueado | push de `1aa3e65` ([run 49241068446](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49241068446)): gitleaks, build (Spotless + SpotBugs 0 + 102 testes) e integração (177 testes, Maven 3.10.3) verdes, artefatos de testes e cobertura publicados | Pendente (PEND-F3-01) | PR [49426917991](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49426917991) com os 4 jobs verdes; push de `main` vermelho por 429 (PEND-CI-06) |
| 18. Dependências entre fases | — | Fase 0 | Fase 1 integrada; CI corrigido (#14) | Fase 2 integrada; #33 integrado | Fase 3 integrada (#34) |
| 19. Riscos para a próxima fase | — | — | Inbox e lock pessimista no caminho crítico da Fase 3; R-F2-01 e R-F2-02 | R-F3-01 a R-F3-03; PEND-F2-08 (concorrência no Orders) antes do primeiro consumer do Orders | R-F4-01 a R-F4-03; injeção de falhas é o caminho crítico da Fase 5 |
| 20. Próximas tarefas | — | PEND-CI-02/03 | Ver [Próximos passos](#próximos-passos-em-ordem-de-prioridade) | Fase 4 (ver [Próximos passos](#próximos-passos-em-ordem-de-prioridade)) | Fase 5 (ver [Próximos passos](#próximos-passos-em-ordem-de-prioridade)) |

## 18. Diagnóstico de governança do GitHub (2026-12-14, ~08:30Z)

Feito com a API do GitHub e o Git, sem abrir nenhum PR novo. O objetivo é que cada PR aberto tenha uma ação concreta e um responsável.

### 18.1. Estado do repositório

| Item | Estado real | Evidência |
|---|---|---|
| `main` | `1aa3e65`: Fases 0–2, correções da revisão (#26), `actions/checkout` 5→7 (#20) e Maven 3.10.3 (#25) | `git rev-parse origin/main` |
| Branch padrão | **`claude/inspiring-tesla-28d0jj`** (antigo) | API `default_branch` |
| Branch antigo | `ade0b18`. A mais do que `main`, só tem bumps de ações (também nos PRs #22–#24 contra `main`) e imagens incompatíveis (MySQL 26.10, PostgreSQL 19, Kafka 4.4); falta nele a correção do 429. **Nenhum trabalho válido exclusivo.** | `git diff origin/main origin/claude/inspiring-tesla-28d0jj` |
| Proteção de `main` | **Nenhuma**. O ruleset `prr` (29453624) está `disabled`, não inclui nenhum branch e só tem as regras `deletion` e `non_fast_forward`. | API `branches/main/protection` 404; `rulesets/29453624` |
| *Dependency graph* | **Desativado**: o SBOM responde 404 e `security_and_analysis` não o lista | API |
| Permissões da sessão | O token tem `admin` no GitHub, mas o **proxy da sessão bloqueia escritas de configuração** ("Repository settings writes are not permitted through this proxy", HTTP 403 ao tentar `default_branch=main`). Reexecutar jobs é permitido. | Resposta da API |
| Imagens em `main` | `mysql:8.4.13`, `postgres:18.7`, `apache/kafka:4.3.2`; guarda de tags OK | `scripts/check-image-versions.sh` |

### 18.2. Matriz dos PRs abertos

| # | Título | Base | Head (SHA) | Checks no head | Conflito | Mergeable (GitHub) | Causa do bloqueio | Correção necessária | Responsável | Recomendação |
|---|---|---|---|---|---|---|---|---|---|---|
| [#29](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/29) | Registro da consolidação da Fase 2 (+ este diagnóstico) | `main` ✅ | `claude/phase-2-consolidation-record` | push e PR: build, integração e gitleaks ✅; **Dependency review 🔴** ([PR run 49243363640](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49243363640)) | Não | `true` / `unstable` | *Dependency graph* desativado | Ativar o *Dependency graph* e reexecutar o job | **Proprietário** | **Manter.** Integrar quando o *Dependency review* ficar verde. |
| [#30](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/30) | "Main": sincronização `main` → branch antigo (aberto pela interface às 08:27:55Z) | **branch antigo** ❌ | `main` (`1aa3e65`) | — | **Sim** | `false` / `dirty` | Conflita com a documentação e o `ci.yml` do branch antigo; sincronizar o branch antigo não é mais necessário, porque `main` é a fonte de verdade | Nenhuma | Proprietário | **Fechar sem merge** (nada se perde; `main` não muda) |
| [#28](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/28) | Mesmo branch do #29 | **branch antigo** ❌ | idem | idem | **Sim** | `false` / `dirty` | Base errada: aberto pela interface, que sugere o branch padrão; conflita com a documentação do branch antigo | Nenhuma: duplicado do #29 com base errada | Proprietário | **Fechar sem merge** (o conteúdo está no #29) |
| [#27](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/27) | Fase 2 (versão `e9a9fdf`) | **branch antigo** ❌ | `claude/phase-2-orders-service` (`e9a9fdf`) | build, integração e gitleaks ✅ | **Sim** | `false` / `dirty` | Base errada e **código superado**: `catch (Throwable)` no agendador e exclusões amplas do SpotBugs, substituídos em `main` (#26) | Nenhuma: tudo o que é útil já está em `main` | Proprietário | **Fechar sem merge** |
| [#24](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/24) | `actions/upload-artifact` 4→7 | `main` ✅ | `3080c22` | push ✅; PR: build 🔴 por **HTTP 429** do Maven Central ao resolver o POM pai, com Maven 3.9.11, 11 s antes do #25; job reexecutado nesta auditoria; Dependency review 🔴 | Não | `true` / `unstable` | Infraestrutura (limite de taxa) + *Dependency graph* | Reexecução (feita); *Dependency graph* | Claude (reexecução) / Proprietário | **Manter**. Integrar depois do *Dependency graph*; o Dependabot atualiza o 3º `upload-artifact@v4` ao rebasear. |
| [#23](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/23) | `actions/dependency-review-action` 4→5 | `main` ✅ | `c92bff3` | build e integração ✅; Dependency review 🔴 | Não | `true` / `unstable` | *Dependency graph* | *Dependency graph* | Proprietário | **Manter** |
| [#22](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/22) | `actions/setup-java` 5→6 | `main` ✅ | `f1e7a96` | build e integração ✅; Dependency review 🔴 | Não | `true` / `unstable` | *Dependency graph* | *Dependency graph* | Proprietário | **Manter** |
| [#21](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/21) | `actions/cache` 4→6 | `main` ✅ | `2bc9bfa` (18 commits atrás de `main`) | push ✅; PR: build 🔴 por HTTP 429 no download do wrapper; **reexecutado nesta auditoria: build ✅ na 2ª tentativa** (run 49239391713, *attempt* 2); Dependency review 🔴 | Não | `true` / `unstable` | Infraestrutura + *Dependency graph* | Reexecução (feita); *Dependency graph* | Claude / Proprietário | **Manter** |

Nenhum PR aberto do Dependabot mexe em MySQL, PostgreSQL ou Kafka: a configuração que só permite *patches* está em `main` e no branch padrão. Os saltos incompatíveis existem **só** no branch antigo, que não é integrado em `main`.

### 18.3. Por que tantos PRs ficaram bloqueados (causa raiz)

1. **Branch padrão errado.** A interface do GitHub sugere o branch padrão como base, e por isso #19, #27 e #28 foram abertos contra o branch antigo. O Dependabot também lê a configuração do branch padrão, o que gerou #4–#11 contra o branch antigo.
2. ***Dependency graph* desativado.** O *Dependency review* falha em **todo** PR, então nenhum PR fica totalmente verde. Como `main` não tem proteção, o GitHub permite o merge mesmo assim, e o critério "verde" ficou ambíguo.
3. **Merges antes de o CI terminar.** O #17 foi integrado antes das correções da revisão, e o #26 antes de o próprio CI de PR terminar. Isso exigiu um PR de correções, verificações posteriores e PRs de registro.
4. **Prática de Claude que ampliou o problema:** abrir PRs separados para registrar resultados de CI e reconstruir branches quando a base mudou. A regra 16 abaixo corrige isso.
5. **Rajadas de runs** (merges e rebases do Dependabot ao mesmo tempo) provocaram HTTP 429 no Maven Central. O wrapper já respeita o `Retry-After`; na resolução de dependências, o Maven 3.10.3 de `main` já retenta 429 por padrão (`aether.transport.http.retryHandler.*`, conferido no `maven-resolver-api-2.0.27.jar`). A falha do #24 ocorreu com o 3.9.11.

### 18.4. Ações do proprietário (configuração, não código)

| Ação | Onde no GitHub | Efeito |
|---|---|---|
| 1. Trocar o branch padrão para `main` | **Settings → General → Default branch** → ícone de troca → `main` → *Update* | Novos PRs passam a sugerir a base `main`; o Dependabot passa a ler a configuração de `main` |
| 2. Ativar o *Dependency graph* | https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/settings/security_analysis (link dado pela própria mensagem de erro do job) → **Dependency graph → Enable** | O *Dependency review* passa a funcionar; depois, **Re-run failed jobs** em #29 e nos PRs do Dependabot |
| 3. Fechar **#27**, **#28** e **#30** sem merge | Página de cada PR → *Close pull request* | Remove os PRs com base errada e código superado (nada se perde: está em `main` ou no #29) |
| 4. Proteger `main` | **Settings → Rules → Rulesets**: editar o `prr` (incluir o branch `main`, *Enforcement: Active*) e adicionar *Require status checks to pass* com os 4 jobs do `ci.yml` | O merge só fica possível com o CI verde, e a política deixa de depender de disciplina |
| 5. (Opcional) Apagar o branch antigo depois do item 1 | **Branches** → `claude/inspiring-tesla-28d0jj` → excluir | Impede novos destinos errados. Antes, confirmar que nada exclusivo é necessário (ver 18.1). |

### 18.5. Conformidade arquitetural de `main` (`1aa3e65`)

| Requisito do blueprint e dos ADRs | Estado em `main` | Evidência | Desvio e justificativa |
|---|---|---|---|
| Saga **coreografada**, sem orquestrador (ADR-001) | ✅ | Nenhum coordenador no código | — |
| 3 bancos exclusivos (ADR-003) | ✅ | `orders_db` MySQL, `inventory_db` PostgreSQL, `payments_db` MySQL, com usuários isolados (`SharedMySqlIsolationIT`) | — |
| Sem HTTP síncrono entre serviços | ✅ | Nenhum `RestClient`, `WebClient` ou `RestTemplate` no código de produção | — |
| Hexagonal; domínio sem frameworks (ADR-002) | ✅ | `HexagonalArchitectureTest` sem camadas vazias no Orders | — |
| Sem entidades de domínio compartilhadas (D4) | ✅ | `messaging-support` só tem infraestrutura (`MessagingSupportArchitectureTest`) | — |
| Regras fora de controllers e listeners | ✅ | Controller fino; sem listeners até a Fase 3 | — |
| Os 7 tópicos | ✅ | Declarados pelos donos; smoke 34/34 | — |
| Transactional Outbox, lease, fencing, retry (ADR-005) | ✅ | Testes nos dois bancos | Refinamentos documentados no ADR-005: claim ordenado pelo índice; autorização retriável (o blueprint §12.1 a listava como não retriável) |
| Idempotência durável, `Idempotency-Key` (§13) | ✅ | `OrderApiIT` (10 requisições concorrentes geram 1 pedido) | — |
| Inbox, DLQ, timeout, reconciliação | ⚪ Fases 3–5 | — | Planejado |
| Observabilidade (OTel, Jaeger, Loki, Grafana) | ⚪ Fase 6 | — | Planejado |
| Gates (JUnit, Mockito, Testcontainers, ArchUnit, Spotless, SpotBugs, JaCoCo) | ✅ | `clean verify` e CI de `main` | Ferramentas novas aprovadas na regra de 2026-12-14 |
| Versões | Java 21, Spring Boot 4.2.0, Maven 3.10.3, Kafka 4.3.2, MySQL 8.4.13, PostgreSQL 18.7 | `pom.xml`, wrapper, `compose.yaml` | Maven 3.9.11 → 3.10.3 (#25, *minor*, validado: gate local e CI de `main` verdes) |

**Nenhuma alteração material de arquitetura** foi feita nesta auditoria.

### 18.6. A Fase 3 pode começar? (avaliação de ~08:30Z; ver a 18.7)

**Ainda não.** Falta:
1. Ações 1 e 2 da seção 18.4 (branch padrão e *Dependency graph*).
2. Reexecutar o *Dependency review* do #29 e integrá-lo.
3. Fechar #27, #28 e #30 (todos com base no branch antigo).

Com isso, `main` fica como fonte de verdade, com CI totalmente verde e nenhum PR bloqueado por causa conhecida. Do lado do código, a Fase 2 está consolidada e verificada em `main` (177 testes, smoke 34/34, CI de push verde).

### 18.7. Auditoria final depois das mudanças de configuração (2026-12-14, ~11:52Z)

Feita só com a API do GitHub e `git`, sem abrir PR durante a auditoria.

**Configuração**

| Item | Estado | Evidência |
|---|---|---|
| *Dependency graph* | ✅ Ativo | `GET /dependency-graph/sbom`: 46 pacotes |
| Branch padrão | 🔴 Ainda `claude/inspiring-tesla-28d0jj` | `GET /repos/...`: `default_branch` (~11:52Z) |
| Proteção de `main` | 🔴 Nenhuma; ruleset `prr` desativado | PEND-GOV-06 |
| Alertas do Dependabot | ⚪ Desativados (opcional) | `GET /vulnerability-alerts`: 403 |

**`main` e CI**

| SHA | Origem | CI de push |
|---|---|---|
| `da4d4c4` | merge do #24 (11:42:27Z) | cancelado por concorrência (substituído) |
| `7311834` | merge do #23 (11:42:42Z) | cancelado por concorrência |
| `37e3a2b` | merge do #29 (11:44:05Z) | cancelado por concorrência |
| **`c4b41e3`** | merge do #22 (11:45:35Z) | ✅ [49278766443](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49278766443): gitleaks, build (Spotless, SpotBugs, unitários e arquitetura) e integração verdes |

Versões em `main`: Java 21, Spring Boot 4.2.0, Maven 3.10.3, `apache/kafka:4.3.2`, `mysql:8.4.13`, `postgres:18.7`; ações `checkout@v7`, `setup-java@v6`, `upload-artifact@v7`, `dependency-review-action@v5`, `cache@v4` (v6 no PR da auditoria).

**Reexecuções (só os jobs que falharam por configuração)**

| Run | PR | Antes | Depois (attempt 2) |
|---|---|---|---|
| [49245885012](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49245885012) | #29 (head `cb64cd8`) | *Dependency review* 🔴 (graph desativado) | 4 jobs ✅ |
| [49239400436](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49239400436) | #21 (head `2bc9bfa`, base `main`) | *Dependency review* 🔴 | 4 jobs ✅ |
| [49240954681](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49240954681) | #22 (head `f1e7a96`) | *Dependency review* 🔴 | 4 jobs ✅ |

**Falhas que permanecem e causa**

| Run | Onde | Causa | Problema de código em `main`? |
|---|---|---|---|
| [49278782204](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49278782204) | PR #30 (`main` → branch antigo) | Guarda de tags: Compose do branch antigo com MySQL 26.10, PostgreSQL 19.0 e Kafka 4.4.0 | Não; é o branch antigo (PEND-GOV-05) |
| [49278899111](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49278899111), [49278908563](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49278908563) | #21 depois da troca automática de base | Mesma guarda de tags | Não |

**PRs abertos depois da auditoria:** [#27](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/27) (fechar, código superado; não tem trabalho exclusivo que falte em `main`) e [#33](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/33) (este registro, base `main`). O [#21](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/21) foi integrado no branch antigo às 11:47:35Z, e o [#32](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/32), aberto pela interface a partir do branch deste registro, também foi integrado lá às 12:00:28Z: a mesma causa raiz do PEND-GOV-01. O branch antigo também não tem: dos seus 8 commits fora de `main`, 5 têm equivalentes em `main` e 3 são as imagens incompatíveis.

**Conformidade arquitetural:** nenhuma mudança de código desde a [seção 18.5](#185-conformidade-arquitetural-de-main-1aa3e65): de `1aa3e65` a `c4b41e3` só mudaram documentação e versões de ações do GitHub. Saga coreografada, bancos exclusivos, hexagonal verificada pelo ArchUnit, 7 tópicos e Outbox com lease e fencing continuam como antes.

**A Fase 3 pode começar?** Do lado do código e do CI, **sim**: Fase 2 validada em `main`, com CI de PR e de push verdes. **Falta uma ação de configuração:** tornar `main` o branch padrão (PEND-GOV-01). Sem ela, o Dependabot e a interface do GitHub continuam sugerindo o branch antigo como base de PRs, que foi a causa raiz dos PRs com destino errado. Recomendado também fechar o #27 e proteger `main`.
