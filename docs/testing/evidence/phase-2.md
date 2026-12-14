# Evidências da Fase 2 — Orders Service

> Execução real em **2026-12-14** no ambiente de nuvem do Claude Code (Linux, Docker, JDK 21), sobre o branch `claude/phase-2-orders-service` (base `main` em [`401aed1`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/401aed1)). Nada aqui foi executado no notebook pessoal, que não é requisito. A execução no GitHub Actions é registrada no [PR #17](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/17) e no checklist.

## 1. Build e testes

Comando: `./mvnw -B -ntp clean verify` (todos os módulos), que desde a revisão da Fase 2 também executa **Spotless** (formatação), **SpotBugs** (análise estática) e **JaCoCo** (cobertura). Última execução: término **2026-12-14T07:21:38Z**, `BUILD SUCCESS`, SpotBugs com **0 achados** nos 4 módulos, Spotless sem violações.

| Módulo | Unitários e arquitetura (Surefire) | Integração (Failsafe, Testcontainers) | Falhas | Cobertura de linhas (JaCoCo, informativa) |
|---|---|---|---|---|
| `messaging-support` | 33 | 26 | 0 | 85,2% (462/542); ramos 75,4% |
| `orders-service` | 57 | 26 | 0 | 94,9% (468/493); ramos 64,8% |
| `inventory-service` | 3 | 13 | 0 | — (só a classe de bootstrap) |
| `payments-service` | 3 | 9 | 0 | — (só a classe de bootstrap) |
| **Total** | **96** | **74** | **0** | |

Baseline da Fase 1: 70 testes (28 + 42). A Fase 2 acrescentou **100 testes**: 89 na primeira entrega (execução de 06:41:34Z: 90 + 69 = 159) e 11 na revisão independente ([seção 7](#7-revisão-independente-e-segunda-rodada-de-correções)).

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

Comandos: `scripts/infra-up.sh`, `scripts/start-services.sh`, `scripts/smoke-test.sh --with-services`. Resultado: **34/34** verificações aprovadas (27 da Fase 1 + 7 novas), às 2026-12-14T06:37:32Z e de novo, depois da revisão, às **2026-12-14T07:22:49Z**.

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

Depois da abertura do PR #17, uma **segunda revisão, independente** (um agente revisor que recebeu o código e a especificação, não as conclusões da primeira revisão) procurou defeitos de concorrência, transação, perda de eventos, contrato HTTP, domínio, schema e testes falsamente positivos. Ela confirmou como corretos a idempotência sob concorrência, os limites transacionais, o fencing, o UUIDv7 e o contrato RFC 9457, e trouxe os achados abaixo. **Cada achado foi verificado no código antes de corrigir**, e cada correção começou por um teste que falhava contra o código antigo (vermelho) e passou depois da correção (verde).

| # | Achado (severidade) | Prova antes da correção (vermelho) | Correção | Prova depois (verde) |
|---|---|---|---|---|
| R2-01 | O prazo do lote começava **depois** dos envios; com o broker fora e o producer sem metadados, cada envio bloqueava `max.block.ms` (50 × 10 s ≫ lease de 60 s), permitindo que outro relay reassumisse linhas ainda em envio (média) | `aSynchronousSendFailureEndsTheCycleWithoutBlockingOnEveryRecord`: ciclo de **8,0 s** para 4 registros (MySQL e PostgreSQL) | Prazo calculado antes dos envios; o lote para no 1º erro síncrono retriável | Mesmo teste, < 5 s nos dois bancos |
| R2-02 | **MySQL:** o claim (`OR` + `ORDER BY created_at`) fazia *filesort* e travava **todas** as linhas elegíveis antes do `LIMIT`; um segundo relay não achava trabalho (média) | `aClaimLocksOnlyTheRowsItReturns`: o segundo relay recebeu **0** linhas no MySQL (no PostgreSQL passava) | Duas consultas na ordem do índice `(status, next_attempt_at)`; sem migration nova | Mesmo teste verde nos dois bancos |
| R2-03 | Autenticação e versão incompatível iam para `PARKED`, e o *drain* repetia o ciclo imediatamente: uma rotação de credencial estacionaria o backlog inteiro em segundos (média) | `environmentProblemsAreRetriedNotParked`; `aFullBatchThatPublishedNothingWaitsForTheNextPollInsteadOfSpinning` (centenas de ciclos em 0,7 s) | `PARKED` só para erros do registro; autorização também passou a ser retriável (mudança registrada no ADR-005); o *drain* só continua se o lote fez progresso | Testes verdes |
| R2-04 | Um `Error` dentro do ciclo cancelava a tarefa periódica para sempre, com o serviço aparentemente saudável (baixa) | `anErrorInOneCycleDoesNotStopTheRelay` | O agendador captura qualquer `Throwable` e registra em ERROR | Teste verde |
| R2-05 | A interrupção no desligamento consumia uma das 10 tentativas não classificadas (baixa) | `environmentProblemsAreRetriedNotParked` | `InterruptedException` é retriável | Teste verde |
| R2-06 | O jitter passava do teto de 60 s (até 72 s), contra o blueprint §12.1 (baixa) | `retryDelayFollowsTheCappedBackoffPlusBoundedJitter` | `min(backoff + jitter, 60 s)` | Teste verde |
| R2-07 | O domínio aceitava autorização com total 0, que o CHECK `total_amount_cents > 0` rejeitaria no commit (baixa) | `anAuthorizationMustCarryAPositiveTotal` | Regra no aggregate (`Money.isPositive`) | Teste verde |
| R2-08 | `"quantity": 2.7` virava 2 e `"quantity": "2"` era aceito (baixa) | `quantityMustBeAJsonIntegerNotADecimalOrAString` | Coerção estrita para inteiros no Jackson do HTTP (`JsonInputConfiguration`) | Teste verde e `OrderApiIT.theRunningServiceRejectsNonIntegerQuantities` |
| R2-09 | Testes fracos: o IT do outbox no MySQL rodava em REPEATABLE READ (produção usa READ COMMITTED); o teste de crash tinha uma asserção que não podia falhar e não verificava o `event-id` da duplicata | Leitura do teste | `IsolationLevelDataSourceAdapter` em READ COMMITTED; o teste agora prova que as duas cópias têm o mesmo `event-id` | Testes verdes |

Também registrados, sem correção de código nesta fase: a ordem por agregado depende do relógio de quem grava, e um `PARKED` bloqueia os eventos seguintes do mesmo pedido (documentados no ADR-005 e em `orders-service.md`); `OrderSnapshot` sem `stalled_since` e entidade sem `@Version` (PEND-F2-08, Fase 4).

### 7.1. Análise estática (nova no gate)

| Ferramenta | Resultado inicial | Tratamento |
|---|---|---|
| SpotBugs 4.10.5 (esforço máximo) | 13 achados | Corrigidos os reais: `ProvisioningReport` expunha listas mutáveis; `Money.of` capturava `NullPointerException`; `HttpStatus.valueOf` lançava exceção para status não padrão; `getProperties()` (nulo) chamado duas vezes no `ApiExceptionHandler`. Excluídos com justificativa em `config/spotbugs/exclude.xml`: `CT_CONSTRUCTOR_THROW` (classes proxiadas pelo Spring não podem ser `final`) e `VA_FORMAT_STRING_USES_NEWLINE` em SQL. Resultado final: **0 achados**. |
| Spotless (palantir-java-format) | 52 arquivos Java fora do padrão (medido numa cópia isolada antes das correções) | Formatação aplicada uma vez (mudança mecânica, commit separado); o `verify` falha em qualquer violação nova |
| JaCoCo | — | Relatório gerado no `verify` e publicado como artefato do CI, sem meta artificial |

### 7.2. Defeitos de documentação

| # | Defeito | Correção |
|---|---|---|
| F2-D07 | O smoke test foi relatado como "35/35"; o `grep` contava também a linha final de resumo. São 34 verificações. | Corrigido aqui, no README, no checklist e na descrição do PR #17 |
