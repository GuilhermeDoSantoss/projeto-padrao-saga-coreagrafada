# Infraestrutura e Capacidade — Saga Commerce

> Status: **Aceito (Fase 0, aprovado em 2026-12-14)**. **Todos os números de memória abaixo são estimativas** feitas a partir de experiência geral com esses componentes. Eles **não foram medidos** neste ambiente. A medição real da Fase 1 está na seção 3.1.

## 1. Restrições do ambiente

- Ubuntu Linux, cerca de 4 GB de RAM, Intel Celeron N4000 (2 núcleos, Gemini Lake), SSD.
- **Sem AVX/AVX2.** A CPU tem SSE4.2.
- Componentes que exigiriam AVX e foram evitados: nenhum do stack planejado é conhecido por exigir AVX. Kafka, MySQL, PostgreSQL, Prometheus, Loki, Grafana, Jaeger e o Collector são JVM ou Go genéricos. **Risco R-15:** imagens nativas GraalVM, como `apache/kafka-native`, podem ser compiladas por padrão para `x86-64-v3` (AVX2). Essa é uma hipótese, a confirmar executando a imagem na Fase 1. Decisão: usar a imagem JVM `apache/kafka` e não gerar *native images* dos serviços.

## 2. Perfis do Docker Compose

| Perfil | Containers | Quando usar |
|---|---|---|
| `core` | `kafka` (KRaft, combined mode), `mysql` (`orders_db` + `payments_db`, D3), `postgres` (`inventory_db`) | Sempre que um serviço precisar rodar |
| `observability` | `otel-collector`, `jaeger`, `loki`, `prometheus`, `grafana` | Fase 6 e demonstração |
| `tools` | `kafka-ui` | Depuração pontual |
| `apps` | os três serviços como containers | Demo completa e E2E (máquina com 8 GB ou mais, ou CI) |

Todos os containers terão versão fixada, `mem_limit`, *healthcheck* e portas em `127.0.0.1`. Os scripts `scripts/up.sh <perfis>` e `scripts/down.sh` serão simples wrappers sobre `docker compose --profile`.

## 3. Estimativa de memória (a validar)

### 3.1. Medição real da Fase 1 (2026-12-14, nuvem, em repouso)

| Componente | Medido | Estimado na Fase 0 |
|---|---|---|
| Kafka | 300 MiB | 450–650 MB |
| MySQL (2 DBs) | 198 MiB | 200–300 MB |
| PostgreSQL | 42 MiB | 60–120 MB |
| Cada serviço (RSS, `-Xmx256m`) | ~292 MiB | 250–350 MB |
| **`core` + 3 serviços** | **~1,4 GiB** | 1,45–2,15 GB |

Os valores serão medidos de novo nas Fases 4 e 6 (com tráfego e com observabilidade). Detalhes em [phase-1.md](../testing/evidence/phase-1.md).

### 3.2. Estimativas originais da Fase 0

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
- Stack completa (`core`, `apps` e `observability`): estimativa de 2,5 a 3,7 GB **antes** da IDE. É **inviável** com IDE em 4 GB. Precisa de máquina com 8 GB ou mais, do CI ou de um ambiente remoto para gravar a demo.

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

| Job | Gatilho | Conteúdo |
|---|---|---|
| `fast` | push / PR | `./mvnw -B verify -DskipITs` (unit, ArchUnit, contrato), varredura de segredos |
| `integration` | push / PR | `./mvnw -B verify` com Docker (Testcontainers), matriz por serviço |
| `e2e` | manual / noturno | módulo `e2e-tests` |

Falha é falha: nada de `continue-on-error` nem testes desabilitados para passar.

## 7. Scripts planejados

| Script | Fase | Função |
|---|---|---|
| `scripts/up.sh`, `scripts/down.sh` | 1 | Subir e derrubar perfis |
| `scripts/seed-demo.sh` | 4 | Criar produtos e estoque de demonstração |
| `scripts/demo-*.sh` | 7 | Roteiros: happy path, sem estoque, recusa, timeout, Kafka fora |
| `scripts/dlt-replay.sh` | 5 | Reprocessar a DLT para o tópico de origem |
| `scripts/outbox-requeue.sh` | 5 | Reenfileirar `PARKED` (SQL parametrizado e documentado) |

## 8. Desempenho e capacidade (plano de avaliação)

- **Baseline primeiro** (Fase 4): latência HTTP p50/p95, duração da saga p50/p95, *lag* da outbox, *lag* de consumo e CPU e RAM por componente, com carga leve e sequencial.
- **Depois**, cenários específicos: rajada pelo mesmo produto (contenção de lock), Kafka lento e aumento de partições com duas instâncias.
- Comparação com produção: a máquina local não representa produção (broker único, disco compartilhado, sem rede real entre os nós). Os números serão publicados **com a descrição do ambiente** e sem extrapolação.
- **Escalabilidade horizontal ≠ disponibilidade:** os serviços escalam até o número de partições. A disponibilidade continua limitada pelo broker único e pelos bancos sem réplica.
- Mais referências usadas: Golden Signals, percentis e backpressure (fidelissauro.dev/performance-capacidade-escalabilidade).
