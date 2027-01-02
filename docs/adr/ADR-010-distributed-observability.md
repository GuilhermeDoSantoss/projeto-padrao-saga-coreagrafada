# ADR-010 — Observabilidade distribuída

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
Na coreografia, o fluxo fica espalhado entre os serviços. Sem tracing e correlação, depurar um pedido parado é inviável. A referência não tem backend de métricas.

## Problema
Como tornar o caminho de cada pedido rastreável e medir a saúde da saga com custo compatível com 4 GB?

## Decisão
1. **Tracing:** Micrometer Observation com `micrometer-tracing-bridge-otel` e exportação OTLP. Spring Kafka com observação habilitada. Spans manuais na outbox, nas transições, na compensação, no provedor e na reconciliação.
2. **Contexto através da outbox:** `traceparent` gravado no fato; o span `outbox.publish` é **filho** desse contexto, o que dá um trace por pedido. Span links ficam como alternativa para lotes.
3. **Logs:** JSON estruturado nativo do Spring Boot com MDC (`traceId`, `spanId`, `correlationId`, `orderId`, `eventId`, `eventType`, `errorCode`), exportação OTLP via Collector para o Loki. Labels do Loki limitados a `service_name`, `level` e `env`.
4. **Métricas:** Micrometer com Prometheus (scrape), D8. Métricas de negócio e confiabilidade de baixa cardinalidade (blueprint §2.4 e §18).
5. **Pipeline:** OTel Collector, com processamento central e espaço para filtrar atributos sensíveis, encaminhando para Jaeger v2 e Loki 3. Grafana com datasources Jaeger, Loki e Prometheus, e *derived fields* de log para trace.
6. **Tudo no perfil `observability`**, opcional.
7. **Evidência obrigatória:** dados de um pedido real visíveis nas três ferramentas.

## Alternativas consideradas
- **OpenTelemetry Java Agent:** instrumentação automática ampla, mas com custo de memória e de *startup* relevante num Celeron, e pouco controle sobre o contexto da outbox, que é manual de qualquer forma.
- **Sem Collector** (serviços enviando direto para Jaeger e Loki): economiza cerca de 100 MB (estimativa), mas acopla os serviços aos backends e perde o ponto central de filtro.
- **Sem Prometheus:** sem dashboards de saga e de lag, não atende à seção de métricas do prompt.
- **Kafka exporter dedicado para lag:** é mais um container. As métricas do cliente bastam.

## Consequências
- (+) Trace por pedido, correlação de logs e métricas de produto e de confiabilidade.
- (−) Cinco containers a mais no perfil de observabilidade (memória, R-12).
- (−) Instrumentação manual na outbox para manter.

## Trade-offs
Escolhemos instrumentação nativa e controle fino, abrindo mão da cobertura automática do agent.

## Riscos
- Compatibilidade do Micrometer e do OTel com o Spring Boot 4.2, a validar na Fase 1 e na Fase 6.
- Cardinalidade acidental em labels, mitigada por revisão e testes de registro de métricas.

## Reavaliar quando
Se a instrumentação manual ficar extensa demais, considerar o Java Agent num ambiente com mais RAM.

## Implementação (Fase 6, 2026-12-15)

A decisão foi implementada sem mudança de arquitetura. Pontos que refinam o texto acima, com o motivo:

| Item | Como ficou | Motivo |
|---|---|---|
| Dependências | `spring-boot-starter-opentelemetry` 4.2.0 (bridge Micrometer→OTel 1.8.0, SDK/OTLP 1.68.0) **sem** `micrometer-registry-otlp`; `micrometer-registry-prometheus`; `opentelemetry-logback-appender-1.0` 2.34.0-alpha | métricas por *scrape* (D8); a linha 2.34 do appender é a que usa a API OTel 1.68.0 gerenciada pelo Boot (o sufixo *alpha* refere-se à API de instrumentação) |
| Contexto na outbox | `OutboxWriter` grava o contexto do span ativo; o relay abre `outbox publish` como filho dele e envia dentro do span; o Spring Kafka substitui o header pelo do span de envio | um trace por pedido, inclusive após restart; exatamente um `traceparent` por registro |
| Worker de pagamentos | coluna `payments.traceparent` (migration 0007) + porta de aplicação `PaymentTracing` (sem tipos de telemetria) | o worker retoma o pagamento em outra thread/instância; o contexto precisa estar no fato, não na thread |
| Spans de negócio | observação `saga.step` (span + timer) nos adapters; `saga.reconciliation`; `payment.provider` | domínio sem OTel; timers com histograma para p50/p95 |
| Spans evitados | `@Scheduled` (`tasks.scheduled.execution`) desligado; requisições ao actuator filtradas | um poll ou um scrape não é informação sobre a saga |
| Logs | console JSON (`logstash`) sempre; exportação OTLP só no perfil `observability`; MDC por registro Kafka via `RecordInterceptor` | logs consultáveis mesmo sem Loki; nada inventado; MDC limpo por registro |
| Labels do Loki | atributos de recurso promovidos pelo Loki (`service_name`, `deployment_environment`...); trace/span ids e MDC como *structured metadata* | ingestão OTLP nativa do Loki 3; identificadores fora do índice |
| Lag | gauge `saga.consumer.lag` via Admin (offset final − commitado) em vez das métricas do cliente | a métrica do cliente desaparece quando o consumer para, que é justamente quando o lag importa; sem container extra |
| Sampling | padrão `parent-based` 10%; perfil `observability` e E2E 100% | custo previsível; evidência determinística |
| `KafkaAdmin` | `operation-timeout` 3 s e `request/default.api.timeout` 3 s | defeito encontrado: a consulta do *cluster id* da observação do producer bloqueava o relay ~30 s com o broker fora |
| Exposição | actuator HTTP: `health`, `info`, `prometheus` | mínimo necessário (ADR-015); em produção, porta de gerência ou rede interna |

Versões das imagens do perfil `observability`: Collector contrib 0.167.0, **Jaeger 2.20.0**, Loki 3.7.11, Prometheus
v3.17.0, Grafana 13.4.1. Jaeger fica na 2.20.0 de propósito: a 2.21.0 removeu a API HTTP de consulta v1
(`/api/services`, `/api/traces`), que é a usada pelo datasource Jaeger do Grafana 13.4 (verificado: health 404 com a
2.23.0, 200 com a 2.20.0). Conferido de novo em 2027-01-02 com o Grafana 13.4.1: o *toggle* `jaegerEnableGrpcEndpoint`
recupera a saúde, mas a busca de traces continua em 404; além disso, a 2.21 trocou `enable_mcp` por `mcp`, e o Jaeger
2.23.0 não inicia com a configuração atual ([final-audit.md §8.3](../testing/evidence/final-audit.md)). Os testes e o smoke usam a API v3 (`/api/v3/traces/{id}`), presente nas duas. Reavaliar
quando o datasource do Grafana passar a usar a API v3. Operação: [docs/operations/observability.md](../operations/observability.md); evidências:
[docs/testing/evidence/phase-6.md](../testing/evidence/phase-6.md).

## Nota da revisão final, PR 2 (2026-12-15)

Sem mudança de arquitetura; correções e o que a decisão deixava para depois.

- **Porta de gerenciamento (PEND-F6-03):** a linha "Exposição" da tabela acima ("em produção, porta de gerência") foi implementada. O Actuator usa 9081 a 9083, e a API escuta em loopback (ADR-015).
- **SLIs, SLOs candidatos e alertas (PEND-F6-04, PEND-F7-01):** *recording rules* e *burn rate* multi-janela, com testes `promtool` no CI. A lista está em [slos.md](../operations/slos.md).
- **Histogramas:** `saga.duration`, `saga.outbox.publish.delay` e `saga.step` ganharam teto (`maximum-expected-value`) e *buckets* de SLO. Antes, todo quantil acima de 30 s era cortado (N1).
- **Rótulo reservado:** a *tag* da reconciliação passou de `job` para `task`. O Prometheus renomeava `job` para `exported_job`.
- **Idade do outbox:** medida na fotografia do backlog, não no *scrape*. Antes, crescia até 30 s depois da publicação.
- **Jaeger:** o armazenamento em memória ficou limitado a 2.000 traces (`observability/jaeger.yaml`, a configuração *all-in-one* da 2.20.0 com só essa mudança), com `GOMEMLIMIT`. Sem o limite, o contêiner foi morto por falta de memória durante o benchmark e perdeu todos os traces.
- **Custo da amostragem:** a medição de 100% contra 10% ficou abaixo do ruído do ambiente ([performance-baseline.md](../testing/evidence/performance-baseline.md) §4). O padrão de produção continua 10%.

## Referências
fidelissauro.dev/observabilidade (três pilares, RED, USE, Golden Signals, percentis e custo de indexação); fidelissauro.dev/performance-capacidade-escalabilidade (percentis e saturação).
