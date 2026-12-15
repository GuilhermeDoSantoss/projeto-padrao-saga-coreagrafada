# Fontes consultadas na Fase 0

## Repositório de referência

| Fonte | Status | Observação |
|---|---|---|
| `https://github.com/vsouzx/choreography-saga-pattern` (commit `447b5877`, 2026-07-06) | **Lido**: README e código principal | Escopo em [reference-analysis.md](architecture/reference-analysis.md). Sem arquivo LICENSE: nenhum código foi reutilizado. |

**Crédito:** o desenho funcional (três contextos, sete tópicos, três fluxos, outbox com polling, lock pessimista e propagação de `traceparent`) é inspirado nesse projeto. A implementação do Saga Commerce é própria.

## System Design Workbook — Matheus Fidelis

| Capítulo | Status da leitura | Usado em |
|---|---|---|
| [Saga Pattern](https://fidelissauro.dev/saga-pattern/) | Lido integralmente | ADR-001, 005, 008, 014 |
| [Mensageria, Eventos e Streaming](https://fidelissauro.dev/mensageria-eventos-streaming/) | Lido. Os ~11,5 mil caracteres finais (exemplo de fanout em Go) foram obtidos só como resumo. | ADR-004, 014 |
| [Observabilidade](https://fidelissauro.dev/observabilidade/) | Lido integralmente | ADR-010 |
| [Bancos de Dados](https://fidelissauro.dev/databases/) | Lido. Os ~12 mil caracteres finais (índices invertidos, arquitetura) foram obtidos só como resumo. | ADR-003 |
| [Performance, Capacidade e Escalabilidade](https://fidelissauro.dev/performance-capacidade-escalabilidade/) | Lido integralmente | ADR-010, 011; plano de capacidade |
| [Monólitos e Microsserviços](https://fidelissauro.dev/monolitos-microservicos/) | Lido integralmente | ADR-001, 003; risco R-17 |
| [CQRS](https://fidelissauro.dev/cqrs/) | Lido integralmente | ADR-005 (dual write); decisão de não adotar CQRS completo |
| [Event Sourcing](https://fidelissauro.dev/event-sourcing/) | Lido integralmente | Decisão de não adotar ES |
| [API Gateway](https://fidelissauro.dev/api-gateway/) | Lido integralmente | Decisão de não adotar gateway na v1 |

**Observações críticas sobre as fontes**, para que não sejam citadas de forma imprecisa:
- O capítulo de Bancos de Dados expande ACID como "Atomicidade, Consistência, **Integridade** e Durabilidade". O correto é **Isolamento**. Ele também associa consistência forte a "CA" no CAP, uma simplificação discutível. Usamos o capítulo apenas para modelos de dados e índices.
- O capítulo de Saga não usa os termos "transação pivô" ou "retriável". Esses termos vêm de *Microservices Patterns* (Chris Richardson), citado com base em conhecimento prévio, sem leitura nesta sessão.
- Nenhum dos capítulos trata em detalhe de garantias de entrega nomeadas, propagação de contexto de trace em mensageria ou idempotência de consumidor. Nesses temas, as decisões se apoiam em conhecimento técnico geral e na documentação das bibliotecas, a ser confirmada por testes.

## Por que CQRS completo, Event Sourcing e API Gateway ficam fora da v1

| Padrão | Quando o capítulo justifica | Situação no Saga Commerce | Decisão |
|---|---|---|---|
| CQRS | Leituras com muitos joins, formatos diferentes do modelo de escrita, consolidação entre serviços | As leituras são por PK ou listas simples, sem consolidação entre serviços | Só separamos casos de uso de comando e de consulta no código. **Sem** modelo de leitura separado. |
| Event Sourcing | Auditoria e reconstrução de estado como requisito; o autor diz que exige "um nível elevado de maturidade de engenharia" | O estado atual relacional é a fonte de verdade; o Kafka integra, não persiste estado | **Não adotar.** Kafka mais outbox não equivale a Event Sourcing. |
| API Gateway | Vários backends expostos, autenticação central, rate limiting, roteamento e versionamento | Dois serviços com API (Orders e Inventory), sem autenticação na v1 | **Não adotar.** Reavaliar junto com autenticação (ADR-015). |

## Versões verificadas (Maven Central, 2026-12-14)

| Artefato | Versão mais recente |
|---|---|
| `org.springframework.boot:spring-boot` | 4.2.0 (linhas anteriores: 4.1.3, 4.0.10) |
| `org.springframework.kafka:spring-kafka` | 4.2.0 |
| `org.apache.kafka:kafka-clients` | 4.4.0 |
| `org.testcontainers:testcontainers` | 2.0.5 |
| `org.liquibase:liquibase-core` | 5.0.5 (licença **FSL-1.1-ALv2** no POM); o BOM do Boot 4.2.0 gerencia 5.0.4 |
| `io.opentelemetry.instrumentation:opentelemetry-spring-boot-starter` | 2.34.0 |
| `org.springdoc:springdoc-openapi-starter-webmvc-ui` | 3.3.0 |
| `com.mysql:mysql-connector-j` | 26.10.0 |
| `org.postgresql:postgresql` | 42.7.15 |
| `org.awaitility:awaitility` | 4.4.0 |
| `com.tngtech.archunit:archunit-junit5` | 1.5.1 |
| `com.github.f4b6a3:uuid-creator` | 6.1.1 (abril de 2025) |

## Verificações adicionais após a aprovação (2026-12-14)

| Item | Resultado | Fonte |
|---|---|---|
| Versões gerenciadas pelo BOM do Boot 4.2.0 | Spring Kafka 4.2.0, kafka-clients 4.4.0, Liquibase 5.0.4, Testcontainers 2.0.5, JUnit Jupiter 6.1.3, Mockito 5.24.0, AssertJ 3.27.7, Awaitility 4.3.0, Jackson 3.1.8, Micrometer 1.18.0, Micrometer Tracing 1.8.0, OpenTelemetry 1.68.0, MySQL Connector/J 26.10.0, PostgreSQL JDBC 42.7.14 | `spring-boot-dependencies-4.2.0.pom` |
| springdoc 3.3.0 | Compilado contra Spring Boot 4.2.0 | `springdoc-openapi-3.3.0.pom` |
| Liquibase 5 | Licença FSL-1.1-ALv2 (texto lido); telemetria de uso ligada por padrão em releases | `LICENSE.txt` da tag v5.0.5; classe `AnalyticsArgs` |
| Imagens Docker | `apache/kafka:4.3.2`, `mysql:8.4.13`, `postgres:18.7`, `testcontainers/ryuk:0.13.0`: tags listadas no registry e imagens baixadas | `registry-1.docker.io` |

**Verificados na Fase 6 (2026-12-15, registry do Docker Hub e execução real):** `otel/opentelemetry-collector-contrib:0.167.0`, `jaegertracing/jaeger:2.20.0` (a 2.21.0 removeu a API de consulta v1 usada pelo Grafana 13.4; testado 2.14/2.17/2.20 = 200, 2.21/2.22/2.23 = 404), `grafana/loki:3.7.11`, `prom/prometheus:v3.17.0`, `grafana/grafana:13.4.0`; BOM do Spring Boot 4.2.0: Micrometer 1.18.0, Micrometer Tracing 1.8.0, OpenTelemetry 1.68.0; `opentelemetry-logback-appender-1.0` 2.34.0-alpha (Maven Central, depende da API 1.68.0). **Ainda não verificados:** tag do Kafka UI (perfil `tools`); remoção do suporte a Undertow no Boot 4 (irrelevante, porque usamos Tomcat); data exata de fim de suporte do MySQL 8.0 (irrelevante, porque usamos 8.4).
