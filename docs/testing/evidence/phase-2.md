# Evidências da Fase 2 — Orders Service

> Execução real em **2026-12-14** no ambiente de nuvem do Claude Code (Linux, Docker, JDK 21), sobre o branch `claude/phase-2-orders-service` (base `main` em [`401aed1`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/401aed1)). Nada aqui foi executado no notebook pessoal, que não é requisito. A execução no GitHub Actions é registrada no [PR #17](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/17) e no checklist.

## 1. Build e testes

Comando: `./mvnw -B -ntp clean verify` (todos os módulos), que desde a revisão da Fase 2 também executa **Spotless** (formatação), **SpotBugs** (análise estática) e **JaCoCo** (cobertura). Última execução: **SHA efetivo de `main` `1aa3e65`** (Maven 3.10.3), término **2026-12-14T08:11:36Z**, `BUILD SUCCESS`, **0 falhas e 0 testes ignorados**, SpotBugs com **0 achados** nos 4 módulos, Spotless sem violações.

| Módulo | Unitários e arquitetura (Surefire) | Integração (Failsafe, Testcontainers) | Falhas | Cobertura de linhas (JaCoCo, informativa) |
|---|---|---|---|---|
| `messaging-support` | 38 | 26 | 0 | 85,7% (478/558); ramos 75,8% |
| `orders-service` | 58 | 27 | 0 | 95,3% (470/493); ramos 65,6% (a mesma árvore mediu 94,9% em `800daf5`: caminhos de retry dependentes de tempo; por isso a cobertura é só informativa) |
| `inventory-service` | 3 | 13 | 0 | — (só a classe de bootstrap) |
| `payments-service` | 3 | 9 | 0 | — (só a classe de bootstrap) |
| **Total** | **102** | **75** | **0** | |

Baseline da Fase 1: 70 testes (28 + 42). A Fase 2 acrescentou **107 testes**: 89 na entrega integrada pelo PR #17 (execução de 06:41:34Z: 90 + 69 = 159) e 18 nas correções da revisão ([seção 7](#7-revisão-independente-e-segunda-rodada-de-correções)).

### 1.1. Testes novos e o que provam

| Classe | Tipo | O que prova |
|---|---|---|
| `OrderTest` (17) | Unitário | Transições da máquina de estados; as 11 combinações guardadas (`NO_OP` e `ANOMALY`) não alteram o pedido nem geram eventos; INV-06/07 rejeitadas no `restore`; chegada de `inventory.released` antes de `payments.denied` |
| `ValueObjectsTest` (13) | Unitário | Limites de `CustomerId`, `Quantity` (1..100), `PaymentType` (sem BOLETO), `Money` em centavos com `multiplyExact` |
| `PlaceOrderUseCaseTest` (6) | Unitário | Criação, replay, 409, corrida de claim resolvida como replay do vencedor (e como 409 quando o vencedor tinha outro payload), fingerprint canônico |
| `OrderControllerTest` (12) | `@WebMvcTest` | 201 + `Location` relativo + `Idempotent-Replayed`; 400 (validação com `validationErrors`, header ausente, chave inválida, JSON malformado, **campo desconhecido como preço**); 404; 409; 503 com `Retry-After`; 500 sem detalhes internos; 405 com as extensões RFC 9457 |
| `OrdersCreatedContractTest` (2) | Contrato | Envelope produzido válido contra `contracts/events/orders.created/v1.schema.json`; `eventId`/`aggregateId`/`correlationId`/chave Kafka coerentes; o schema rejeita violações e aceita campos desconhecidos |
| `MicrosecondClockTest` (1) | Unitário | Relógio truncado em microssegundos sem a divisão por zero de `Clock.tick` |
| `UuidV7GeneratorTest` (3), `OutboxUnitTest` (6) | Unitário | UUIDv7 monotônico (10.000 ids no mesmo ms); classificação de falhas do Kafka; lease > send-timeout; backoff com jitter limitado |
| `MySqlOutboxRelayIT` / `PostgresOutboxRelayIT` (8 + 8) | Integração | Mesmo contrato nos dois bancos: writer exige transação (commit e rollback juntos); SENT só depois do ack; Kafka pausado mantém `PENDING`; ordem por agregado; republicação com o mesmo `event-id` após crash e **fencing** do relay antigo; 2 relays concorrentes publicam 60 eventos exatamente uma vez; `RecordTooLarge` vai para `PARKED` |
| `OrderApiIT` (9) | Integração | Fluxo HTTP → MySQL → outbox → Kafka com schema validado; replay idêntico byte a byte; 409 sem efeito; chaves *case-sensitive*; **10 requisições concorrentes com a mesma chave → 1 pedido e 1 evento**; expiração e purga; CHECKs de INV-06/07; OpenAPI |
| `OrderOutboxResilienceIT` (2) | Integração | **Broker pausado:** POST continua 201, o evento fica `PENDING` com `attempts ≥ 1` e `last_error`; ao voltar, vira `SENT`. **Reinício:** a instância 1 grava e "morre" sem publicar; a instância 2 publica, e a chave idempotente sobrevive ao reinício |

## 2. Smoke test na stack Docker Compose

Comandos: `scripts/infra-up.sh`, `scripts/start-services.sh`, `scripts/smoke-test.sh --with-services`. Resultado: **34/34** verificações aprovadas (27 da Fase 1 + 7 novas), às 2026-12-14T06:37:32Z (código do PR #17) de novo às 07:53:02Z (SHA `800daf5`, com as correções) e às **2026-12-14T08:12:50Z** (`main` `1aa3e65`). Na segunda execução, a *liveness* do Orders também mostrou o componente novo: `{"livenessState":UP, "outboxRelay":UP}`.

> **Correção:** a primeira versão deste documento e do PR #17 dizia "35/35". A contagem usava `grep -c "[ ok ]"`, que também conta a linha final "all smoke checks passed". O número real de verificações é 34 (defeito de documentação F2-D07).

```text
[info] Orders flow (Phase 2)
[ ok ] orders_db has the Phase 2 changesets (orders, idempotency keys)
[ ok ] POST /api/v1/orders returns 201 PENDING with Location (01a27345-0826-731f-916d-117a9c6e9cfe)
[ ok ] same Idempotency-Key and payload replays the same order
[ ok ] same Idempotency-Key with another payload returns 409
[ ok ] GET /api/v1/orders/{id} returns the order
[ ok ] outbox row reaches SENT (relay acknowledged by the broker)
[ ok ] orders.created record with key = orderId is on Kafka
[ ok ] all smoke checks passed
```

## 3. Exemplos reais (para documentação e vídeo)

Capturados na mesma stack, com dados de demonstração. Headers `Date` omitidos.

### 3.1. Criação, replay e conflito

```http
POST /api/v1/orders
Idempotency-Key: demo-1797230267
{"customerId":"demo-customer-001","productId":"0194b9a6-7e3c-7d2a-9b41-5f8a2c1e0d33","quantity":2,"paymentType":"PIX"}

HTTP/1.1 201
Location: /api/v1/orders/01a27345-8c24-76da-aff2-18bbc281b715
Idempotent-Replayed: false
{"orderId":"01a27345-8c24-76da-aff2-18bbc281b715","status":"PENDING","createdAt":"2026-12-14T06:37:47.428121Z"}

# mesma chave, mesmo payload
HTTP/1.1 201
Idempotent-Replayed: true
{"orderId":"01a27345-8c24-76da-aff2-18bbc281b715","status":"PENDING","createdAt":"2026-12-14T06:37:47.428121Z"}

# mesma chave, quantity 3
HTTP/1.1 409
Content-Type: application/problem+json
{"detail":"Idempotency-Key demo-1797230267 was already used with a different request payload","instance":"/api/v1/orders",
 "status":409,"title":"Idempotency-Key reused","type":"urn:saga-commerce:problem:idempotency-key-reused",
 "code":"IDEMPOTENCY_KEY_REUSED","timestamp":"2026-12-14T06:37:47.462723824Z"}
```

### 3.2. Validação (RFC 9457)

```json
{"detail":"One or more fields are invalid","instance":"/api/v1/orders","status":400,"title":"Invalid request",
 "type":"urn:saga-commerce:problem:validation-failed","code":"VALIDATION_FAILED",
 "validationErrors":[{"field":"customerId","message":"must match [A-Za-z0-9._-]{3,64}"},
                     {"field":"productId","message":"must be a UUID"},
                     {"field":"paymentType","message":"must be PIX or CREDIT_CARD"},
                     {"field":"quantity","message":"must be greater than or equal to 1"}]}
```

### 3.3. Estado persistido no MySQL (`orders_db`)

```text
id                                    status   quantity payment_type created_at
01a27345-8c24-76da-aff2-18bbc281b715  PENDING  2        PIX          2026-12-14 06:37:47.428121

event_id                              event_type     status attempts created_at                 published_at
01a27345-8c29-72d7-9bd8-3912cc850b34  orders.created SENT   1        2026-12-14 06:37:47.433658 2026-12-14 06:37:47.675926

idempotency_key  fp_prefix         created_at                 expires_at
demo-1797230267  b84e05dd348c493c  2026-12-14 06:37:47.428121 2026-12-21 06:37:47.428121
```

O `created_at` do pedido, da chave e do JSON de resposta são o **mesmo instante** (mesma transação, relógio em microssegundos). Nesta amostra única, o evento levou ~242 ms entre a gravação no outbox e a confirmação do broker (intervalo de polling de 500 ms). É uma observação, não uma métrica de capacidade.

### 3.4. Registro no Kafka (`orders.created`)

```text
headers:               event-id:01a27345-8c29-72d7-9bd8-3912cc850b34, event-type:orders.created, schema-version:1
orderId (chave Kafka): 01a27345-8c24-76da-aff2-18bbc281b715
valor:                 {"eventId": "01a27345-8c29-72d7-9bd8-3912cc850b34",
                       "payload": {"orderId": "01a27345-8c24-76da-aff2-18bbc281b715", "quantity": 2,
                                   "productId": "0194b9a6-7e3c-7d2a-9b41-5f8a2c1e0d33", "customerId": "demo-customer-001",
                                   "paymentType": "PIX"},
                       "producer": "orders-service", "eventType": "orders.created",
                       "occurredAt": "2026-12-14T06:37:47.428121Z", "aggregateId": "01a27345-8c24-76da-aff2-18bbc281b715",
                       "causationId": null, "aggregateType": "Order",
                       "correlationId": "01a27345-8c24-76da-aff2-18bbc281b715", "schemaVersion": 1}
```

A coluna `payload` é do tipo `JSON` no MySQL, que **normaliza** o documento (ordem das chaves e espaços). Os bytes publicados diferem dos serializados, mas o conteúdo é o mesmo, e o `OrderApiIT` valida o registro efetivamente consumido contra o JSON Schema.

### 3.5. OpenAPI

![Swagger UI do Orders Service](img/phase-2-orders-openapi.png)

## 4. Análise de logs

| Execução | Resultado |
|---|---|
| Stack Compose (3 serviços, smoke completo) | `orders-service`: só 2 WARN do SpringDoc ("endpoint habilitado por padrão; desligue em produção"), registrados como pendência PEND-F2-03. `inventory-service` e `payments-service`: 0 WARN/ERROR. Nenhuma ocorrência de `customerId` ou payload nos logs. |
| `OrderOutboxResilienceIT` | `Outbox event … publication failed on attempt 1 (RETRIABLE); will retry: org.apache.kafka.common.errors.TimeoutException…` confirma que o caminho de retry foi exercido (não é falso positivo). |

## 5. Defeitos encontrados e corrigidos durante a fase

| # | Defeito | Como foi encontrado | Correção |
|---|---|---|---|
| F2-D01 | Erros do framework (405, 415…) saíam sem `code`, `type` e `instance`: no Spring 7, `handleExceptionInternal` recebe `body == null` e só monta o ProblemDetail dentro do `super` | `OrderControllerTest.frameworkErrorsAlsoCarryTheProblemExtensions` | Enriquecer a resposta **depois** de chamar o `super` |
| F2-D02 | O replay devolvia `createdAt` com precisão de microssegundos, e a primeira resposta com nanossegundos (MySQL `DATETIME(6)`): o replay não era idêntico | `OrderApiIT.sameKeyAndPayloadReplays…` | Relógio da aplicação em microssegundos |
| F2-D03 | `Clock.tick(…, 1µs)` lança `ArithmeticException` em `millis()` (divisão por zero no JDK), quebrando o gerador de UUIDv7 | `OrderApiIT` (500 em todas as criações) | `MicrosecondClock` próprio, com teste |
| F2-D04 | Descrições OpenAPI com espaços de indentação dos *text blocks* | `OrderApiIT.openApiDescribesTheAsynchronousContract` | Strings concatenadas; o teste verifica a ausência de espaços duplos |
| F2-D05 | O `LoggingProducerListener` padrão do Spring Kafka registrava **key e payload** (com `customerId`) em ERROR quando o envio falhava | Análise dos logs do teste de indisponibilidade do broker | `KafkaProducerLoggingAutoConfiguration` com `includeContents=false`, para os três serviços |
| F2-D06 | `OrdersServiceFoundationIT` grava linhas de outbox manualmente; com o relay ligado, elas seriam publicadas | Revisão das referências impactadas | O teste da Fase 1 desliga o relay; o relay é coberto pelos testes novos |

## 6. Não executado nesta fase (e por quê)

| Item | Motivo | Onde fica registrado |
|---|---|---|
| Consumers e Inbox no Orders | O primeiro consumer do Orders é da Fase 4. A Inbox estreia no Inventory (Fase 3). | PEND-F2-01 |
| `traceId` no Problem Details e `traceparent` no outbox | Dependem do OpenTelemetry (Fase 6); hoje ficam ausentes, não nulos inventados | PEND-F2-02 |
| E2E completos da saga (E2E-01/02/03) | Exigem Inventory e Payments | [E2E_SCENARIOS.md](../E2E_SCENARIOS.md) |
| Execução no notebook pessoal | Não é requisito | — |

## 7. Revisão independente e segunda rodada de correções

> **Linha do tempo.** O [PR #17](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/17) foi integrado em `main` em 2026-12-14T07:02:32Z com o head `3654fa9`, **antes** das correções abaixo. Elas foram reconstruídas sobre `main` no branch `claude/phase-2-review-fixes`. Esse branch foi primeiro integrado por engano no branch antigo ([#19](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/19), 07:54:46Z) e depois **consolidado em `main` pelo [PR #26](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/26)** (08:05:36Z; os 13 commits são ancestrais de `main`, conferido com `git merge-base --is-ancestor`), com a formatação mecânica isolada num commit `style:` separado das correções de concorrência e transação.

Depois da abertura do PR #17, uma **revisão independente** (um agente revisor que recebeu o código e a especificação, não as conclusões da primeira revisão) procurou defeitos de concorrência, transação, perda de eventos, contrato HTTP, domínio, schema e testes falsamente positivos. Ela confirmou como corretos a idempotência sob concorrência, os limites transacionais, o fencing, o UUIDv7 e o contrato RFC 9457. **Cada achado foi verificado no código antes de corrigir**, e cada correção começou por um teste que falhava contra o código antigo (vermelho) e passou depois (verde).

### 7.1. Os 8 testes que falharam antes das correções

Executados contra o código do PR #17 em 2026-12-14 (MySQL 8.4.13, PostgreSQL 18.7, Kafka 4.3.2 reais):

| # | Teste | Falha observada | Achado |
|---|---|---|---|
| 1 | `MySqlOutboxRelayIT` e `PostgresOutboxRelayIT` `.aSynchronousSendFailureEndsTheCycleWithoutBlockingOnEveryRecord` | ciclo de **8,0 s** para 4 registros (esperado < 5 s) | M1 |
| 2 | `MySqlOutboxRelayIT.aClaimLocksOnlyTheRowsItReturns` | o segundo relay recebeu **0** linhas (esperado 1); no PostgreSQL passava | M3 |
| 3 | `OutboxUnitTest.environmentProblemsAreRetriedNotParked` | autenticação/versão classificadas como não retriáveis | M2, L3 |
| 4 | `OutboxUnitTest.retryDelayFollowsTheCappedBackoffPlusBoundedJitter` | atraso acima do teto de 60 s | L4 |
| 5 | `OutboxRelaySchedulerTest.aFullBatchThatPublishedNothingWaitsForTheNextPollInsteadOfSpinning` | centenas de ciclos em 0,7 s | M2 |
| 6 | `OutboxRelaySchedulerTest` (erro fatal) | um `Error` cancelava a tarefa sem registro | L2 |
| 7 | `OrderTest.anAuthorizationMustCarryAPositiveTotal` | total 0 aceito pelo domínio | L1 |
| 8 | `OrderControllerTest.quantityMustBeAJsonIntegerNotADecimalOrAString` | `2.7` e `"2"` aceitos | L6 |

### 7.2. Achados classificados

| # | Achado | Classificação | Correção | Prova depois (verde) |
|---|---|---|---|---|
| R2-01 (M1) | O prazo do lote começava **depois** dos envios; com o broker fora, cada envio bloqueava `max.block.ms` (50 × 10 s ≫ lease de 60 s) e outro relay podia reassumir linhas ainda em envio, publicando em duplicidade | **Defeito confirmado** (média) | Prazo calculado antes dos envios; o lote para no 1º erro síncrono retriável | < 5 s nos dois bancos |
| R2-02 (M3) | **MySQL:** o claim (`OR` + `ORDER BY created_at`) fazia *filesort* e travava **todas** as linhas elegíveis antes do `LIMIT` | **Defeito confirmado** (média; só MySQL) | Duas consultas na ordem do índice `(status, next_attempt_at)`; sem migration nova | Verde nos dois bancos |
| R2-03 (M2) | Autenticação e versão incompatível iam para `PARKED`; o *drain* repetia o ciclo sem progresso | **Defeito confirmado** (média) | `PARKED` só para erros do registro (autorização também passou a ser retriável, mudança registrada no ADR-005); o *drain* só continua com progresso | Testes 3 e 5 verdes |
| R2-04 (L2) | Um `Error` dentro do ciclo cancelava a tarefa periódica sem nenhum registro, com o serviço aparentemente saudável | **Defeito confirmado** (baixa) | **Sem `catch (Throwable)`:** `RuntimeException` → log e nova tentativa; `Error` → log ERROR com stack trace, estado de falha, erro repropagado (nenhum ciclo novo) e health `outboxRelay` DOWN no grupo de *liveness* do Orders | `aFatalErrorStopsTheRelayAndIsReported`; **teste de mutação**: removendo o `throw`, o teste falha (`TooManyActualInvocations`) |
| R2-05 (L3) | A interrupção no desligamento consumia uma das 10 tentativas não classificadas | **Defeito confirmado** (baixa) | `InterruptedException` é retriável | Teste 3 verde |
| R2-06 (L4) | O jitter passava do teto de 60 s (até 72 s), contra o blueprint §12.1 | **Defeito confirmado** (baixa) | `min(backoff + jitter, 60 s)` | Teste 4 verde |
| R2-07 (L1) | Autorização com total 0 passava no domínio e falhava no commit | **Defeito confirmado** (baixa) | Regra no aggregate (`Money.isPositive`) | Teste 7 verde |
| R2-08 (L6) | `"quantity": 2.7` virava 2 e `"quantity": "2"` era aceito | **Defeito confirmado** (baixa) | Coerção estrita para inteiros no Jackson do HTTP | Teste 8 e `OrderApiIT.theRunningServiceRejectsNonIntegerQuantities` |
| R2-09 | IT do outbox em REPEATABLE READ no MySQL; asserção que não podia falhar; duplicata sem verificação de `event-id` | **Fraqueza de teste** | READ COMMITTED via `IsolationLevelDataSourceAdapter`; a duplicata é provada pelo `event-id` | Verde |
| L5 | Ordem por agregado depende do relógio de quem grava; `PARKED` bloqueia os eventos seguintes do mesmo pedido | **Risco de manutenção** (não ocorre na Fase 2: um evento por pedido) | Documentado no ADR-005 e em `orders-service.md` | — |
| L7 | `OrderSnapshot` sem `stalled_since`; entidade sem `@Version` | **Risco de manutenção** para a Fase 4 | PEND-F2-08 | — |

### 7.3. Os 13 alertas originais do SpotBugs

Primeira execução (esforço máximo, limiar Low) sobre o código do PR #17:

| Alerta | Onde | Classificação | Tratamento |
|---|---|---|---|
| `EI_EXPOSE_REP` ×3 e `EI_EXPOSE_REP2` ×3 | `TopicProvisioner.ProvisioningReport` | **Defeito confirmado** (o relatório lido pelo health indicator podia mudar depois de publicado) | Cópias imutáveis; `ProvisioningReportTest` falhava antes |
| `NP_NULL_ON_SOME_PATH_FROM_RETURN_VALUE` | `ApiExceptionHandler.handleExceptionInternal` | **Defeito confirmado**; a investigação mostrou um segundo: `HttpStatus.valueOf(499)` lançava exceção dentro do próprio tratamento de erro | `HttpStatus.resolve` e leitura única do mapa; `ApiExceptionHandlerTest` falhava antes (`IllegalArgumentException: No matching constant for [499]`) |
| `DCN_NULLPOINTER_EXCEPTION` | `Money.of` | **Risco de manutenção** (capturar NPE esconde bugs) | Validação explícita de moeda ausente |
| `CT_CONSTRUCTOR_THROW` ×2 | `PlaceOrderUseCase`, `OutboxOrderEventPublisher` | **Falso positivo** no contexto (sem subclasses não confiáveis) | Resolvido no código: classes `final` |
| `CT_CONSTRUCTOR_THROW` ×2 | `OrderPlacementTransactions`, `GetOrderUseCase` | **Falso positivo**: o Spring precisa criar subclasses CGLIB por causa do `@Transactional` | **Única exclusão**, restrita às duas classes, com justificativa em `config/spotbugs/exclude.xml` |
| `VA_FORMAT_STRING_USES_NEWLINE` | `OutboxWriter` (SQL em *text block*) | **Falso positivo** (`\n` é correto em SQL) | Resolvido no código (`replace` em vez de `formatted`), sem exclusão |

Verificação final sem nenhum filtro, no limiar Low: restam exatamente os 2 `CT_CONSTRUCTOR_THROW` excluídos acima. Com o filtro, no limiar Medium do gate: **0 achados** nos 4 módulos.

### 7.4. Ferramentas de qualidade

| Ferramenta | Versão | Uso | Compatibilidade verificada |
|---|---|---|---|
| Spotless + palantir-java-format | 3.12.0 + 2.81.0 | `verify` falha em código não formatado; `./mvnw spotless:apply` corrige | Java 21, Boot 4.2 (build completo) |
| SpotBugs | 4.10.5 | `verify` falha em qualquer achado Medium ou High | idem |
| JaCoCo | 0.8.16 | Relatório único de testes unitários e de integração por módulo; artefato `coverage-reports` no CI; sem meta | idem; artefato publicado no run de push do `e9a9fdf` |

A formatação mudou 52 arquivos Java e foi aplicada num commit próprio, comprovadamente mecânico: sem espaços, o código de cada arquivo é idêntico e o conjunto de imports é o mesmo.

### 7.5. Defeitos de documentação

| # | Defeito | Correção |
|---|---|---|
| F2-D07 | O smoke test foi relatado como "35/35"; o `grep` contava também a linha final de resumo. São 34 verificações. | Corrigido aqui, no README e no checklist (a descrição do PR #17 não foi alterada, porque ele já estava integrado) |

### 7.6. Infraestrutura de CI (achado durante a auditoria)

| # | Achado | Classificação | Correção | Prova |
|---|---|---|---|---|
| F2-CI-01 | Os PRs do Dependabot #21 e #25 falharam no provisionamento do Maven: `repo.maven.apache.org` respondeu **HTTP 429** nas 4 tentativas, com ~14 runs começando juntos; o script esperava só 10/20/40 s e ignorava o `Retry-After` | **Infraestrutura** (limite de taxa externo), não incompatibilidade: o outro run de cada PR passou com a mesma versão | O script respeita o `Retry-After` (teto de 120 s) e adiciona até 50% de jitter | `scripts/test-ci-provision-maven.sh` sobe um servidor local que sempre responde 429 com `Retry-After: 3`: falhava no script antigo (esperava 1 s) e passa agora; roda no CI antes do provisionamento. Caminho feliz conferido com download real (Maven 3.9.11 na 1ª tentativa). |
