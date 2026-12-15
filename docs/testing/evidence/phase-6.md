# Evidências da Fase 6 — Observability Engineering

> Execuções reais no ambiente de nuvem do Claude Code, em 2026-12-15, no branch `claude/phase-6-observability`
> (base `main` `0bf5a4a`). Nada aqui foi executado no notebook pessoal. Decisão: [ADR-010](../../adr/ADR-010-distributed-observability.md).
> Operação: [observability.md](../../operations/observability.md). Roteiro: [observability-demo-script.md](../../operations/observability-demo-script.md).

## 0. Pré-condições verificadas antes de começar

| Verificação | Resultado |
|---|---|
| `origin/main` | `0bf5a4a` (merge do [#39](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/39) às 05:18:09Z); nenhum PR aberto |
| CI de push de `main` em `0bf5a4a` | [49469894557](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49469894557): **verde** |
| Baseline | 426 testes (234 + 174 + 18 E2E), confirmada no run [49465146514](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49465146514) de `3672149`; `0bf5a4a` só acrescentou documentação |
| Proteção de `main` (API autenticada, `rules/branches/main`) | **Ativa**: ruleset `main-protection` (29554232), `enforcement: active`, alvo `~DEFAULT_BRANCH`, regras `deletion`, `non_fast_forward`, `pull_request`, `required_status_checks` (strict) com os 4 checks. Divergência **mais restritiva** que o JSON proposto: `bypass_actors: []`. Nada foi reconfigurado |

## 1. O que foi entregue

| Área | Entrega | Onde |
|---|---|---|
| Tracing | Micrometer Tracing → OpenTelemetry SDK (OTLP/HTTP) nos 3 serviços; Spring Kafka com observação de producer e consumer | `spring-boot-starter-opentelemetry` (sem o registry OTLP), `application.yml` |
| Propagação pelo outbox | `OutboxWriter` grava o `traceparent` do span ativo; o relay publica num span `outbox publish` filho dele; o registro Kafka sai com exatamente um `traceparent` | `messaging-support`: `MessageTracing`, `MicrometerMessageTracing`, `W3cTraceContext`, `OutboxRelay` |
| Worker de pagamentos | `payments.traceparent` (migration 0007) + porta `PaymentTracing`; `payment attempt` filho do contexto do pedido | `TracedPaymentAttempts`, `ObservedPaymentProvider` |
| Spans de negócio | `saga.step` (9 passos), `saga.reconciliation`, `payment.provider`; nada de spans de `@Scheduled` nem de actuator | `SagaStepObserver`, `ActuatorObservationFilter` |
| Logs | Console JSON (`logstash`) sempre; OTLP → Collector → Loki no perfil `observability`; MDC por registro Kafka | `logback-spring.xml`, `KafkaMessageContextInterceptor`, `OpenTelemetryAppenderInstaller` |
| Métricas | `/actuator/prometheus`; `saga.step`, `saga.duration`, outbox, lag, DLT, replays, rebalances, tentativas, provider, reconciliação; *gauges* da Fase 5 expostos | §5 do guia |
| Compose | Perfil `observability`: Collector 0.167.0, Jaeger 2.20.0, Loki 3.7.11, Prometheus v3.17.0, Grafana 13.4.0 | `infrastructure/docker/compose.yaml`, `observability/` |
| Grafana | 4 dashboards como código (70 painéis), datasources com links log↔trace | `grafana/generate_dashboards.py` |
| Alertas | 14 regras (`promtool check config`: SUCCESS) | `prometheus/alerts.yml` |
| Smoke | `scripts/observability-smoke.sh` (pipeline real ponta a ponta) | §4 |

## 2. Traces reais dos quatro cenários (Jaeger, API v3)

Pedidos criados pelo `observability-smoke.sh` e pelo `demo-long-outage.sh` na stack Compose com `SPRING_PROFILES_ACTIVE=demo,observability`. O trace id foi lido de `orders_db.outbox_events.traceparent` e o trace inteiro, da API do Jaeger.

| Cenário | Trace | Serviços | O que o trace mostra |
|---|---|---|---|
| A — pedido confirmado | `562ecfbf8f4973ef8d6513687c729d85` | orders, inventory, payments | `http post /api/v1/orders` → `order.create` → `outbox publish` → `orders.created send` → `orders.created process` → `stock.reserve` → `outbox publish` → `inventory.reserved send/process` → `payment.request` → `payment attempt` → `payment provider authorize` → `payments.authorized` → `order.confirm` → `orders.confirmed` → `stock.confirm`; árvore conectada, 1 raiz |
| B — estoque insuficiente | `9a8d9b918b7484036f5a006b9a95cdda` | orders, inventory | `order.create` → `stock.reserve` (desfecho `REJECTED`) → `inventory.insufficient-stock` → `order.cancel-on-rejection` |
| C — pagamento recusado com compensação | `4d6ab14fe14d3439d04e672c7280c0c8` | orders, inventory, payments | `payment attempt` (provider `DECLINED`) → `payments.denied` consumido em dois ramos paralelos: `order.begin-cancellation` (Orders) e `stock.release` (desfecho `RELEASED`, Inventory) → `inventory.released` → `order.complete-cancellation`; 22 spans, árvore conectada |
| D — falha prolongada → DLT → replay auditado | `8a5eeff89dcb63522166194c44abed1a` | orders, inventory, payments | **37 spans, 1 raiz, 0 órfãos, profundidade 21, 2,5 min**: 8 entregas de `orders.created process` + `stock.reserve` com erro (5 s cada, PostgreSQL congelado) separadas pelo backoff real; `orders.created.inventory-service.dlt send` às 06:59:40; depois do replay auditado (07:00:03) a mesma árvore continua até `order.confirm` e `stock.confirm` |

Capturas: [A](img/phase-6-jaeger-trace-A.png) · [B](img/phase-6-jaeger-trace-B.png) · [C](img/phase-6-jaeger-trace-C.png) · [D](img/phase-6-jaeger-trace-D.png) · [busca](img/phase-6-jaeger-search.png).

![Trace do cenário D no Jaeger](img/phase-6-jaeger-trace-D.png)

### 2.1. Saída real do cenário D (política de produção)

`scripts/demo-long-outage.sh`, 2026-12-15 06:57–07:00Z, serviços com `demo,observability` (linhas de configuração da JVM do ambiente removidas; o valor da chave do registro na DLT foi trocado pela referência ao pedido, porque o gitleaks lê `key=<uuid>` como credencial):

```text
== 1. a product with 5 units
product 01a2787d-fca1-7316-abab-75dc1c72dd93

== 2. PostgreSQL (Inventory) frozen; an order is placed
order 01a2787d-fcd1-7234-ae4a-193d737b25ca: PENDING

== 3. waiting for the Inventory consumer to give up (8 deliveries, ~91 s of backoff)
parked after 135 s
- orders.created.inventory-service.dlt:0:1  key=<o pedido do passo 2>
    failure    TECHNICAL org.springframework.transaction.CannotCreateTransactionException: ...
    decision   ELIGIBLE - transient failure; origin orders.created

== 4. PostgreSQL is back: nothing reprocesses the parked event by itself
Inventory readiness: UP; order 01a2787d-fcd1-7234-ae4a-193d737b25ca is still PENDING

== 5. audited replay with the readiness gate
REPLAYED orders.created.inventory-service.dlt:0:1 event 01a2787d-fcd4-7366-b8db-dbfc1bfb16fc - orders.created:1:7

== 6. the saga completes
order 01a2787d-fcd1-7234-ae4a-193d737b25ca: CONFIRMED

== 7. a second replay run publishes nothing
0 replayed, 0 failed, 0 in doubt, 2 not replayed
```

O trace D prova a política de confiabilidade sem alterá-la: ~91 s são só as esperas (o tempo efetivo foi 135 s, porque cada entrega espera 5 s pelo banco), o banco voltar **não** reprocessa nada, e o replay é manual, auditado e idempotente (ADR-017). O registro reprocessado continua o trace original porque o `ops-cli` preserva os headers.

## 3. Logs (Loki), métricas (Prometheus) e dashboards (Grafana)

- **Loki:** logs dos três serviços com o `trace_id` do fluxo A ([captura](img/phase-6-grafana-loki-trace.png)) e busca pelo atributo `orderId` do MDC ([captura](img/phase-6-grafana-loki-order.png)). Atributos de cada registro: `trace_id`, `span_id`, `orderId`, `correlationId`, `eventId`, `eventType`, `topic`, `service_name`, `severity_text`. Exemplo real (Inventory): `orders.confirmed ... -> APPLIED reservation ... CONFIRMED (order ...)`, `scope_name=...InventoryEventListeners`.
- **Prometheus:** os 3 serviços com `up == 1`; `saga_duration_seconds` (p50/p95 por desfecho), `saga_step_seconds`, `payment_provider_seconds`, `saga_outbox_*`, `saga_consumer_lag`, `saga_dlt_*`, `saga_replays_received_total`; 14 regras carregadas ([alertas](img/phase-6-prometheus-alerts.png), [p95](img/phase-6-prometheus-p95.png)). `DeadLetterRecordsRetained` dispara com os registros retidos (comportamento esperado: um registro em DLT exige pessoa, mesmo depois do replay, até a retenção).
- **Grafana:** depois de 3 minutos de tráfego de demonstração, **61 das 63 consultas Prometheus dos 4 dashboards retornaram dados, 0 inválidas**. As 2 vazias são legítimas: nenhuma duplicata nem replay desde o último restart dos serviços (contadores criados sob demanda). Capturas: [Saga Overview](img/phase-6-grafana-saga-overview.png), [Kafka & Messaging](img/phase-6-grafana-kafka-messaging.png), [Payments & Reliability](img/phase-6-grafana-payments-reliability.png), [Infrastructure & Services](img/phase-6-grafana-infrastructure-services.png).

![Saga Overview com dados reais](img/phase-6-grafana-saga-overview.png)

## 4. Smoke tests na stack real

| Smoke | Resultado |
|---|---|
| `scripts/observability-smoke.sh` (versão final, depois das correções da §6 e da §7.1) | **33/33 verificações (2026-12-15 ~08:10Z, jars do gate final): Collector, Jaeger, Loki, Prometheus e Grafana prontos; fluxos A, B e C; traces conectados dos três serviços; logs por `trace_id` nos três serviços e por `orderId`; métricas e 14 regras; 3 datasources; 4 dashboards; consultas do Grafana pelo próprio Grafana; nenhum container de telemetria reiniciado. 60 das 63 consultas dos dashboards com dados logo depois do restart (sem dados: duplicatas, DLT e replays, que não ocorreram desde o restart), 0 inválidas** |
| `scripts/smoke-test.sh --with-services` com os serviços em `demo,observability` | **70/70** (nenhuma regressão funcional com a instrumentação ligada) |

## 5. Testes

### 5.1. Testes novos ou ampliados na fase

| Módulo | Teste | Prova |
|---|---|---|
| messaging-support | `MessageTracingTest` (9) | captura do contexto ativo; filho do contexto gravado; raiz nova sem contexto; sem vazamento entre trabalhos e threads; falha registrada; contexto **não amostrado** propagado com a decisão (bridge OTel real, exportador em memória) |
| messaging-support | `W3cTraceContextTest` | `traceparent` inválido descartado (nunca falha o fluxo) |
| messaging-support | `AbstractOutboxRelayIT` (+4, MySQL e PostgreSQL) | `traceparent` gravado no commit; contexto explícito prevalece; publicação num span filho com **um** header no mesmo trace e métricas do relay; sem tracer, o header original segue |
| messaging-support | `KafkaMessageContextInterceptorTest`, `SagaStepObserverTest`, `ObservabilityComponentsTest`, `ObservabilityAutoConfigurationTest`, `DeadLetterErrorHandlersTest` (+2) | MDC sem invenção e sem vazamento; cardinalidade (20 pedidos → 1 série); filtro do actuator; rebalances; escolha determinística do `MessageTracing`; contagem de DLT por tópico e categoria |
| orders | `OrderSagaUseCasesTest` (+3), `OrderOutboxResilienceIT` (restart), `OrdersServiceFoundationIT` (+1) | duração da saga só na transição terminal aplicada; o contexto sobrevive ao restart; só `health`, `info`, `prometheus` expostos |
| inventory | `InventoryServiceFoundationIT` (+1) | exposição do actuator |
| payments | `ObservedPaymentProviderTest` (4), `PaymentUseCasesTest` (+1), `PaymentFlowIT` (+1), `PaymentsServiceFoundationIT` (+1, migration 0007) | `UNCERTAIN` não é erro; o worker continua o trace do pedido em outra thread |
| e2e-tests | `SagaObservabilityIT` (5) | ver [E2E_SCENARIOS.md](../E2E_SCENARIOS.md#testes-e2e-de-observabilidade-fase-6) |

### 5.2. Gate completo

`./mvnw clean verify` no Claude Code, commit árvore final do branch (base `0bf5a4a`; depois do gate só mudaram documentação e uma verificação do `observability-smoke.sh`): **BUILD SUCCESS em 15:06 min (término 2026-12-15T08:03:55Z): **487 testes, 0 falhas** (278 unitários e de arquitetura + 186 de integração + 23 E2E), SpotBugs 0 nos 5 módulos, Spotless sem violações**

| Módulo | Unitários e arquitetura | Integração / E2E |
|---|---|---|
| messaging-support | 98 (62 → 98) | 57 (49 → 57) |
| orders-service | 77 (74 → 77) | 39 (38 → 39) |
| inventory-service | 59 | 55 (54 → 55) |
| payments-service | 38 (33 → 38) | 29 (27 → 29) |
| ops-cli | 6 | 6 |
| e2e-tests | — | 23 (18 → 23) |
| **Total** | **278** (234 → 278) | **186 + 23 E2E** (174 + 18 → 186 + 23) |

Outros gates: Spotless sem violações; SpotBugs **0** achados (sem novas exclusões); `promtool check config` SUCCESS (14 regras); `shellcheck -x` em `scripts/*.sh` sem achados; `actionlint` 1.7.12 sem achados; `scripts/check-image-versions.sh` (Jaeger incluído) ok; gitleaks sem vazamentos no histórico e nas mudanças *staged* (`scripts/check-secrets.sh`, executado antes de cada commit); Mermaid validado (17 blocos nos arquivos alterados, 0 falhas).

## 6. Defeitos encontrados e corrigidos durante a fase

| ID | Defeito | Como apareceu | Correção | Teste |
|---|---|---|---|---|
| F6-D01 | Com a observação do `KafkaTemplate` ligada, o primeiro envio consulta o *cluster id* por um `AdminClient` com timeouts padrão; com o broker fora, o relay ficava bloqueado ~30 s (dentro do lease) | `OrderOutboxResilienceIT` vermelho: nenhum `last_error` em 30 s | `spring.kafka.admin.operation-timeout: 3s`, `request.timeout.ms`/`default.api.timeout.ms` 3000 nos 3 serviços | `OrderOutboxResilienceIT` verde (23 s) |
| F6-D02 | `NONE` de `W3cTraceContext` criado antes do `Pattern` estático (ordem de inicialização) | SpotBugs `SI_INSTANCE_BEFORE_FINALS_ASSIGNED` | constantes declaradas antes de `NONE` | `W3cTraceContextTest` |
| F6-D03 | Histogramas de `payment.provider` e `saga.reconciliation` não publicados: os painéis de p50/p95 do provider ficariam vazios | `SagaObservabilityIT.metricsAreExposedWithBoundedLabelsOnly` (sem `payment_provider_seconds_bucket`) | `management.metrics.distribution.percentiles-histogram` dos dois | o mesmo E2E; consulta dos dashboards |
| F6-D04 | Jaeger 2.23.0 removeu a API de consulta v1 usada pelo datasource Jaeger do Grafana 13.4 (health 404) | smoke e health do datasource | Jaeger fixado em **2.20.0** (última com a API v1; verificado 2.20 = 200, 2.21 = 404); testes e smoke usam a API v3 | smoke: datasource `jaeger` healthy |
| F6-D05 | Grafana com 256 MiB era morto por OOM ao renderizar os dashboards (6 reinícios): painéis "No data" com o Prometheus cheio de dados | captura dos dashboards; `docker events` registrou `oom` | limite medido: 512 MiB (uso ~288 MiB); instalação de plugins de saída desligada | smoke: "Grafana answers a panel query" e "no telemetry container restarted" (novos) |
| F6-D06 | Painéis do Collector consultavam `otelcol_*_total`; o Collector 0.167 expõe os contadores sem o sufixo | verificação das consultas dos dashboards | nomes reais (`otelcol_receiver_accepted_spans`, `otelcol_exporter_sent_spans`...) | verificação das 63 consultas |
| F6-D07 | `scripts/infra-down.sh` não derrubava o perfil `observability` | 5 containers continuaram de pé | `--profile observability` no `down` | execução |
| F6-D08 | Fragilidade de *timing* registrada, não de código: o `ReliabilityIT` do portão de prontidão recebeu *timeout* (5 s) em vez de `503` com o PostgreSQL congelado, quando a máquina rodava ao mesmo tempo a stack Compose, a demonstração e o navegador | primeira execução do módulo E2E sob carga | o portão falha fechado nos dois casos (seguro); sem carga concorrente o `ReliabilityIT` passou (9/9) nos dois gates completos da fase. Não houve mudança de código; o risco fica registrado (PEND-F6-07) | `ReliabilityIT` no gate sem carga concorrente |

Falhas de teste que eram erros do próprio teste (não do código): a consulta `outboxRow` do `OrderOutboxResilienceIT` não selecionava `traceparent`; o E2E reutilizava uma conexão JDBC que o helper fecha; dois testes esperavam a flag `-01` e o OTel 1.68 emite `-03` (bit de *trace id* aleatório, W3C nível 2).

## 7. Revisão adversarial (Tech Lead)

| Pergunta | Verificação | Resultado |
|---|---|---|
| O contexto se perde em algum salto? | E2E e smoke exigem árvore única, sem órfãos, em A, C e D | Não se perde: HTTP, outbox, Kafka, worker, DLT e replay |
| Um pedido pode receber o trace id de outro? | `twoConcurrentOrdersNeverShareATrace`; `MessageTracingTest.contextsOfConcurrentWorkStayIndependent` | Não |
| O MDC vaza entre threads/registros? | `KafkaMessageContextInterceptorTest` (limpeza em sucesso e falha, threads concorrentes) | Não |
| Cardinalidade | teste de 20 pedidos → 1 série; scrape real sem id de pedido, pagamento ou trace como label | Sem labels de alta cardinalidade |
| Logs realmente coletados? | smoke consulta o Loki por `trace_id` nos 3 serviços e por `orderId` | Sim |
| Spans artificiais? | `@Scheduled` e actuator sem spans; reconciliação em trace próprio, não forçada no pedido | Sem spans triviais |
| A exportação bloqueia o negócio? | Jaeger congelado no E2E; exportador em lote com fila de 2048 e timeouts de 2/5 s; F6-D01 corrigido | Não bloqueia |
| Dashboards vazios ou PromQL errada? | 63 consultas executadas; F6-D03, D05 e D06 corrigidos | 61 com dados, 0 inválidas |
| Falso positivo nos testes? | o trace id é lido do banco, do header e do Jaeger e precisa coincidir; o `ObservabilityAutoConfigurationTest` falharia com o no-op | Os testes falham sem a propagação |
| Domínio contaminado? | ArchUnit dos 3 serviços (domínio só JDK; aplicação sem telemetria); `PaymentTracing` sem tipos de telemetria | Sem dependência |
| Versões | Boot 4.2.0: Micrometer 1.18.0, Tracing 1.8.0, OTel 1.68.0; appender 2.34.0-alpha (API 1.68.0); Jaeger 2.20.0 pela compatibilidade com o Grafana | Compatíveis (verificado em execução) |
| Segurança | actuator só `health`/`info`/`prometheus`; Grafana com login, senha gerada, sem cadastro nem anônimo; portas em `127.0.0.1`; sem dados de cartão; logs sem segredos | Ok para a demonstração; `/actuator/prometheus` sem autenticação é risco registrado para produção |

### 7.1. Revisão independente

Um revisor separado (agente só de leitura, sem acesso às minhas conclusões) leu o diff inteiro da fase, conferindo nomes de propriedades e classes nos jars do Boot 4.2.0 e o bytecode do spring-kafka 4.2.0. **Nenhum achado alto.** Todos foram tratados:

| ID | Severidade | Achado | Tratamento | Teste |
|---|---|---|---|---|
| R6-01 | Média | A leitura de `payments.traceparent` rodava **dentro** da transação de claim, com as linhas travadas (`FOR UPDATE SKIP LOCKED`): uma ida a mais ao banco por pagamento, e uma falha dessa leitura de telemetria desfaria o claim | A leitura saiu da aplicação e da transação: `JdbcPaymentTraceContexts` (infraestrutura) lê em instrução própria, e um erro vira "trace novo". A porta `PaymentTracing` não recebe mais o contexto; `ClaimedAttempt` e `PaymentRepository` voltaram ao que eram | `PaymentFlowIT.theWorkerContinuesTheTraceOfTheRequestThatCreatedThePayment`, `PaymentUseCasesTest` |
| R6-02 | Baixa (latente) | Depois de um passo concluído (talvez já commitado), o cálculo das tags e o `stop()` da observação ainda podiam lançar exceção: retry no listener ou 500 no `POST` de um pedido criado | `SagaStepObserver`, `ObservedPaymentProvider` e `MicrometerMessageTracing.SpanOperation` isolam a contabilidade de telemetria (falha só vira log `DEBUG`); valores nulos de atributos ignorados | `SagaStepObserverTest.aTelemetryFailureAfterTheStepNeverReachesTheCaller` |
| R6-03 | Baixa | Se a finalização do relay falhasse (banco fora), os spans restantes do lote não eram encerrados | `try/finally` encerra os spans ainda abertos; as linhas continuam com o lease, como antes | revisão de código; `AbstractOutboxRelayIT` |
| R6-04 | Baixa | O gauge de lag fazia até quatro chamadas de 10 s por assinatura no pool de agendamento compartilhado, e uma assinatura ilegível interrompia as outras | Timeout de 5 s e isolamento por assinatura (aviso uma vez por queda) | E2E (`saga_consumer_lag` presente) |
| R6-05 | Baixa (teste) | O IT do relay não provava que o span `outbox publish` estava **corrente** durante o envio | O IT registra o contexto corrente dentro do `send` e exige o span id do `outbox publish` | `AbstractOutboxRelayIT.theRelayPublishesInsideAChildSpan…` (MySQL e PostgreSQL) |
| R6-06 | Baixa (teste) | Um salto que perdesse o contexto iniciaria outro trace, invisível para a checagem de "árvore conectada" | Os testes de rejeição e compensação exigem que **todos** os fatos do pedido nas três bases tenham o mesmo trace id, e os spans de envio no trace | `SagaObservabilityIT` |

O revisor também confirmou, sem achados: escopos e MDC fechados em todos os caminhos; um único header `traceparent` com a observação do producer; tratamento de `DuplicateEventException` inalterado; labels todos de conjunto fechado; migration 0007 e parâmetros do `INSERT` (20 colunas, 20 valores); `saga.duration` registrado uma única vez por saga; propriedades válidas no Boot 4.2 e exposição do actuator restrita a `health`, `info` e `prometheus`. O teste "backend de traces fora" é válido mas fraco (a exportação já é assíncrona): fica registrado como tal.

## 8. Product Review

- **Valor:** a pergunta "onde está o pedido X e por quê?" passou a ter resposta em minutos, sem acesso aos bancos: Jaeger mostra o caminho e o ponto de parada, o Loki explica o que aconteceu, o Grafana mostra se é um caso isolado ou sistêmico. O cenário D é a demonstração mais forte do projeto: uma falha prolongada, a DLT e o replay auditado visíveis num único trace.
- **Custo:** ~529 MiB a mais com o perfil `observability` (medido: Grafana 288, Prometheus 89, Loki 74, Collector 46, Jaeger 32); o perfil padrão não mudou. Cada serviço: RSS de 349 a 412 MiB com a instrumentação.
- **Limites honestos:** limiares *DEMO*, sem notificação externa, Jaeger em memória, sem *tail sampling*; a latência medida é de demonstração, não baseline.

## 9. Memória medida (stack completa com observabilidade)

```text
contêiner | memória | CPU (instantâneo de docker stats, 2026-12-15 ~07:21Z, depois do tráfego de demonstração)
saga-commerce-grafana-1|288.3MiB / 512MiB|2.29%
saga-commerce-jaeger-1|31.98MiB / 384MiB|0.06%
saga-commerce-otel-collector-1|45.98MiB / 256MiB|0.04%
saga-commerce-postgres-1|28.86MiB / 256MiB|0.08%
saga-commerce-prometheus-1|89.09MiB / 384MiB|2.21%
saga-commerce-loki-1|73.61MiB / 384MiB|0.62%
saga-commerce-kafka-1|570.3MiB / 768MiB|195.66%
saga-commerce-mysql-1|198.8MiB / 512MiB|4.77%
orders-service RSS=412 MiB
inventory-service RSS=360 MiB
payments-service RSS=349 MiB
```

## 10. Verificação depois do merge (`main` `db544e5`)

Feita em 2026-12-15, depois do merge do [#40](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/40), sem abrir PR (os registros entram no primeiro PR da Fase 7).

| Verificação | Resultado |
|---|---|
| Merge | `db544e5` em 2026-12-15T08:48:33Z, pelo responsável, base `main`, head `0df688a`. `git diff 0df688a db544e5` vazio: o código integrado é exatamente o código testado |
| Checks do PR no head `0df688a` | Os 4 obrigatórios verdes antes do merge: build, integração (com o E2E), gitleaks (runs [49494672223](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49494672223) e [49494776209](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49494776209)) e *Dependency review* |
| CI de push de `main` | Run [49501058071](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49501058071): **verde** (build, integração com o E2E e gitleaks; término 09:05:34Z; mesmas contagens do gate: 278 unitários + 186 de integração + 23 E2E, SpotBugs 0) |
| Gate no código integrado (*worktree* limpo de `db544e5`) | `./mvnw clean verify`: **487 testes, 0 falhas** (98+77+59+38+6 unitários e de arquitetura; 57+39+55+29+6 de integração; 23 E2E, com os 5 do `SagaObservabilityIT`); SpotBugs 0 nos 6 módulos; Spotless ok; BUILD SUCCESS em 15:21 (término 2026-12-15T09:06:34Z) |
| Testes presentes no código integrado | `SagaObservabilityIT` com 5 testes; módulos e contagens iguais às do gate da fase (tabela da seção 5) |
| Proteção de `main` | Ruleset `main-protection` ativo pela API (`rules/branches/main`): `pull_request`, `required_status_checks` com os 4 contextos e `strict`, `non_fast_forward`, `deletion` |
| PRs abertos | Nenhum |
| Configurações da observabilidade | `otelcol validate` ok (Collector 0.167.0); `promtool check rules` e `check config` SUCCESS, 14 regras (Prometheus v3.17.0); `loki -verify-config` ok (3.7.11); `docker compose config` dos perfis `core` e `observability` ok, com as 5 imagens fixadas, limites de memória e portas em `127.0.0.1` |
| Dashboards | 4 JSON válidos; `generate_dashboards.py` os reproduz byte a byte (nenhuma edição manual divergente) |
| Material preservado | 13 capturas `phase-6-*` (PNG válidos, 1600 px de largura), `diagrams.md` §10 e §11 (11 blocos Mermaid no arquivo), `observability.md` e `observability-demo-script.md` |

### 10.1. Appender OTel/Logback (`opentelemetry-logback-appender-1.0` `2.34.0-alpha`)

- **Compatibilidade:** o POM do artefato depende de `opentelemetry-api` **1.68.0**, a mesma versão que o Spring Boot 4.2.0 gerencia (única versão do SDK resolvida no repositório local). A instrumentação importa Logback `[1.0,2)`. É a versão mais recente publicada no Maven Central (metadados de 2026-11-19); a API 1.69.0 já existe, mas o Boot ainda gerencia a 1.68.0, então **nada foi atualizado**.
- **Estabilidade:** `-alpha` marca o **módulo** como ainda instável no projeto OpenTelemetry. Configuração e atributos emitidos podem mudar entre versões menores. O comentário anterior do `pom.xml` dizia que o sufixo se referia à API de instrumentação; estava impreciso e foi corrigido.
- **Risco controlado:**
  - O log no console (JSON) não depende do appender.
  - Sem endpoint OTLP, o SDK descarta os registros.
  - Eventos anteriores à instalação do SDK ficam num buffer interno do appender e são reemitidos depois.
- **Lacuna encontrada:** nenhum teste do CI exercita o appender; só o `scripts/observability-smoke.sh` prova que os logs chegam ao Loki com `trace_id` e MDC. Registrada como **PEND-F6-08** (P7-06 da Fase 7), junto com a regra de rodar esse smoke a cada *bump*, até o teste existir.
