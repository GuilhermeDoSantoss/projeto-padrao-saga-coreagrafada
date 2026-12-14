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

## Referências
fidelissauro.dev/observabilidade (três pilares, RED, USE, Golden Signals, percentis e custo de indexação); fidelissauro.dev/performance-capacidade-escalabilidade (percentis e saturação).
