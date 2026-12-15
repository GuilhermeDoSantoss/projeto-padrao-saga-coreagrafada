# Evidências da Fase 5 — Reliability Engineering

> Execuções reais no ambiente de nuvem do Claude Code, em 2026-12-15, no branch `claude/phase-5-reliability` (base `main` `4c6d6d6`). Nada aqui foi executado no notebook pessoal. Decisões: [ADR-014](../../adr/ADR-014-timeouts-retries-reconciliation.md) e [ADR-017](../../adr/ADR-017-dlt-replay-operations.md). Operação: [runbook](../../operations/dlt-runbook.md).

## 0. Pré-condições verificadas antes de começar

| Verificação | Resultado |
|---|---|
| `origin/main` | `4c6d6d6` (merge do [#36](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/36), registros da Fase 4 e cache do CI); o [#35](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/35) (Fase 4) já estava integrado (`cf248f0`) |
| CI de push de `main` em `4c6d6d6` | [49431538230](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49431538230): build, integração e gitleaks **verdes**. Isso encerra o vermelho por HTTP 429 de `cf248f0` |
| Regressão da Fase 4 em `main` (Claude Code) | `./mvnw clean verify`: **393 testes, 0 falhas** (BUILD SUCCESS em 7:51) |
| Branch padrão | `main` (API `default_branch`, conferido de novo nesta fase) |

## 1. A lacuna dos ~91 s, demonstrada

Política real (lida de `DeadLetterErrorHandlers` e `saga.messaging.consumer.retry.*`): backoff exponencial de 1 s, multiplicador 2, máximo de 30 s, *jitter* de 0,5 s e **8 entregas**. As esperas somam 1+2+4+8+16+30+30 = **91 s**. Depois disso, a mensagem vai para `<tópico>.<serviço>.dlt` com `x-error-category`.

`ReliabilityIT.anOutageLongerThanTheRetryBudgetParksTheEventAndTheAuditedReplayRecoversItOnce` reproduz exatamente o cenário pedido:
1. O PostgreSQL do Inventory é congelado (`docker pause`) e um pedido é criado.
2. O consumidor esgota as tentativas, e o `orders.created` vai para `orders.created.inventory-service.dlt` (`TECHNICAL`, `ELIGIBLE`).
3. Com o banco ainda fora, o portão de prontidão recusa o replay; um replay forçado sem portão volta para a DLT (`PARKED_AGAIN`, `x-replay-count=1`).
4. O banco volta. **O evento continua na DLT**: depois de 5 s com a readiness em `200`, a reserva ainda não existe, e a reconciliação do Orders marca o pedido em `stalled_since` (o status continua `PENDING`).
5. O replay auditado ignora o registro já reprocessado e reprocessa o novo. A saga conclui (`CONFIRMED`, saldos `3/0/2`) e o `status` mostra `CONSUMED`.
6. Um segundo replay não publica nada. Uma republicação duplicada do mesmo evento é consumida pelo grupo do Inventory (o teste espera o offset confirmado passar dela) **sem efeito**: 1 reserva, 1 pagamento, eventos únicos.

### 1.1. A mesma falha com a política de produção (stack Compose)

`scripts/demo-long-outage.sh`, rodado em 2026-12-15 entre 02:23:46Z e 02:26:56Z, com os serviços no perfil `demo` e o retry de produção (8 entregas). A saída abaixo é a real, sem as linhas de configuração da JVM do ambiente de nuvem:

```text
== 1. a product with 5 units
product 01a27783-5a3a-71c3-b0e3-75accd42172f
== 2. PostgreSQL (Inventory) frozen; an order is placed
order 01a27783-5a66-7566-bef3-1bf633c52c53: PENDING
== 3. waiting for the Inventory consumer to give up (8 deliveries, ~91 s of backoff)
parked after 171 s
- orders.created.inventory-service.dlt:0:0  key=<o orderId do passo 2>
    event      orders.created 01a27783-5a6a-7569-9832-79eb5d7142ba (correlation 01a27783-5a66-7566-bef3-1bf633c52c53)
    origin     orders.created:2:0  group inventory-service.orders.created  parked at 2026-12-15T02:26:33.294Z
    failure    TECHNICAL org.springframework.transaction.CannotCreateTransactionException: Listener method 'void io.github.guilhermedosantoss.sagacommerce.inventory.infrastructure.messaging.InventoryEventListeners.onOrdersCreated(org.apache.kafka.clie...
    replays    0
    decision   ELIGIBLE - transient failure; origin orders.created
== 4. PostgreSQL is back: nothing reprocesses the parked event by itself
Inventory readiness: UP; order 01a27783-5a66-7566-bef3-1bf633c52c53 is still PENDING
== 5. audited replay with the readiness gate
REPLAYED orders.created.inventory-service.dlt:0:0 event 01a27783-5a6a-7569-9832-79eb5d7142ba - orders.created:2:1
1 replayed, 0 failed, 0 in doubt, 0 not replayed
== 6. the saga completes
order 01a27783-5a66-7566-bef3-1bf633c52c53: CONFIRMED
1 audited replay(s) of orders.created.inventory-service.dlt
CONSUMED orders.created.inventory-service.dlt:0:0 event 01a27783-5a6a-7569-9832-79eb5d7142ba -> orders.created:2:1 (inventory-service.orders.created)
== 7. a second replay run publishes nothing
0 replayed, 0 failed, 0 in doubt, 1 not replayed
```

Na linha do registro, o valor de `key=` (o `orderId` do passo 2) foi trocado por essa referência: o gitleaks classifica `key=` seguido de um identificador longo como possível chave de API. É um falso positivo, e a configuração do gitleaks não foi alterada.

Logs dos serviços no mesmo intervalo (trechos reais):

```text
02:25:54.930Z WARN  orders-service    OrderReconciliationJob  Order 01a27783-5a66-7566-bef3-1bf633c52c53 stalled in PENDING since 2026-12-15T02:23:46.789768Z: waiting for the reservation decision (inventory.*) or the payment outcome (payments.*). Check the dead-letter topic...
02:25:54.931Z INFO  orders-service    OrderReconciliationJob  Reconciliation marked 1 stalled order(s); status unchanged
02:26:50.990Z INFO  inventory-service InventoryEventListeners orders.created 01a27783-5a6a-7569-9832-79eb5d7142ba -> APPLIED reservation 01a27786-29eb-7330-9b43-ffe46a3ee84b RESERVED (order 01a27783-5a66-7566-bef3-1bf633c52c53)
02:26:52.172Z INFO  orders-service    OrderEventListeners     payments.authorized 01a27786-2dd4-77a1-a419-c737f91d30f9 -> APPLIED order 01a27783-5a66-7566-bef3-1bf633c52c53 CONFIRMED
02:26:52.290Z INFO  inventory-service InventoryEventListeners orders.confirmed 01a27786-2e89-7385-848e-7fa7aefa092f -> APPLIED reservation 01a27786-29eb-7330-9b43-ffe46a3ee84b CONFIRMED (order 01a27783-5a66-7566-bef3-1bf633c52c53)
02:27:22.931Z WARN  inventory-service DeadLetterTopicMetrics  1 new record(s) parked in orders.created.inventory-service.dlt (total 1); inspect with: ops-cli list orders.created.inventory-service.dlt
```

O que a demonstração mostra além do teste:
- **171 s, e não 91 s:** os 91 s são só as esperas entre tentativas; com o banco parado, cada tentativa também espera o pool ou o `socketTimeout` antes de falhar.
- O pedido foi marcado como parado pela reconciliação aos ~2 min, **sem mudar de status**.
- O *gauge* da DLT avisou no ciclo seguinte (o intervalo é de 60 s, então o WARN pode chegar depois do replay).
- A demonstração encontrou dois defeitos de operação, corrigidos em `f439ef5`: a saída do `ops-cli` misturada aos logs INFO do cliente Kafka, e a verificação do smoke que exigia DLTs vazias (uma DLT guarda os registros já reprocessados).

## 2. Build e testes

| Ambiente | Comando | Resultado |
|---|---|---|
| Claude Code (commit `8af2ab3`, término 2026-12-15T02:20:10Z) | `./mvnw clean verify` (Spotless, SpotBugs, JaCoCo e E2E) | **418 testes, 0 falhas**, BUILD SUCCESS em 12:36 |
| Claude Code (commit `f439ef5`) | `./mvnw -pl ops-cli verify` (a única mudança de código depois do `8af2ab3`) | 6 + 6, SpotBugs 0 |
| GitHub Actions | CI do branch e do PR | Registrado no checklist (PEND-F5-02) |

| Módulo | Unitários e arquitetura | Integração | SpotBugs | Cobertura de linhas (ramos), informativa |
|---|---|---|---|---|
| `messaging-support` | 62 | 49 (MySQL e PostgreSQL reais) | 0 | 82,1% (74,7%) |
| `orders-service` | 71 | 38 | 0 | 92,4% (71,9%) |
| `inventory-service` | 59 | 53 | 0 | 94,0% (80,8%) |
| `payments-service` | 32 | 27 | 0 | 85,7% (69,0%) |
| `ops-cli` | 6 | 6 (Kafka real) | 0 | 75,9% (58,2%) |
| `e2e-tests` | — | 15 (os 3 jars reais, MySQL, PostgreSQL e Kafka) | — | — |
| **Total** | **230** | **173 + 15 E2E** | **0** | — |

Antes da fase, `main` tinha 393 testes; a Fase 5 acrescentou 25. A queda de cobertura no `messaging-support` (89,4% na Fase 4) vem dos jobs novos (purga e métricas), que são exercitados nos serviços e no E2E, não nos testes do próprio módulo. Não há meta de cobertura.

**Gates intermediários (registrados para não esconder nada):**
- **#1:** SpotBugs, `CT_CONSTRUCTOR_THROW` (F5-D02).
- **#2:** interrompido de propósito para aplicar a revisão independente, com os 4 módulos de serviço verdes.
- **#3:** 3 falhas no `ReliabilityIT`: uma regressão do próprio teste, a do F5-D03 e o `503` em ~10 s.
- **#4:** interrompido; a variável `SPRING_DATASOURCE_HIKARI_CONNECTION_TIMEOUT` do E2E iniciava o pool antes da configuração, porque o *relaxed binding* a lê também como `connection.timeout` e chama `getConnection()`.
- **#5:** 14 de 15 E2E; o `503` vinha em ~10 s, no limite do cliente, e o pior caso documentado estava errado (corrigido no ADR-014 e no runbook).
- **#6:** verde.

### 2.1. Testes novos e o que provam

| Teste | Prova |
|---|---|
| `ReliabilityIT.anOutageLongerThanTheRetryBudget…` (E2E-12) | Falha prolongada → DLT → nada automático → replay auditado recupera **uma vez** |
| `ReliabilityIT.anInvalidEventIsParkedForInvestigationAndNeverReplayed` (E2E-16) | Evento de produtor errado: `CONTRACT`, `MANUAL`, nunca reprocessado |
| `ReliabilityIT.ordersAreAcceptedWhileKafkaIsDownAndTheSagaCompletesWhenItReturns` (E2E-05) | Kafka congelado: `201`, evento retido no outbox, saga conclui quando o broker volta |
| `ReliabilityIT.aShortMySqlOutageIsAbsorbedByTheRetriesWithoutAnyDeadLetter` (E2E-12) | MySQL congelado: `503` explícito; congelado com a saga em andamento: os retries absorvem, nada vai para a DLT |
| `ReliabilityIT.crashedServicesResumeFromTheirCommittedState` (E2E-07) | `kill -9` do Inventory e do Payments (com o pagamento `UNKNOWN`): retomam do estado gravado, **uma cobrança** |
| `ReliabilityIT.aCompensationWaitsWhileInventoryIsDownAndIsAppliedOnceWhenItReturns` (E2E-11) | Recusa com o Inventory fora: pedido espera em `CANCELLATION_PENDING`, reserva continua `RESERVED`; quando o Inventory volta, a liberação acontece uma vez e o pedido fica `CANCELLED` |
| `DltReplayerIT` (6) e `ReplayPolicyTest` (6) | Identidade e headers preservados, auditoria, limite de 3, `dry-run`, portão de prontidão, `status`, replay em dúvida resolvido nos dois sentidos, CLI |
| `AbstractOutboxRelayIT.thePurgeDeletesOnlyOldSentRows…` (MySQL e PostgreSQL) | A purga nunca apaga `PENDING`, `IN_FLIGHT` nem `PARKED` |
| `OrderSagaEventsIT.reconciliationMarksStalledOrders…` | Marca `stalled_since` sem mudar o status; um pedido que andou deixa de contar e, se parar de novo, é marcado de novo |
| `InventoryReconciliationIT` (2) | Reservas antigas e INV-13 reportadas, estoque **não** liberado |
| `PaymentWorkerIT.reconciliationReports…` | `UNKNOWN`, atrasos e divergência com o provedor reportados, nada alterado |
| `PaymentsServiceFoundationIT.scheduledJobsDoNotQueueBehindOneThread` | O worker de pagamento não espera atrás de outro job |

## 3. Falhas reproduzidas e o que se observou

| Falha | Como foi injetada | Observado |
|---|---|---|
| PostgreSQL fora além do retry | `docker pause` do container | DLT; nenhuma recuperação automática; replay auditado recupera uma vez |
| MySQL fora (curto) | `docker pause` por 2 s | `503` durante a queda (o `Retry-After` é verificado em `OrderControllerTest`); saga conclui sem DLT |
| Kafka fora | `docker pause` do broker | Pedido aceito (`201`), outbox `PENDING`/`IN_FLIGHT`, saga conclui quando o broker volta |
| Crash do Inventory | `kill -9` (`destroyForcibly`) | `orders.created` não consumido enquanto ele está fora; saga conclui depois do restart |
| Crash do Payments com pagamento `UNKNOWN` | `kill -9` | Retoma pela mesma chave idempotente: `AUTHORIZED`, 1 cobrança, saldos `2/0/2` |
| Inventory fora durante a compensação | `kill -9` com `inventory.reserved` já publicado | Pedido não é cancelado sem a evidência da liberação; liberação aplicada uma vez |
| Evento inválido | Publicação com `producer` errado | `CONTRACT` direto na DLT, `MANUAL` |
| Replay em dúvida | `STARTED` sem desfecho no tópico de auditoria | Nunca republicado às cegas; `resolve` decide pelo tópico original |

## 4. Defeitos encontrados durante a fase

| ID | Defeito | Correção | Teste |
|---|---|---|---|
| F5-D01 | Sem `socketTimeout`, uma leitura presa (partição de rede) não tem limite; com o banco congelado, o `503` só vinha depois de cerca de 10 s (validação de 5 s mais 5 s de espera do pool), no limite do *timeout* do cliente | `socketTimeout` 30 s, `connectTimeout` 5 s e `validation-timeout` 2 s nos três serviços. Limite real: até 5 s esperando vaga no pool; até cerca de 35 s em produção quando a conexão congela no meio da consulta (cerca de 10 s observados no E2E, com `socketTimeout` de 5 s) | `ReliabilityIT.aShortMySqlOutage…` |
| F5-D02 | Classes novas com construtor que valida em classe não-`final` (`CT_CONSTRUCTOR_THROW`, SpotBugs) | Classes `final`, sem nenhuma exclusão nova | SpotBugs 0 |
| F5-D03 | Teste E2E de compensação derrubava o Inventory antes de o `inventory.reserved` sair do outbox (o sistema estava certo: o evento esperou no outbox) | Espera o outbox `SENT` antes do `kill` e considera o *session timeout* do membro morto | `ReliabilityIT.aCompensationWaits…` |

## 5. Revisão independente

Revisor sem acesso às conclusões da implementação, só ao código. **Nenhum caminho de efeito de negócio duplicado**: a Inbox (30 dias) e as decisões de negócio (`UNIQUE(order_id)`, máquinas de estado) protegem. Achados e destino:

| # | Severidade | Achado | Destino |
|---|---|---|---|
| R5-01 | Alta | Replay publicado podia ser auditado como `FAILED` (*timeout* da espera ou falha ao gravar `REPLAYED` dentro do mesmo `try`) e voltar a ser elegível | **Corrigido**: `FAILED` só com recusa definitiva do broker; o resto fica `IN_DOUBT`; `REPLAYED` fora do `try`; `delivery.timeout.ms` (20 s) menor que a espera (30 s) |
| R5-02 | Média | Replay em dúvida não tinha como ser resolvido | **Corrigido**: comando `resolve`, com teste nos dois sentidos |
| R5-03 | Média | Dois operadores podiam reprocessar o mesmo registro | **Mitigado**: auditoria relida antes de cada `STARTED`; o residual é absorvido pela Inbox (registrado no ADR-017) |
| R5-04 | Média | `stalled_since` nunca era renovado; pedido que andou continuava contado como parado | **Corrigido** (`stalled_since >= updated_at`), com teste |
| R5-05 | Média | Todos os `@Scheduled` numa única thread: um gauge de DLT esperando o broker travava o worker de pagamento | **Corrigido**: pool de 4 threads nos três serviços, com teste |
| R5-06 | Baixa | `ops-cli.sh` saía em silêncio sem o jar e ignorava `--bootstrap` do usuário | **Corrigido** |
| R5-07 | Baixa | `--bootstrap` sem valor gerava stack trace; comando inválido conectava ao cluster | **Corrigido** |
| R5-08 | Baixa | `x-replay-count` ilegível quebrava a listagem inteira | **Corrigido** (vira `MANUAL`), com teste. Linha de auditoria ilegível continua interrompendo o comando, de propósito: ignorá-la poderia esconder um `STARTED` |
| R5-09 | Baixa | `DeadLetterTopicMetrics` engolia `InterruptedException` e só logava em DEBUG | **Corrigido**: restaura a interrupção e avisa uma vez por queda |
| R5-10 | Baixa–média | A purga do outbox não tinha índice de apoio | **Corrigido**: índices `(status, published_at)` no MySQL e parcial `published_at WHERE status='SENT'` no PostgreSQL; `(status, updated_at)` em `orders` para a reconciliação |
| R5-11 | Docs | Runbook dizia que 30 dias de Inbox cobrem "todo replay"; ADR falava em "mesma partição" sem ressalva | **Corrigido** nos dois documentos |
| R5-12 | Testes | Duplicata verificada depois de `sleep` (podia passar antes do consumo); teste do MySQL não provava a sobreposição com a saga | **Corrigido**: espera o offset confirmado; confere `PENDING` no momento da pausa |
| R5-13 | Desempenho | Conferência com o provedor repete a consulta das decisões da última hora a cada minuto | **Registrado** (PEND-F5-01): aceitável com o provedor simulado e local; precisa de janela incremental antes de um provedor real |

## 6. Smoke test na stack Docker Compose

`scripts/infra-down.sh --volumes`, `infra-up.sh`, `start-services.sh` (perfil `demo`) e `smoke-test.sh --with-services`: **70/70** em 2026-12-15T02:23Z. Inclui os fluxos A, B e C e as duas verificações novas: os changesets da Fase 5 nos três bancos, e o `ops-cli` enxergando as 8 DLTs sem que os fluxos estacionem nada. Depois da demonstração (com um registro já reprocessado na DLT), o smoke foi repetido: **70/70**.

## 7. Não executado nesta fase (e por quê)

- **Execução no notebook pessoal:** não é requisito.
- **Partição de rede real** (pacotes descartados, não `docker pause`): o `socketTimeout` cobre esse caso por construção, mas ele não foi injetado.
- **Múltiplas instâncias do mesmo serviço** (E2E-19 completo): os testes concorrentes usam várias threads e entregas concorrentes, não várias JVMs do mesmo serviço.
- **Painéis e alertas:** as métricas existem no Micrometer, mas expor por Prometheus e desenhar painéis é escopo da Fase 6.

## 8. Material para o vídeo

| Tema | Onde está a evidência real |
|---|---|
| Kafka fora e o outbox preservando o evento | §3; `ReliabilityIT.ordersAreAccepted…` |
| Mensagem chegando à DLT e a causa registrada | §1 e §1.1 |
| Recuperação depois de falha prolongada e replay seguro | §1; [diagrama 8](../../architecture/diagrams.md#8-sequência--falha-prolongada--dlt--replay-auditado-fase-5-e2e-12) |
| Eventos duplicados sem efeito | §1 (passo 6) |
| Reconciliação local | [diagrama 9](../../architecture/diagrams.md#9-reconciliação-local--diagnostica-não-decide-fase-5); [runbook §5](../../operations/dlt-runbook.md#5-sinais-da-reconciliação-local-o-que-olhar) |
| Reinício de serviços e pagamento `UNKNOWN` | §3 |
| Decisões arquiteturais | [ADR-017](../../adr/ADR-017-dlt-replay-operations.md), notas da Fase 5 nos ADRs 005, 006 e 014 |

## 9. Proposta de proteção de `main` (não aplicada)

**Estado real (2026-12-15, API do GitHub):** `main` sem proteção de branch (`branches/main/protection` responde 404). O único ruleset, `prr` (id 29453624), está **desativado** (`enforcement: disabled`), tem só as regras `deletion` e `non_fast_forward` e não tem condição de ref. A sessão tem permissão de administrador, mas **nada foi alterado**: a proteção só é aplicada com a sua aprovação explícita.

**Nomes reais dos checks** (check-runs do commit `4c6d6d6`, todos do app `github-actions`, id 15368):
- `Build, unit and architecture tests`
- `Integration tests (Testcontainers)`
- `Secret scan (gitleaks)`
- `Dependency review` (roda só em `pull_request`; no push aparece como `skipped`)

**Proposta:** um ruleset novo, `main-protection`, ativo só em `main` (`~DEFAULT_BRANCH`):

| Regra | Valor | Por quê |
|---|---|---|
| `pull_request` | Merge só por PR; aprovações exigidas: 0 (o repositório tem um único mantenedor; exigir 1 aprovação bloquearia o próprio dono) | Acaba com o push direto em `main` |
| `required_status_checks` | Os 4 checks acima, `integration_id` 15368, com *strict* ligado (o branch precisa estar atualizado com `main`) | Impede o merge com check vermelho ou ainda rodando, que é o que aconteceu no #35 e no #36 |
| `non_fast_forward` e `deletion` | Ligados | Sem force push nem exclusão de `main` |

O equivalente pela interface: Settings → Rules → Rulesets → New branch ruleset. Target: Default branch. Ativar *Require a pull request before merging* (0 aprovações) e *Require status checks to pass* (os 4 nomes acima, *Require branches to be up to date*). Também *Block force pushes* e *Restrict deletions*. Enforcement: **Active**.

**Ressalvas verificadas:**
- Todos os 4 jobs rodam em qualquer PR (o workflow não tem filtro de caminho), então nenhum PR fica esperando um check que nunca chega.
- Os PRs do Dependabot passam pelos mesmos 4 checks, o que é desejável.
- O `concurrency` com `cancel-in-progress` cancela um run quando chega um commit novo ao mesmo branch. O check cancelado bloqueia o merge até o run do commit novo terminar, o que é o comportamento correto.
- O *Dependency review* aparece como `skipped` no run de push do mesmo commit, e o GitHub trata check pulado como aprovado. Na prática, o run do PR, que é o mais recente, prevalece. Se algum dia um merge passar só com o pulado, a correção é dar ao job de PR um nome próprio.

## 10. Licença: MIT × Apache-2.0 (decisão pendente)

O repositório é público e **não tem `LICENSE`**. Sem licença, ninguém tem permissão legal de reutilizar o código, nem para estudo com cópia. A escolha é sua; nenhuma licença foi adicionada.

| Critério | MIT | Apache-2.0 |
|---|---|---|
| Tamanho e leitura | Curta, cerca de 20 linhas | Longa, com definições formais |
| Uso, cópia, modificação e uso comercial | Permitidos | Permitidos |
| Concessão explícita de patentes | Não | **Sim**, com cláusula de retaliação em caso de processo de patente |
| Obrigações de quem redistribui | Manter o aviso de copyright e a licença | Manter os avisos, marcar arquivos alterados e repassar o `NOTICE`, se houver |
| Uso da marca | Não trata | Não concede |
| Alinhamento com o ecossistema do projeto | Neutro | Mesmo texto de Spring Boot, Spring Kafka, Apache Kafka (cliente) e Testcontainers (MIT); a linha futura do Liquibase (FSL-1.1-ALv2, [ADR-016](../../adr/ADR-016-liquibase-license.md)) converte para Apache-2.0 |

**Fatos verificados sobre as dependências** (POMs no repositório Maven local): `liquibase-core` 5.0.4 é FSL-1.1-ALv2, o driver `mysql-connector-j` é GPLv2 com a *Universal FOSS Exception* (que permite combiná-lo com projetos sob MIT ou Apache-2.0) e o driver `postgresql` é BSD-2-Clause. **A licença escolhida vale só para o código deste repositório**; ela não muda a licença de nenhuma dependência. O repositório distribui código-fonte, não jars empacotados.

**Recomendação:** **Apache-2.0**. O projeto é de portfólio, e a concessão de patentes mais a convergência com o ecossistema (Spring e Kafka) trazem segurança jurídica sem custo prático para quem estuda o código. A MIT é igualmente válida se a prioridade for a simplicidade máxima. O histórico de fontes consultadas continua em [references.md](../../references.md), e nenhum código de terceiros foi copiado.
