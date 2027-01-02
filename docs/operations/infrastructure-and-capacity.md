# Infraestrutura e Capacidade — Saga Commerce

> Status: **Aceito (Fase 0, aprovado em 2026-12-14)**; perfis, CI e scripts conferidos com o repositório em 2026-12-31. As medições estão nas seções 3.1 e 3.2. **Os números da seção 3.3 são as estimativas originais**, feitas antes de existir código, e ficam só como registro.

## 1. Restrições do ambiente

- Ubuntu Linux, cerca de 4 GB de RAM, Intel Celeron N4000 (2 núcleos, Gemini Lake), SSD.
- **Sem AVX/AVX2.** A CPU tem SSE4.2.
- Componentes que exigiriam AVX e foram evitados: nenhum do stack planejado é conhecido por exigir AVX. Kafka, MySQL, PostgreSQL, Prometheus, Loki, Grafana, Jaeger e o Collector são JVM ou Go genéricos. **Risco R-15:** imagens nativas GraalVM, como `apache/kafka-native`, podem ser compiladas por padrão para `x86-64-v3` (AVX2). Essa é uma hipótese, a confirmar executando a imagem na Fase 1. Decisão: usar a imagem JVM `apache/kafka` e não gerar *native images* dos serviços.

## 2. Perfis do Docker Compose

| Perfil | Containers | Quando usar |
|---|---|---|
| `core` | `kafka` (KRaft, combined mode), `mysql` (`orders_db` + `payments_db`, D3), `postgres` (`inventory_db`) | Sempre que um serviço precisar rodar |
| `observability` | `otel-collector`, `jaeger`, `loki`, `prometheus`, `grafana` | Traces, logs, métricas, dashboards e alertas |
| `tools` | `kafka-ui` | Depuração pontual |

Os três serviços **não** são containers: rodam no host, pelos jars (`scripts/start-services.sh`). Os testes E2E também usam os jars, com bancos e Kafka do Testcontainers. Todos os containers têm versão fixada, limite de memória e portas em `127.0.0.1`. `scripts/infra-up.sh <perfis>` e `scripts/infra-down.sh` são *wrappers* simples sobre `docker compose --profile`.

## 3. Memória

### 3.1. Medição real da Fase 1 (2026-12-14, nuvem, em repouso)

| Componente | Medido | Estimado na Fase 0 |
|---|---|---|
| Kafka | 300 MiB | 450–650 MB |
| MySQL (2 DBs) | 198 MiB | 200–300 MB |
| PostgreSQL | 42 MiB | 60–120 MB |
| Cada serviço (RSS, `-Xmx256m`) | ~292 MiB | 250–350 MB |
| **`core` + 3 serviços** | **~1,4 GiB** | 1,45–2,15 GB |

Detalhes em [phase-1.md](../testing/evidence/phase-1.md).

### 3.2. Medição de 2026-12-31 (nuvem, 4 vCPUs)

| Componente | Mínimo: `core` + 3 serviços, em repouso | Completo: com `observability`, depois de uso |
|---|---|---|
| Kafka · MySQL · PostgreSQL | 362 · 200 · 40 MiB | 434 · 195 · 23 MiB |
| Orders · Inventory · Payments (RSS) | 376 · 303 · 311 MiB | 411 · 335 · 345 MiB |
| Grafana · Prometheus · Loki · Collector · Jaeger | — | 373 · 72 · 65 · 48 · 20 MiB |
| **Total** | **~1,6 GiB** | **~2,3 GiB** |

Fora da conta: sistema operacional, Docker, IDE, navegador e o próprio build (`./mvnw clean verify` sobe outros bancos e JVMs).

### 3.3. Estimativas originais da Fase 0

| Componente | Configuração proposta | RSS estimado |
|---|---|---|
| Kafka (`apache/kafka:4.3.2`, KRaft, JVM) | `KAFKA_HEAP_OPTS=-Xms256m -Xmx384m` | 450–650 MB |
| MySQL (`mysql:8.4.13`, 1 instância, 2 DBs) | `performance_schema=OFF`, `innodb_buffer_pool_size=64M`, `max_connections=40` | 200–300 MB |
| PostgreSQL (`postgres:18.7`) | `shared_buffers=32MB`, `max_connections=30` | 60–120 MB |
| **Subtotal `core`** | | **~0,7–1,1 GB** |
| Cada serviço Spring Boot | `-Xmx192m -XX:+UseSerialGC -Xss512k`, Hikari com 5 conexões | 250–350 MB |
| 3 serviços | | 0,75–1,05 GB |
| OTel Collector | | 60–120 MB |
| Jaeger v2 (in-memory, limite de traces) | | 80–150 MB |
| Loki 3 (single binary, retenção curta) | | 100–200 MB |
| Prometheus (retenção de 2 dias) | | 100–200 MB |
| Grafana | | 80–150 MB |
| **Subtotal `observability`** | | **~0,4–0,8 GB** |
| SO + Docker + shell | | 0,6–0,9 GB |
| IDE (IntelliJ ou VS Code com Java) | | 0,8–2,0 GB |

**Leitura das estimativas:**
- `core` com 1 serviço e editor leve parece viável em 4 GB, mas fica no limite.
- `core` com os 3 serviços e sem IDE é possível, mas apertado.
- Stack completa (`core`, os três serviços e `observability`): estimativa de 2,5 a 3,7 GB **antes** da IDE. É **inviável** com IDE em 4 GB. Precisa de máquina com 8 GB ou mais, do CI ou de um ambiente remoto para gravar a demo.

**Mitigações locais:** habilitar zram no Ubuntu, fechar o navegador durante os testes de integração, rodar os serviços pelo jar (sem Maven residente) e desligar o perfil `observability` fora da Fase 6.

## 4. Tuning de JVM e Spring (proposta)

- `-XX:+UseSerialGC` (menor *footprint* em 2 núcleos); `-XX:TieredStopAtLevel=1` só em desenvolvimento, para *startup* mais rápido.
- `spring.main.lazy-initialization` **não** será usado: ele esconderia erros de configuração no *startup*.
- Threads virtuais: **desligadas por padrão** na v1. O ganho é limitado com a carga da demo, e no Java 21 existe risco de *pinning* em blocos `synchronized`. A correção desse risco veio com o JEP 491, em versões posteriores do Java. Fica como avaliação na migração para Java 25.
- Pool Hikari com 5 conexões por serviço. Concorrência de listener igual a 1 por padrão (3 em teste de concorrência).

## 5. Build e Maven

- Parent POM herdando `spring-boot-starter-parent` (BOM do Boot gerencia Kafka, Liquibase, Testcontainers, drivers). Versões de fora do BOM (springdoc, ArchUnit, validador de JSON Schema) ficam em `<properties>` e `dependencyManagement`.
- Módulos: `messaging-support` (D4), `orders-service`, `inventory-service`, `payments-service` e `e2e-tests` (Fase 4).
- Plugins: `maven-surefire` (unit), `maven-failsafe` (`*IT`), `spring-boot-maven-plugin` (jar executável), `maven-enforcer` (Java 21, convergência de dependências).
- Maven Wrapper versionado.
- **Não** usar `libs.versions.toml`, que é um mecanismo do Gradle.
- **Java 25 LTS:** evolução futura documentada (threads virtuais sem *pinning*, melhorias de GC). Não é obrigatório.

## 6. CI (GitHub Actions)

| Check (obrigatório em `main`) | Gatilho | Conteúdo |
|---|---|---|
| `Build, unit and architecture tests` | push / PR | Testes dos scripts, versões de imagens, regras de alerta (`promtool`) e `./mvnw -B -DskipITs verify` (unitários, ArchUnit, contratos, Spotless, SpotBugs) |
| `Integration tests (Testcontainers)` | push / PR | `./mvnw -B verify` com Docker: integração e E2E com MySQL, PostgreSQL e Kafka reais |
| `Secret scan (gitleaks)` | push / PR | Histórico completo |
| `Dependency review` | PR | Dependências novas com vulnerabilidade HIGH ou superior |

Falha é falha: nada de `continue-on-error` nem testes desabilitados para passar.

## 7. Scripts

| Script | Função |
|---|---|
| `scripts/init-env.sh` | Criar o `.env` com senhas aleatórias |
| `scripts/infra-up.sh`, `scripts/infra-down.sh` | Subir e derrubar os perfis do Compose |
| `scripts/start-services.sh`, `scripts/stop-services.sh` | Iniciar e parar os três serviços pelos jars |
| `scripts/smoke-test.sh`, `scripts/observability-smoke.sh` | Conferir a stack em execução |
| `scripts/demo-saga-flows.sh`, `scripts/demo-long-outage.sh` | Demonstrar os três desfechos; falha prolongada, DLT e replay |
| `scripts/ops-cli.sh` | Inventário, inspeção e replay auditado das DLTs ([runbook](dlt-runbook.md)) |
| `scripts/outbox-requeue.sh` | Reenfileirar um evento `PARKED` |
| `scripts/check-*.sh` | Segredos, versões de imagens, regras de alerta e vulnerabilidades de dependências |
| `scripts/check-dependency-vulnerabilities.sh` | Saída 0: nenhum aviso; 1: há vulnerabilidade conhecida; 2: a varredura não foi feita, e nada se sabe. Pede rede; não pede `mvn install` antes |
| `scripts/test-*.sh` | Testes dos próprios scripts (rodam no CI; os de execução local, também em bash 3.2) |
| `scripts/benchmark/` | Carga com k6 e disparo de alertas ao vivo |

## 8. Desempenho e capacidade (plano de avaliação)

- **Baseline primeiro** (Fase 4): latência HTTP p50/p95, duração da saga p50/p95, *lag* da outbox, *lag* de consumo e CPU e RAM por componente, com carga leve e sequencial.
- **Depois**, cenários específicos: rajada pelo mesmo produto (contenção de lock), Kafka lento e aumento de partições com duas instâncias.
- Comparação com produção: a máquina local não representa produção (broker único, disco compartilhado, sem rede real entre os nós). Os números serão publicados **com a descrição do ambiente** e sem extrapolação.
- **Escalabilidade horizontal ≠ disponibilidade:** os serviços escalam até o número de partições. A disponibilidade continua limitada pelo broker único e pelos bancos sem réplica.
- Mais referências usadas: Golden Signals, percentis e backpressure (fidelissauro.dev/performance-capacidade-escalabilidade).
