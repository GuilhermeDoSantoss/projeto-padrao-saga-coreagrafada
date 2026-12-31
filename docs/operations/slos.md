# SLIs, SLOs e alertas

> As regras estão em [`alerts.yml`](../../infrastructure/docker/observability/prometheus/alerts.yml), e os testes delas em [`alerts-test.yml`](../../infrastructure/docker/observability/prometheus/alerts-test.yml). Os dois são validados por `scripts/check-alert-rules.sh` no CI. As medições que embasam os valores estão em [performance-baseline.md](../testing/evidence/performance-baseline.md).

## 1. Vocabulário usado aqui

| Termo | Significado neste projeto | Exemplo |
|---|---|---|
| **Métrica** | Dado observado e exportado pelos serviços | `saga_duration_seconds_bucket` |
| **SLI** | Razão com fórmula, fonte e população definidas, gravada como *recording rule* | parcela das sagas `CONFIRMED` concluídas em até 5 s |
| **SLO** | Objetivo para um SLI, com janela e orçamento de erro | 99% das sagas `CONFIRMED` em até 5 s, em 30 dias |
| **Alerta** | Condição que exige uma pessoa agora | queima rápida do orçamento; um evento `PARKED` |

**Os SLOs abaixo são candidatos.** Foram calibrados num benchmark de uma única máquina, sem tráfego real. Valem como objetivos iniciais e precisam ser recalibrados com tráfego de produção. Um limiar arbitrário não é um SLO validado; por isso, os limiares operacionais estão marcados como **DEMO** na tabela da seção 4.

## 2. SLIs

| SLI | Fórmula (janela `w`) | Fonte | População | *Recording rules* |
|---|---|---|---|---|
| Latência da saga | `rate(saga_duration_seconds_bucket{outcome="CONFIRMED", le="5.0"}[w]) / rate(saga_duration_seconds_count{outcome="CONFIRMED"}[w])` | Orders, do pedido gravado até `CONFIRMED` | Sagas confirmadas. Os cancelamentos têm duração própria e não entram | `saga:saga_confirmed_within_5s:ratio_rate{5m,30m,1h,6h}` |
| Disponibilidade da API de pedidos | `1 − rate(5xx) / rate(total)` de `POST /api/v1/orders` | `http_server_requests_seconds_count` do Orders | Toda criação de pedido. `4xx` é erro do cliente e conta como servido | `saga:orders_api_available:ratio_rate{5m,1h}` |
| Latência da API de pedidos | `rate(bucket{le="0.5"}) / rate(count)` de `POST /api/v1/orders` | `http_server_requests_seconds_bucket` do Orders | Toda criação de pedido | `saga:orders_api_within_500ms:ratio_rate{5m,1h}` |

Os *buckets* `le="5.0"` e `le="0.5"` existem porque foram declarados em `management.metrics.distribution.slo` (`application.yml`). O histograma de `saga.duration` vai até 30 min (`maximum-expected-value`). Antes da revisão final, o teto era de 30 s: qualquer quantil acima disso era cortado (achado N1).

## 3. SLOs candidatos e alertas de *burn rate*

| SLO candidato | Orçamento (30 dias) | Medido no benchmark | Alertas |
|---|---|---|---|
| 99% das sagas `CONFIRMED` em até 5 s | 1% | p99 de 2,35 s a 2,44 s com carga de 5 a 20 pedidos/s; com o Kafka congelado por 30 s, o p95 foi de 28,9 s (é o caso que o orçamento deve absorver) | `SagaLatencyBudgetFastBurn` (14,4× em 1 h e em 5 min, crítico) e `SagaLatencyBudgetSlowBurn` (6× em 6 h e em 30 min, aviso) |
| 99,9% de `POST /api/v1/orders` sem 5xx | 0,1% | Nenhuma resposta diferente de 201 em 8.404 pedidos (bateria final e variantes), inclusive com o Kafka congelado | `OrdersApiAvailabilityFastBurn` |
| 99% de `POST /api/v1/orders` em até 500 ms | 1% | p99 no servidor entre 15 ms e 36 ms | `OrdersApiLatencyFastBurn` |

Regras de construção:

- **Multi-janela** (Google SRE Workbook): uma janela longa evita disparos por picos curtos, e uma curta faz o alerta resolver logo que o problema passa. Com 14,4×, uma hora consome 2% do orçamento mensal.
- **SLIs e alertas no mesmo grupo de regras.** Regras de um grupo são avaliadas em ordem, e grupos diferentes não têm ordem garantida. Em grupos separados, o alerta lia o SLI do ciclo atual ou do anterior; o `alerts-test.yml` mostrou isso ao dar dois resultados diferentes para a mesma entrada.
- **Sem dados não é erro.** Sem nenhum 5xx, a série de erros não existe; o `or vector(0)` mantém o SLI de disponibilidade em 100% em vez de deixá-lo vazio (testado).

## 4. Alertas operacionais

| Alerta | Finalidade | Métrica e expressão | Valor inicial | Calibração |
|---|---|---|---|---|
| `SagaServiceDown` | Serviço sem *scrape* | `up == 0` por 1 min | — | Estrutural |
| `TelemetryPipelineDown` | Collector, Loki ou Jaeger fora | `up == 0` por 2 min | — | Estrutural |
| `OutboxEventsWaiting` / `…Long` | Evento esperando o broker | **idade** do mais antigo (`saga_outbox_oldest_pending_age_seconds`), não contagem | 120 s (aviso) e 900 s (crítico) | DEMO: no benchmark, o p95 do atraso foi 0,5 s a 0,6 s com o broker saudável e 22 s durante um congelamento de 30 s |
| `OutboxPublishRetrying` | Publicações retentadas | `rate(saga_outbox_publications_total{outcome=~"RETRY_SCHEDULED\|LEASE_LOST"}) > 0` por 5 min | — | Estrutural |
| `OutboxEventParked` | Evento que exige pessoa | `saga_outbox_events{status="PARKED"} > 0`, `keep_firing_for: 10m` | > 0 | Regra de negócio |
| `DeadLetterNewArrivals` | Registro **novo** numa DLT | `increase(saga_dlt_published_total[15m]) > 0`, ou série nascida na janela com o serviço já observado | > 0 | Regra de negócio (ADR-017) |
| `DeadLetterRecordsRetained` | Nível retido (informação) | `saga_dlt_records > 0`, severidade `info` | > 0 | Não é alarme: um replay não remove o registro da DLT |
| `ConsumerLagHigh` | Consumidor atrasado | `saga_consumer_lag > 100` por 5 min | 100 | DEMO: em regime, o *lag* máximo medido foi 22 com 20 pedidos/s; durante o congelamento de 30 s do Kafka, 83 |
| `PaymentsUnknown` | `UNKNOWN` presente há 10 min | `saga_payments_unknown > 0` por 10 min | > 0 | Regra de negócio (ADR-009) |
| `PaymentsManualReview` | Revisão manual pendente | `saga_payments_manual_review > 0` | > 0 | Regra de negócio |
| `PaymentsOverdue` | Worker atrasado | `saga_payments_overdue > 0` por 3 min | > 0 | — |
| `PaymentsExpiredLeases` | Worker morto com pagamento em `PROCESSING` | `saga_payments_expired_leases > 0` por 2 min | > 0 | — |
| `PaymentProviderMismatch` | Decisão final não confirmada pelo provedor | `saga_payments_provider_mismatches > 0` | > 0 | Defeito: exige pessoa |
| `PaymentProviderUnclassifiedFailure` | Falha do provedor que não é decisão nem *timeout* | série `payment_provider_seconds_count{outcome="FAILED"}` nova ou crescendo | > 0 | Regra de negócio |
| `PaymentProviderAmountMismatch` | O provedor registrou **outro valor** para o pagamento | `increase(saga_payments_provider_amount_mismatches_total[15m]) > 0`, crítico | > 0 | Regra de negócio: exige pessoa. A consulta em si dá certo, então o alerta acima não a enxerga |
| `StockInvariantViolated` | INV-13 quebrada | `saga_inventory_invariant_violations > 0` | > 0 | Defeito |
| `StockReservationsAged` | Reserva antiga (normalmente um pagamento `UNKNOWN`) | `saga_inventory_reservations_aged > 0` por 5 min | > 0 | D14: nada é liberado por tempo |
| `OrdersStalled` | Pedido `PENDING` parado | `saga_orders_stalled{status="PENDING"} > 0` por 2 min | > 0 | — |
| `CompensationStalled` | Compensação que não acontece | `saga_orders_stalled{status="CANCELLATION_PENDING"} > 0` por 2 min, crítico | > 0 | — |
| `ReconciliationFailing` | Reconciliação com erro | série `saga_reconciliation_seconds_count{outcome="FAILED"}` nova ou crescendo, por `task` | > 0 | — |
| `ReconciliationNotRunning` | Reconciliação parada com o serviço no ar | nenhuma execução `COMPLETED` em 5 min | — | — |
| `SagaAnomalies` | Evento que contradiz o estado | `saga_anomalies_total` novo ou crescendo | > 0 | — |
| `HttpServerErrors` | 5xx em qualquer API | > 5% em 5 min **e** > 0,1 req/s | 5% | DEMO; a guarda de tráfego evita disparar com 1 erro em 2 requisições |
| `SagaStepSlow` | Passo local lento | p95 > 2 s com ≥ 20 execuções em 5 min, sem `DUPLICATE` | 2 s | DEMO: o p95 medido dos passos ficou abaixo de 20 ms |
| `DatabasePoolSaturated` | Threads esperando conexão | `hikaricp_connections_pending > 0` por 5 min | > 0 | No benchmark, no máximo 1 *thread* esperando numa única amostra, com 20 pedidos/s |

### 4.1 Semânticas que as regras respeitam

- **Contadores criados no primeiro uso** (DLT, anomalias, falhas de reconciliação e do provedor) nascem com valor 1. O `increase()` sozinho perde o primeiro evento. As regras também disparam para uma série que não existia uma janela atrás, mas só se o serviço já era observado naquele momento (`and on (service) up offset <janela>`).
  - Sem essa guarda, todo contador antigo parecia novo por uma janela depois de um restart do próprio Prometheus. O `alerts-test.yml` encontrou o problema.
  - *Trade-off:* um contador que nasce na primeira janela depois de um restart do Prometheus não é reportado como novo.
- **Nível retido não é chegada.** `saga_dlt_records` nunca diminui depois de um replay; é informação, não alarme (achado F1).
- **Gauges de fotografia** são atualizados a cada 30 s a 60 s e voltam a 0 num restart do serviço. Os alertas de negócio usam `keep_firing_for` para não resolver e disparar de novo.
- **A idade do outbox é a medida na fotografia.** Até a revisão final, ela era recalculada no *scrape* e crescia até 30 s mesmo depois de o evento ser publicado (defeito corrigido; ver performance-baseline.md).
- **Com o serviço fora do ar**, os *gauges* dele somem em vez de crescer. Quem avisa é `SagaServiceDown`.
- **Rótulos reservados.** O temporizador de reconciliação usa a *tag* `task`. Com o nome `job`, o Prometheus a renomeava para `exported_job`, e as regras e os dashboards agrupavam pelo *job* de coleta.

## 5. Validação

| Verificação | Como | Resultado |
|---|---|---|
| Sintaxe, PromQL e *templates* | `promtool check rules alerts.yml` | 38 regras (alertas e *recording rules*) |
| Semântica | `promtool test rules alerts-test.yml`: sem dados, estado normal, disparo, recuperação, falsos positivos (contagem sob carga, nível retido de DLT, restart do Prometheus, tráfego baixo, ausência de 5xx) | Aprovado |
| Regras carregadas e avaliáveis contra as métricas reais | `observability-smoke.sh`: todas as regras do arquivo carregadas e nenhuma com `health = err` | Aprovado |
| Disparo e recuperação na stack real: outbox | Kafka congelado por 4,5 min com um pedido a cada 5 s (`scripts/benchmark/alerts-live-outbox.sh`, log em [`alerts-live-outbox.txt`](../testing/evidence/benchmark/alerts-live-outbox.txt)) | `OutboxEventsWaiting` pendente às 12:44:18 (idade 125 s) e **disparado** às 12:45:18; Kafka de volta às 12:46:24; idade 0 às 12:47:39 e alerta **resolvido** às 12:47:54. No mesmo episódio dispararam e resolveram sozinhos `OrdersStalled`, `OutboxPublishRetrying` e `SagaLatencyBudgetFastBurn` (as 54 sagas retidas terminaram juntas e queimaram orçamento). Às 12:54:36, nenhum alerta ativo |
| Disparo na stack real: DLT | Uma mensagem malformada publicada em `orders.created` (12:57:44) | O Inventory a enviou para `orders.created.inventory-service.dlt` como `CONTRACT`; o contador nasceu em 1, e `DeadLetterNewArrivals` **disparou** às 12:58:17. `DeadLetterRecordsRetained` apareceu como `info`. A recuperação (15 min de janela mais 30 de `keep_firing_for`) é coberta pelo `alerts-test.yml` |

## 6. O que exige calibração com tráfego real

- Os valores marcados como DEMO na seção 4: idade do outbox, *lag*, erros HTTP e passo lento.
- Os alvos dos SLOs, hoje medidos com 5 a 20 pedidos/s numa máquina de 4 CPUs.
- A janela de 30 dias dos orçamentos, que só faz sentido com tráfego contínuo. Na demonstração local, os alertas de *burn rate* mostram o mecanismo, não um compromisso de serviço.
