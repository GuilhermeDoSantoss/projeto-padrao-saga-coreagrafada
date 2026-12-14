# Evidências — Fase 1 (Foundation & Infrastructure)

> Execuções reais feitas em **2026-12-14** no ambiente de nuvem do Claude Code: Linux, 4 vCPU, 16 GB de RAM, Docker 29.9.3, OpenJDK 21.0.13, Maven 3.9.11 via `./mvnw`.
> **Não houve execução no notebook pessoal** (Celeron N4000, 4 GB). As diferenças esperadas estão na seção 7.

## 1. Quality gate do build

| Comando | Resultado |
|---|---|
| `./mvnw -B -ntp clean verify` | **BUILD SUCCESS**, 01:34 min, finalizado em 2026-12-14T04:56:47Z |
| Testes unitários e de arquitetura (Surefire) | **28 executados, 0 falhas, 0 erros, 0 ignorados** |
| Testes de integração (Failsafe + Testcontainers) | **42 executados, 0 falhas, 0 erros, 0 ignorados** |
| `scripts/check-image-versions.sh` | OK: `mysql:8.4.13`, `postgres:18.7` e `apache/kafka:4.3.2` iguais no Compose e nos testes |
| `scripts/check-secrets.sh` (gitleaks v8.30.1) | OK: histórico e *staging* sem segredos |
| `shellcheck -S warning` (scripts e init) | OK, depois de corrigir o aviso SC2337 |
| `actionlint` 1.7.12 (workflow de CI) | OK |

### 1.1. Resultado por classe

| Classe | Testes | Falhas | Erros | Ignorados | Tempo |
|---|---|---|---|---|---|
| messaging.autoconfigure.MessagingSupportAutoConfigurationTest | 4 | 0 | 0 | 0 | 0.918 s |
| messaging.MessagingSupportArchitectureTest | 2 | 0 | 0 | 0 | 1.102 s |
| messaging.kafka.health.KafkaTopicsHealthIndicatorTest | 2 | 0 | 0 | 0 | 0.760 s |
| messaging.kafka.topic.TopicProvisioningSchedulerTest | 3 | 0 | 0 | 0 | 0.339 s |
| messaging.kafka.topic.TopicsPropertiesTest | 3 | 0 | 0 | 0 | 0.042 s |
| messaging.kafka.topic.TopicSpecTest | 2 | 0 | 0 | 0 | 0.009 s |
| messaging.support.ExponentialBackoffTest | 3 | 0 | 0 | 0 | 0.015 s |
| messaging.kafka.health.KafkaHealthIndicatorsIT | 2 | 0 | 0 | 0 | 6.202 s |
| messaging.kafka.topic.TopicProvisionerIT | 4 | 0 | 0 | 0 | 4.576 s |
| orders.HexagonalArchitectureTest | 3 | 0 | 0 | 0 | 1.328 s |
| orders.OrdersServiceFoundationIT | 9 | 0 | 0 | 0 | 16.32 s |
| orders.SharedMySqlIsolationIT | 4 | 0 | 0 | 0 | 7.132 s |
| orders.KafkaOutageIT | 1 | 0 | 0 | 0 | 14.22 s |
| inventory.HexagonalArchitectureTest | 3 | 0 | 0 | 0 | 1.183 s |
| inventory.InventoryServiceFoundationIT | 10 | 0 | 0 | 0 | 10.03 s |
| inventory.PostgresLeastPrivilegeIT | 3 | 0 | 0 | 0 | 1.347 s |
| payments.HexagonalArchitectureTest | 3 | 0 | 0 | 0 | 1.112 s |
| payments.PaymentsServiceFoundationIT | 9 | 0 | 0 | 0 | 16.75 s |

### 1.2. O que cada grupo prova

| Grupo | Cenário | Resultado esperado | Observado |
|---|---|---|---|
| `*FoundationIT` | Liquibase aplica só `0001` (outbox) e `0002` (inbox), em ordem | Changesets exatos | Aprovado nos 3 serviços |
| `*FoundationIT` | CHECK de status inválido e de `IN_FLIGHT` sem lease | `DataIntegrityViolationException` com o nome da constraint | Aprovado (MySQL só depois da correção D-03) |
| `*FoundationIT` | Inbox: mesmo `eventId` duas vezes no mesmo consumidor | `DuplicateKeyException`; outro consumidor é aceito | Aprovado |
| `*FoundationIT` | Health, liveness e readiness; componentes `db`, `kafkaBroker` e `kafkaTopics` | Todos UP | Aprovado |
| `*FoundationIT` | Tópicos do dono com 3 partições e retenção de 7 dias | Conforme especificação | Aprovado |
| `*FoundationIT` | Produtor `acks=all` e idempotente; consumidor sem auto-commit, `read_committed`; Hikari `READ COMMITTED`; telemetria do Liquibase desligada; readiness = `readinessState,db` | Valores exatos | Aprovado |
| `KafkaOutageIT` | Kafka parado com o serviço rodando | Health 503 (`kafkaBroker` DOWN, `db` UP); readiness e liveness 200 | Aprovado |
| `SharedMySqlIsolationIT` | Script real de init: dois databases, usuários isolados | Acesso cruzado negado, catálogo invisível | Aprovado |
| `PostgresLeastPrivilegeIT` | Script real de init do PostgreSQL | Dono não é superusuário; outra role não conecta | Aprovado |
| `TopicProvisionerIT` | Criação, idempotência, *drift* (sem alterar o tópico), broker inacessível | Conforme especificação | Aprovado |
| `HexagonalArchitectureTest` / `MessagingSupportArchitectureTest` | Regras de dependência (ADR-002, D4) | Sem violações | Aprovado (domínio e aplicação ainda vazios, ver limitações) |

## 2. Docker Compose (perfil `core`)

Comando: `scripts/init-env.sh && scripts/infra-up.sh core`

```text
SERVICE    STATUS                    PORTS
kafka      Up 10 seconds (healthy)   127.0.0.1:9092->9092/tcp
mysql      Up 10 seconds (healthy)   127.0.0.1:3306->3306/tcp, 33060/tcp
postgres   Up 10 seconds (healthy)   127.0.0.1:5432->5432/tcp
```

Trechos de log analisados (sem erros):

```text
kafka-1    | INFO [KafkaRaftServer nodeId=1] Kafka Server started
mysql-1    | [init] orders_db and payments_db created with isolated users
mysql-1    | /usr/sbin/mysqld: ready for connections. Version: '8.4.13' ... port: 3306
postgres-1 | [init] inventory_db created and owned by inventory_app
postgres-1 | LOG:  database system is ready to accept connections
```

## 3. Serviços em execução

Comando: `./mvnw -DskipTests package && scripts/start-services.sh` (JVM `-Xms64m -Xmx256m -XX:+UseSerialGC -Xss512k`)

| Serviço | Startup | Changesets | Tópicos provisionados | Linhas WARN/ERROR no log |
|---|---|---|---|---|
| orders-service | 9.63 s | `orders-0001`, `orders-0002` | `orders.created`, `orders.confirmed` | 0 |
| inventory-service | 8.65 s | `inventory-0001`, `inventory-0002` | `inventory.reserved`, `inventory.insufficient-stock`, `inventory.released` | 0 |
| payments-service | 9.37 s | `payments-0001`, `payments-0002` | `payments.authorized`, `payments.denied` | 0 |

Health do orders-service (os outros dois são idênticos):

```json
{"components":{"db":{"status":"UP"},"diskSpace":{"status":"UP"},"kafkaBroker":{"status":"UP"},"kafkaTopics":{"status":"UP"},"livenessState":{"status":"UP"},"ping":{"status":"UP"},"readinessState":{"status":"UP"},"ssl":{"status":"UP"}},"groups":["liveness","readiness"],"status":"UP"}
```

## 4. Smoke test

Comando: `scripts/smoke-test.sh --with-services`. **Resultado: 27/27 verificações aprovadas.**

```text
[ ok ] kafka container is healthy
[ ok ] mysql container is healthy
[ ok ] postgres container is healthy
[ ok ] orders user reaches orders_db
[ ok ] payments user reaches payments_db
[ ok ] orders user is denied on payments_db
[ ok ] payments user is denied on orders_db
[ ok ] inventory_db is owned by the non-superuser service role
[ ok ] orders-service readiness is UP
[ ok ] orders-service liveness is UP
[ ok ] orders-service components db, kafkaBroker, kafkaTopics are UP
[ ok ] inventory-service readiness is UP
[ ok ] inventory-service liveness is UP
[ ok ] inventory-service components db, kafkaBroker, kafkaTopics are UP
[ ok ] payments-service readiness is UP
[ ok ] payments-service liveness is UP
[ ok ] payments-service components db, kafkaBroker, kafkaTopics are UP
[ ok ] orders_db changesets applied
[ ok ] payments_db changesets applied
[ ok ] inventory_db changesets applied
[ ok ] topic orders.created has 3 partitions
[ ok ] topic orders.confirmed has 3 partitions
[ ok ] topic inventory.reserved has 3 partitions
[ ok ] topic inventory.insufficient-stock has 3 partitions
[ ok ] topic inventory.released has 3 partitions
[ ok ] topic payments.authorized has 3 partitions
[ ok ] topic payments.denied has 3 partitions
[ ok ] all smoke checks passed
```

## 5. Recuperação ao vivo (Kafka indisponível na inicialização)

Procedimento: parar o Kafka (`docker compose stop kafka`), iniciar o orders-service, observar, religar o Kafka.

```text
-- with Kafka DOWN:
health  HTTP 503: {..."db":{"status":"UP"},..."kafkaBroker":{"status":"DOWN"},"kafkaTopics":{"status":"DOWN"},...,"status":"DOWN"}
readiness HTTP 200
Kafka topic provisioning attempt 1 failed (list topics timed out after PT3S); retrying in PT1S
Kafka topic provisioning attempt 2 failed (list topics timed out after PT3S); retrying in PT2S
Kafka topic provisioning attempt 3 failed (list topics timed out after PT3S); retrying in PT4S
-- after Kafka is back:
health HTTP 200
Kafka topics provisioned after 4 attempt(s): created=[], alreadyPresent=[orders.created, orders.confirmed]
```

Conclusão: o serviço inicia e continua *ready* sem o broker, e o provisionamento se recupera sozinho, com backoff.

## 6. Consumo de memória medido (em repouso, nuvem)

| Componente | Memória | Limite configurado |
|---|---|---|
| Kafka (`apache/kafka:4.3.2`) | 300 MiB | 768 MiB |
| MySQL (`mysql:8.4.13`, 2 databases) | 197,6 MiB | 512 MiB |
| PostgreSQL (`postgres:18.7`) | 41,6 MiB | 256 MiB |
| orders-service (RSS) | 292 MiB | `-Xmx256m` |
| inventory-service (RSS) | 291 MiB | `-Xmx256m` |
| payments-service (RSS) | 293 MiB | `-Xmx256m` |
| **Total** | **~1,4 GiB** | |

Esses números substituem as estimativas da Fase 0 para o estado atual. Eles vão crescer quando as fases seguintes adicionarem tráfego, consumidores e observabilidade.

## 7. Notebook pessoal (não executado)

| Item | Situação |
|---|---|
| Execução no Celeron N4000 / 4 GB | **Não executado** (não é gate obrigatório, por decisão do responsável) |
| Compatibilidade sem AVX | Não verificada em hardware real. Nenhuma imagem usada é *native image* GraalVM (risco R-15 evitado por escolha). |
| Expectativa | O perfil `core` mais três serviços (~1,4 GiB) cabe em 4 GB sem IDE pesada. Com IDE, rodar 1 ou 2 serviços por vez. Startup provavelmente mais lento (CPU de 2 núcleos). |

## 8. Defeitos encontrados e corrigidos durante a fase

| ID | Defeito | Como foi encontrado | Correção |
|---|---|---|---|
| D-01 | `requirePluginVersions` falhou porque o `maven-site-plugin` não tinha versão fixada | Enforcer no primeiro build | Fixado em 3.22.0 (estável). A tag "release" do Maven Central era um *milestone* 4.0.0-M16, recusado. |
| D-02 | `messaging-support` sem `spring-boot-autoconfigure` e `slf4j-api` explícitos | Erro de compilação | Dependências declaradas |
| D-03 | Violação de CHECK no MySQL (erro 3819) traduzida como `UncategorizedSQLException`, enquanto no PostgreSQL vira `DataIntegrityViolationException` | Teste de integração | `sql-error-codes.xml` no Orders e no Payments, com 3819 incluído (padrões do spring-jdbc 7.1.0 mantidos) |
| D-04 | `SERVICE_JAVA_OPTS` sem aspas quebrava `source .env` | Smoke test | Aspas no `.env.example` |
| D-05 | Race em `TopicProvisioningScheduler.start()` (duas execuções possíveis) | Revisão de código | `AtomicBoolean` mais um teste dedicado |
| D-06 | O Admin client herdava o `client.id` do serviço, o que colidiria com produtores e consumidores (JMX, métricas, quotas) | Revisão do log em execução | Sufixo `-saga-admin` mais um teste unitário |
| D-07 | `cmd \| grep -q` com `pipefail` (SC2337) no smoke test | shellcheck | Here-string |
| D-08 | Imagem do gitleaks no GHCR inacessível pela rede deste ambiente | Execução do script | Mesma imagem oficial publicada no Docker Hub (`zricethezav/gitleaks:v8.30.1`), também usada no CI |

## 9. CI

O workflow `.github/workflows/ci.yml` foi validado com actionlint. **O resultado da execução no GitHub Actions só existe depois do push.** Ele está registrado no PR da Fase 1, e não é afirmado aqui.
