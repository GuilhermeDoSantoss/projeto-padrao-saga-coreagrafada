# Infraestrutura Docker

Infraestrutura local do Saga Commerce ([ADR-011](../../docs/adr/ADR-011-docker-for-limited-hardware.md)). Use os scripts em `scripts/`, que leem o `.env` da raiz do repositório.

## Perfis

| Perfil | Containers | Uso |
|---|---|---|
| `core` | `kafka` (`apache/kafka:4.3.2`, KRaft), `mysql` (`mysql:8.4.13`, `orders_db` e `payments_db`), `postgres` (`postgres:18.7`, `inventory_db`) | Sempre que algum serviço for executado |
| `tools` | `kafka-ui` (`kafbat/kafka-ui:v1.5.1`, em `127.0.0.1:8090`) | Depuração pontual |
| `observability` | `otel-collector` (`otel/opentelemetry-collector-contrib:0.167.0`, OTLP em `127.0.0.1:4317/4318`), `jaeger` (`jaegertracing/jaeger:2.20.0`, UI em `:16686`), `loki` (`grafana/loki:3.7.11`, `:3100`), `prometheus` (`prom/prometheus:v3.17.0`, `:9090`), `grafana` (`grafana/grafana:13.4.0`, `:3000`) | Traces, logs, métricas e dashboards (Fase 6). Suba junto com `core` e rode os serviços com `SPRING_PROFILES_ACTIVE=demo,observability`. Configuração em `observability/`; guia em [observability.md](../../docs/operations/observability.md) |

Os serviços continuam rodando no host (`scripts/start-services.sh`); o Prometheus os alcança por `host.docker.internal`. Collector e Loki usam imagens *distroless* (sem shell para health check do Docker): a prontidão deles é verificada por HTTP no `scripts/observability-smoke.sh` e a disponibilidade pelo alerta `TelemetryPipelineDown`.

## Princípios

- **Tags fixadas.** Nunca usar `latest`. O script `scripts/check-image-versions.sh` garante que Compose e Testcontainers usam as mesmas tags.
- **Portas só em `127.0.0.1`.**
- **Senhas vêm do `.env`**, que é gerado por `scripts/init-env.sh` e ignorado pelo git. Nada de senha no Compose.
- **Limites de memória** em todos os containers.
- **Auto-criação de tópicos desligada.** Cada serviço declara os próprios tópicos (decisão D9).
- **Broker único com RF 1**, o que **não** oferece alta disponibilidade.

## Scripts de inicialização dos bancos

| Script | Efeito |
|---|---|
| [`mysql/init/01-create-service-databases.sh`](mysql/init/01-create-service-databases.sh) | Cria `orders_db` e `payments_db` com usuários isolados, cada um com privilégio só no próprio banco (decisão D3) |
| [`postgres/init/01-create-inventory-database.sh`](postgres/init/01-create-inventory-database.sh) | Cria `inventory_db` com um papel sem superusuário como dono e retira `CONNECT` de `PUBLIC` |

Os dois scripts rodam apenas com o diretório de dados vazio e rejeitam senhas com caracteres fora de `[A-Za-z0-9_-]`. O schema das tabelas é criado pelo Liquibase de cada serviço, nunca por estes scripts.

## Comandos

```bash
scripts/infra-up.sh core
```

```bash
scripts/infra-down.sh
```

Para apagar também os volumes (Kafka, MySQL e PostgreSQL):

```bash
scripts/infra-down.sh --volumes
```

Guia completo e troubleshooting: [runbook da Fase 1](../../docs/operations/phase-1-runbook.md).
