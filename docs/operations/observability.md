# Observabilidade — guia de operação

> Decisão de arquitetura: [ADR-010](../adr/ADR-010-distributed-observability.md). Evidências da execução real:
> [phase-6.md](../testing/evidence/phase-6.md). Roteiro de demonstração: [observability-demo-script.md](observability-demo-script.md).

Este guia explica **o que é coletado, por onde passa, como subir, como consultar e como investigar um pedido** com
Jaeger, Loki, Prometheus e Grafana. Tudo o que está descrito aqui foi executado e verificado; as evidências e os
números ficam no documento de evidências da fase, nunca neste guia.

## 1. Visão geral

| Sinal | Origem | Caminho | Onde consultar |
|---|---|---|---|
| Traces | Micrometer Tracing (bridge OpenTelemetry) nos 3 serviços | OTLP/HTTP → OpenTelemetry Collector → Jaeger | Jaeger UI, Grafana (Explore → Jaeger) |
| Logs | Logback: console JSON + appender OpenTelemetry | OTLP/HTTP → OpenTelemetry Collector → Loki (OTLP nativo) | Grafana (Explore → Loki) |
| Métricas | Micrometer (registry Prometheus) | Prometheus faz *scrape* de `/actuator/prometheus` | Prometheus, Grafana (dashboards) |

```mermaid
flowchart LR
    subgraph Host["Serviços (JVMs no host)"]
        O[orders-service]
        I[inventory-service]
        P[payments-service]
    end
    subgraph Obs["Perfil Compose observability"]
        C[OpenTelemetry Collector<br/>:4318 OTLP/HTTP]
        J[Jaeger v2<br/>:16686]
        L[Loki 3<br/>:3100]
        PR[Prometheus<br/>:9090]
        G[Grafana<br/>:3000]
    end
    O & I & P -- "traces + logs (OTLP)" --> C
    C -- traces --> J
    C -- logs --> L
    PR -- "scrape /actuator/prometheus" --> O & I & P
    G --> PR & L & J
```

Princípios que guiaram a implementação:

1. **A observabilidade acompanha a arquitetura, não a altera.** Nenhum fluxo de negócio depende de um componente de
   telemetria; nada muda na coreografia, nos contratos dos sete eventos, no outbox, na inbox, nos retries ou no replay.
2. **O domínio não conhece OpenTelemetry.** Aggregates e Value Objects são Java puro (ArchUnit). Os spans de negócio
   são abertos nos adapters de infraestrutura; o único ponto na camada de aplicação é a porta `PaymentTracing`, uma
   interface sem nenhum tipo de telemetria.
3. **Identificadores vão para traces e logs; métricas só têm labels de cardinalidade limitada** (ver §6).
4. **Telemetria indisponível nunca falha o negócio**: exportação assíncrona em lote, timeouts curtos, descarte quando a
   fila enche (testado em E2E com o Jaeger congelado).

## 2. Como subir

```bash
scripts/init-env.sh
```

O `.env` gerado inclui `GRAFANA_ADMIN_PASSWORD` aleatória (usuário `admin`). Se o seu `.env` foi gerado antes da observabilidade,
acrescente a variável manualmente (veja `.env.example`) ou regenere com `scripts/init-env.sh --force` (atenção: novas
senhas de banco exigem recriar os volumes).

```bash
./mvnw -DskipTests package
```

```bash
scripts/infra-up.sh core observability
```

```bash
SPRING_PROFILES_ACTIVE=demo,observability scripts/start-services.sh
```

```bash
scripts/observability-smoke.sh
```

| Componente | URL local | Observação |
|---|---|---|
| Grafana | http://localhost:3000 | login `admin` + `GRAFANA_ADMIN_PASSWORD`; home = *Saga Overview* |
| Jaeger UI | http://localhost:16686 | traces em memória (perdidos ao reiniciar o container) |
| Prometheus | http://localhost:9090 | `/alerts` lista as regras de alerta ([slos.md](slos.md)) |
| Loki | http://localhost:3100 | API; a consulta é feita pelo Grafana |
| Collector | http://localhost:4318 (OTLP/HTTP), :4317 (gRPC), :13133 (health) | entrada única de traces e logs |

Todas as portas são publicadas apenas em `127.0.0.1`. Sem o perfil `observability`, o ambiente padrão (`core`) continua
leve e os serviços não exportam nada: o perfil Spring `observability` é o que configura os endpoints OTLP.

## 3. Tracing distribuído

### 3.1 O que gera spans

| Span | Onde | Pai |
|---|---|---|
| `http post /api/v1/orders` | Spring MVC (automático) | raiz do trace (ou o `traceparent` do cliente) |
| `order.create` | `OrderController` (`saga.step`) | HTTP |
| `outbox publish` | `OutboxRelay` (messaging-support) | **o contexto gravado com o fato** (`outbox_events.traceparent`) |
| `<tópico> send` | Spring Kafka (observação do `KafkaTemplate`) | `outbox publish` |
| `<tópico> receive` / processo do listener | Spring Kafka (observação do listener) | o `traceparent` do header Kafka |
| `stock.reserve`, `stock.confirm`, `stock.release` | `InventoryEventListeners` (`saga.step`) | consumer |
| `payment.request` | `PaymentEventListeners` (`saga.step`) | consumer |
| `payment attempt` | worker de pagamentos (`TracedPaymentAttempts`) | **o contexto gravado em `payments.traceparent`** |
| `payment provider authorize` / `status` | `ObservedPaymentProvider` | `payment attempt` |
| `order.confirm`, `order.begin-cancellation`, `order.complete-cancellation`, `order.cancel-on-rejection` | `OrderEventListeners` (`saga.step`) | consumer |
| `reconciliation orders` / `inventory` / `payments` | jobs de reconciliação | raiz própria (não pertence a um pedido) |

Não há spans triviais: as execuções `@Scheduled` (relay, worker, purgas, gauges) **não** geram spans
(`management.observations.enable.tasks.scheduled.execution: false`), e requisições ao actuator (scrape, probes) são
filtradas por `ActuatorObservationFilter`. Um poll vazio do worker não aparece no Jaeger.

### 3.2 Propagação pelo Transactional Outbox

O ponto crítico da fase: o evento é **gravado** dentro da transação de negócio e **publicado** depois, por outra
thread (o relay) — às vezes por outra instância, depois de um restart. O contexto não pode viver em um `ThreadLocal`
da requisição.

```mermaid
sequenceDiagram
    autonumber
    participant API as OrderController (span HTTP)
    participant W as OutboxWriter
    participant DB as orders_db.outbox_events
    participant R as OutboxRelay (outra thread)
    participant K as Kafka
    participant C as Consumer (Inventory)
    API->>W: append(evento) dentro da transação
    W->>W: MessageTracing.current() → traceparent do span ativo
    W->>DB: INSERT ... traceparent (mesmo commit do pedido)
    Note over DB: o contexto sobrevive a restart e a troca de instância
    R->>DB: claim (FOR UPDATE SKIP LOCKED)
    R->>R: span "outbox publish" filho do traceparent gravado
    R->>K: send dentro do span (Spring Kafka injeta o traceparent do span de envio)
    K->>C: record com header traceparent
    C->>C: span do consumer filho do header, saga.step, e o novo outbox herda o contexto
```

Detalhes verificados por teste:

- `OutboxWriter` preenche `traceparent`/`tracestate` com o contexto ativo quando a mensagem não traz um
  (`AbstractOutboxRelayIT.theWriterStoresTheContextOfTheActiveSpanWithTheFact`, MySQL e PostgreSQL).
- O relay publica num span **filho** do contexto gravado, e o registro Kafka tem **exatamente um** header
  `traceparent` do mesmo trace (`...theRelayPublishesInsideAChildSpanOfTheStoredContext...`). O Spring Kafka remove o
  header copiado do outbox antes de injetar o do span de envio.
- Sem tracer, o header ainda carrega o contexto original (`withoutATracerTheStoredContextStillTravelsInTheHeader`).
- Restart entre commit e publicação: a nova instância publica no trace original
  (`OrderOutboxResilienceIT.anEventCommittedBeforeARestartIsPublishedByTheNextInstance`).
- Um `traceparent` inválido (coluna ou header) é descartado por `W3cTraceContext` e o trabalho começa um trace novo —
  telemetria nunca quebra o fluxo.

### 3.3 Worker de pagamentos

O pagamento é criado pelo consumer de `inventory.reserved` e processado depois pelo worker (outra thread, possivelmente
outra instância, possivelmente horas depois numa reconciliação de `UNKNOWN`). A migration
`payments-0007-add-payment-traceparent` acrescenta `payments.traceparent` (nullable, somente telemetria). O worker
recupera esse valor e abre `payment attempt` como filho; a chamada ao provider, a transação do resultado e o evento
`payments.authorized`/`payments.denied` entram nesse span (`PaymentFlowIT.theWorkerContinuesTheTraceOfTheRequest...`).

### 3.4 Um trace por saga, não um trace forçado

Cada pedido gera **uma árvore conectada** com uma única raiz (o POST). O E2E verifica que todo span tem o pai dentro do
trace (`SagaObservabilityIT.assertSingleConnectedTree`). Os jobs de reconciliação **não** são forçados dentro do trace
de um pedido: são traces próprios. O replay de DLT (ADR-017) preserva os headers originais do registro; o consumo do
registro reprocessado continua, portanto, o trace original (o reprocessamento aparece no mesmo trace, com o atraso
real) e é contado em `saga.replays.received`.

### 3.5 Sampling

| Ambiente | Configuração | Motivo |
|---|---|---|
| Padrão (`application.yml`) | `parent-based`, 10% das raízes (`TRACING_SAMPLING_PROBABILITY`) | custo previsível; uma saga amostrada é amostrada inteira (a decisão viaja no `traceparent`) |
| Perfil `observability` e E2E | 100% | evidência determinística para testes, demonstração e vídeo |

Em produção, a evolução recomendada é *tail sampling* no Collector (guardar 100% dos traces com erro, anomalia ou
compensação e uma fração dos demais). Não está implementado nesta fase.

## 4. Logs

- **Console**: JSON estruturado (`logging.structured.format.console: logstash`) em todos os perfis. Campos:
  `@timestamp`, `level` (severidade), `logger_name` (componente), `thread_name`, `message`, `service`, `traceId`,
  `spanId` e as chaves de MDC abaixo; `stack_trace` em erros.
- **MDC por registro Kafka** (`KafkaMessageContextInterceptor`): `orderId` e `correlationId` (a chave do registro;
  na v1 a correlação é o pedido), `eventId`, `eventType` (headers do relay), `topic` e `replayOf` (registro vindo de
  replay). Os valores vêm do registro, nunca são inventados, e são removidos após cada registro (sucesso ou falha) —
  testado com threads concorrentes.
- **MDC adicional**: `errorCategory` enquanto um registro é enviado à DLT; `paymentId` durante uma tentativa de pagamento.
- **Loki**: o appender OpenTelemetry exporta os mesmos registros via OTLP (somente no perfil `observability`). `trace_id`
  e `span_id` ficam como *structured metadata*, assim como as chaves de MDC listadas no `logback-spring.xml`; os labels
  indexados são os atributos de recurso (`service_name`, `deployment_environment`...). Retenção local: 72 h.
- **Sem dados sensíveis**: os logs não contêm senhas, tokens, nem dados de cartão (o simulador não recebe nenhum).

Consultas úteis (Grafana → Explore → Loki):

```text
{service_name="inventory-service"} | trace_id="<traceId>"
{service_name=~"orders-service|inventory-service|payments-service"} | orderId="<orderId>"
{service_name=~".+-service"} | severity_text=~"ERROR|WARN"
{service_name=~".+-service"} |~ "dead-lettered"
{service_name="payments-service"} |~ "UNKNOWN|manual review"
```

## 5. Métricas

Expostas em `/actuator/prometheus` (o actuator HTTP expõe somente `health`, `info` e `prometheus`). Todas recebem a
tag `application` e o Prometheus acrescenta `service` (do alvo de scrape).

### 5.1 Métricas da saga

| Métrica Prometheus | Tipo | Labels | Significado |
|---|---|---|---|
| `saga_step_seconds_*` | histograma | `step`, `outcome`, `error` | cada passo local da saga (`order.create`, `stock.reserve`, `stock.confirm`, `stock.release`, `payment.request`, `order.confirm`, `order.cancel-on-rejection`, `order.begin-cancellation`, `order.complete-cancellation`) |
| `saga_duration_seconds_*` | histograma | `outcome` (`CONFIRMED`, `CANCELLED_INSUFFICIENT_STOCK`, `CANCELLED_PRODUCT_UNAVAILABLE`, `CANCELLED_PAYMENT_DENIED`) | do pedido persistido (`created_at`) ao estado terminal (`updated_at` da transição), timestamps duráveis |
| `saga_outbox_publications_total` | contador | `topic`, `outcome` (`SENT`, `RETRY_SCHEDULED`, `PARKED`, `LEASE_LOST`) | finalizações do relay |
| `saga_outbox_publish_delay_seconds_*` | histograma | — | do fato (`created_at` da linha) ao ack do broker |
| `saga_consumer_lag` | gauge | `consumer_group`, `topic` | registros ainda não commitados pelo grupo (offset final − offset commitado, lido do broker) |
| `saga_dlt_published_total` | contador | `topic` (DLT), `category` | registros enviados à DLT por este serviço |
| `saga_replays_received_total` | contador | `topic` | registros reprocessados de uma DLT e recebidos de novo |
| `saga_kafka_rebalances_total` | contador | `event` (`assigned`, `revoked`, `lost`) | mudanças de atribuição de partições |
| `saga_payments_attempts_total` | contador | `outcome` (`AUTHORIZED`, `DENIED`, `UNKNOWN`, `FENCED`, `CONTRADICTED`, `LEASE_EXPIRED`) | tentativas do worker |
| `payment_provider_seconds_*` | histograma | `operation`, `outcome` (`APPROVED`, `DECLINED`, `FOUND_*`, `NOT_FOUND`, `UNCERTAIN`, `FAILED`) | chamadas ao provider simulado |
| `saga_reconciliation_seconds_*` | histograma | `task`, `outcome` | execuções das reconciliações locais (a *tag* não se chama `job`: esse *label* é do Prometheus) |

`saga_duration` é registrado uma única vez por saga: só a transição **aplicada** que leva a um estado terminal o
mede (uma reentrega ou um replay é `NO_OP` e não mede de novo).

### 5.2 Métricas da reconciliação e das DLTs

| Métrica Prometheus | Significado |
|---|---|
| `saga_outbox_events{status}` | linhas **atuais** do outbox ainda não confirmadas pelo broker, por estado (`PENDING`, `IN_FLIGHT`, `PARKED`; linhas `SENT` não são contadas) — não é volume histórico |
| `saga_outbox_oldest_pending_age_seconds` | idade do evento não publicado mais antigo, medida a cada 30 s (`backlog-interval`) e publicada como medida (até a revisão final era recalculada no *scrape* e crescia até 30 s depois de o evento já ter sido publicado) |
| `saga_dlt_records{topic}` | registros **retidos** em cada DLT (estado atual, não volume) |
| `saga_orders_stalled{status}` | pedidos não terminais sem progresso |
| `saga_inventory_reservations_aged`, `saga_inventory_invariant_violations` | diagnóstico do Inventory |
| `saga_payments_unknown`, `..._manual_review`, `..._overdue`, `..._expired_leases`, `..._provider_mismatches` | backlog de pagamentos |
| `saga_payments_provider_check_lag_seconds` | atraso da conferência das decisões finais com o provedor; 0 quando ela alcançou a decisão mais nova |
| `saga_payments_provider_amount_mismatches_total` | consultas em que o provedor tinha **outro valor** para o pagamento (detalhe no log ERROR; alerta `PaymentProviderAmountMismatch`) |
| `saga_anomalies_total{consumer}`, `inbox_duplicates_total{consumer}` | anomalias e duplicatas absorvidas pela inbox |

### 5.3 Métricas de plataforma

JVM (`jvm_*`), CPU (`process_cpu_usage`), HTTP (`http_server_requests_seconds_*`, histograma), pool de conexões
(`hikaricp_*`), Kafka listener e producer (`spring_kafka_listener_seconds_*`, `spring_kafka_template_seconds_*`,
histogramas) e as métricas do cliente Kafka (`kafka_consumer_fetch_manager_records_lag_max`, visão do cliente, que some
quando o consumer para — por isso existe `saga_consumer_lag`, visão do broker).

### 5.4 Percentis

p50/p95 são calculados pelo Prometheus a partir dos buckets (`histogram_quantile`), nunca a partir de médias:

```text
histogram_quantile(0.95, sum by (le, outcome) (rate(saga_duration_seconds_bucket[5m])))
histogram_quantile(0.95, sum by (le, step) (rate(saga_step_seconds_bucket[5m])))
histogram_quantile(0.50, sum by (le, operation) (rate(payment_provider_seconds_bucket[5m])))
```

Os valores medidos no ambiente local são **de demonstração** (volume pequeno, uma máquina), não uma baseline de
capacidade. O benchmark com carga controlada está em [performance-baseline.md](../testing/evidence/performance-baseline.md).

## 6. Cardinalidade

Nunca são labels de métrica: `orderId`, `eventId`, `paymentId`, `reservationId`, `correlationId`, `traceId`, chave de
idempotência ou qualquer texto livre. Esses valores ficam em atributos de span (`saga.order.id`,
`messaging.message.id`, `saga.payment.id`...) e em logs.

Labels permitidos: `service`/`application`, `topic`, `consumer_group`/`consumer`, `step`, `operation`, `outcome`,
`status`, `category`, `event`, `task`, `error` — todos de conjunto fechado e pequeno.

Testes: `SagaStepObserverTest` (20 pedidos → 1 série, nenhum valor com formato UUID nos labels) e
`SagaObservabilityIT.metricsAreExposedWithBoundedLabelsOnly` (o scrape real dos três serviços não contém o id do
pedido, do pagamento nem o trace id fora de exemplars).

## 7. Dashboards (Grafana, provisionados como código)

| Dashboard | Perguntas que responde |
|---|---|
| **Saga Overview** | quantos pedidos, como terminaram, quanto tempo a saga leva (p50/p95 por desfecho), compensações, anomalias, pedidos parados, `UNKNOWN`, DLTs; erros recentes (Loki) |
| **Kafka & Messaging** | outbox por estado, idade do pendente mais antigo, publicações e atraso fato→ack, lag por assinatura, processamento do listener, duplicatas, rebalances, DLTs e replays |
| **Payments & Reliability** | tentativas por desfecho, latência e respostas do provider, `UNKNOWN`/revisão manual/atrasos/leases expirados, reconciliações, invariantes do estoque |
| **Infrastructure & Services** | disponibilidade, HTTP (taxa, erros, p95), JVM, CPU, GC, threads, pool de conexões, lag na visão do cliente, saúde do pipeline de telemetria |

Os JSON ficam em `infrastructure/docker/observability/grafana/dashboards/` e são gerados por
`generate_dashboards.py` (edite o script, não o JSON; dashboards provisionados são somente leitura). Links entre
fontes: linha de log → trace no Jaeger (campo derivado `trace_id`); span → logs do mesmo trace no Loki; exemplar de
latência no Prometheus → trace.

## 8. Alertas

38 regras em `infrastructure/docker/observability/prometheus/alerts.yml`: *recording rules* de SLI, alertas de *burn rate* dos SLOs candidatos e alertas operacionais. Ficam visíveis no Prometheus (`/alerts`) e no Grafana; **não há canal externo de notificação**.

- **Validação:** `scripts/check-alert-rules.sh` roda `promtool check rules` e `promtool test rules` (`alerts-test.yml`) no CI. O smoke de observabilidade confirma que todas as regras estão carregadas e nenhuma falha ao ser avaliada.
- **Na stack real:** o disparo e a recuperação foram observados com o Kafka parado e com um registro numa DLT.
- **Referência:** a lista completa (finalidade, expressão, valor inicial, o que exige calibração), os SLIs e os SLOs estão em [slos.md](slos.md). A revisão final substituiu as 14 regras da versão anterior, que tinham os defeitos F1 a F3 e N1 a N3 ([final-review-pr2.md](../testing/evidence/final-review-pr2.md)).

## 9. Como investigar um pedido (passo a passo)

Cenário: um cliente diz que o pedido `X` não foi confirmado.

1. **Estado atual** — `GET /api/v1/orders/X`. `PENDING` ou `CANCELLATION_PENDING` = a saga ainda não terminou.
2. **O trace** — Jaeger → *Search* → service `orders-service`, *Tags* `saga.order.id=X`. O trace mostra cada salto:
   HTTP → `order.create` → `outbox publish` → Kafka → `stock.reserve` (Inventory) → `payment.request` →
   `payment attempt` → `payment provider authorize` → `order.confirm`/`stock.confirm`. O último span existente indica
   **onde a saga parou**; a duração de cada span indica **quanto tempo cada serviço levou**; um span com erro (vermelho)
   mostra a exceção.
3. **Os logs daquele trace** — no Jaeger (ou Grafana), botão *Logs for this span* → Loki filtrado por `trace_id`; ou
   `{service_name=~".+-service"} | orderId="X"`. Os logs mostram o evento (`eventId`, `eventType`), a decisão
   (`APPLIED`, `NO_OP`, `ANOMALY`) e, se houve, o envio à DLT com `errorCategory`.
4. **O contexto operacional** — Grafana → *Kafka & Messaging*: há lag numa assinatura? registros retidos em DLT?
   outbox acumulando (Kafka fora)? *Payments & Reliability*: há `UNKNOWN` ou revisão manual?
5. **A ação** — se o registro está numa DLT: `scripts/ops-cli.sh list <dlt>` e o procedimento de replay auditado
   ([dlt-runbook](dlt-runbook.md)); o replay continua o trace original e aparece em `saga_replays_received_total`.

O que **não** muda com a observabilidade: o retry soma ~91 s de espera até a DLT (o tempo efetivo é maior), o retorno
de um banco não reprocessa sozinho uma mensagem estacionada, e o replay continua manual, auditado e idempotente
(ADR-017). Os dashboards mostram esses estados; não os alteram.

## 10. Falhas da própria telemetria

| Falha | Efeito no negócio | Efeito na telemetria |
|---|---|---|
| Collector/Jaeger/Loki fora | nenhum (E2E `theSagaCompletesNormallyWhileTheTraceBackendIsDown`) | spans/logs descartados após a fila (2048) encher; `TelemetryPipelineDown` |
| Prometheus fora | nenhum | lacuna nos gráficos |
| Grafana fora | nenhum | sem visualização |
| `traceparent` inválido gravado/recebido | nenhum | novo trace a partir daquele ponto |
| Broker fora no primeiro envio | o relay espera ≤ 3 s pelo *cluster id* (atributo de span) antes de seguir com o retry normal | — |

O último item foi um defeito encontrado nesta fase: com a observação do `KafkaTemplate` ligada, a consulta do
*cluster id* usava um `AdminClient` com timeouts padrão (~30 s) e bloqueava o relay durante a queda do broker. A
configuração `spring.kafka.admin.*` dos serviços limita essa consulta a 3 s (detalhes em phase-6.md).

## 11. Segurança

- Actuator: somente `health`, `info`, `prometheus` (teste `prometheusIsExposedNextToHealthAndInfoAndNothingElse`), numa
  **porta de gerenciamento** separada (Orders 9081, Inventory 9082, Payments 9083). A porta da API responde 404 em
  `/actuator/**` e escuta só em `127.0.0.1`. O Prometheus coleta pela porta de gerenciamento, que no Linux escuta no
  *gateway* da bridge do Docker (`scripts/start-services.sh`). Sem autenticação no ambiente local (ADR-015).
- Grafana: login obrigatório, sem cadastro, sem acesso anônimo; senha gerada pelo `init-env.sh`, nunca versionada.
- Todas as portas em `127.0.0.1`; imagens fixadas; sem serviços pagos; telemetria de uso do Grafana/Loki desligada.
- Sem segredos em spans, métricas ou logs; o simulador de pagamentos não recebe dados de cartão.

## 12. Limitações conhecidas

- Jaeger com armazenamento em memória, limitado aos 2.000 traces mais recentes (`observability/jaeger.yaml`; sem o
  limite, o contêiner de 384 MiB foi morto por falta de memória no benchmark). Produção exige backend persistente.
- Sem *tail sampling* e sem canal de notificação de alertas.
- Os limiares *DEMO* não são SLOs.
- A métrica `saga_consumer_lag` é atualizada a cada 15 s e conta também o registro em processamento.
- `saga_consumer_lag` é medida pelo próprio serviço consumidor. Com o serviço fora do ar não há *scrape*: a série
  desaparece em vez de crescer, e quem avisa é `SagaServiceDown` (`up == 0`). O acúmulo fica visível quando o serviço
  volta. Os *gauges* do outbox e da reconciliação têm o mesmo limite: se a atualização falha, o último valor permanece
  e a série volta a 0 num reinício; os alertas baseados neles usam `keep_firing_for` para não piscar.
- Valores de latência medidos localmente não são capacidade de produção ([performance-baseline.md](../testing/evidence/performance-baseline.md)).
