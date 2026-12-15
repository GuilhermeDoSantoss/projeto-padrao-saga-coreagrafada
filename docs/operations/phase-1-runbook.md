# Runbook — execução local e infraestrutura

> Guia de execução, topologia e troubleshooting da infraestrutura local. Todos os comandos foram executados no ambiente de nuvem do Claude Code. As evidências estão em [phase-1.md](../testing/evidence/phase-1.md).

## 1. Pré-requisitos

| Item | Versão validada | Observação |
|---|---|---|
| Java | 21 (OpenJDK 21.0.13) | O build exige Java 21 ou superior (maven-enforcer). |
| Docker / Compose | Docker 29.9, Compose v5.7 | Compose v2+ |
| Maven | Opcional | `./mvnw` baixa o Maven 3.10.3. |

## 2. Primeira execução

```bash
scripts/init-env.sh
```

Cria o `.env` (ignorado pelo git, permissão 600) a partir do `.env.example`, com senhas aleatórias. **Não regenere** o arquivo com `--force` depois que os volumes existirem: os bancos já foram inicializados com as senhas antigas. Nesse caso, rode antes `scripts/infra-down.sh --volumes`.

```bash
scripts/infra-up.sh core
```

Sobe Kafka, MySQL e PostgreSQL e espera todos ficarem `healthy` (`docker compose up --wait`).

```bash
./mvnw -DskipTests package
```

```bash
scripts/start-services.sh
```

Inicia os três serviços a partir dos JARs, com logs em `.run/<serviço>.log`, e espera a readiness de cada um. A memória usada pelas JVMs vem de `SERVICE_JAVA_OPTS` no `.env` (padrão leve: `-Xmx256m -XX:+UseSerialGC`).

```bash
scripts/smoke-test.sh --with-services
```

## 3. Comandos

| Objetivo | Comando |
|---|---|
| Subir só a infraestrutura | `scripts/infra-up.sh core` |
| Subir também o Kafka UI (127.0.0.1:8090) | `scripts/infra-up.sh core tools` |
| Iniciar um serviço específico | `scripts/start-services.sh orders-service` |
| Parar os serviços | `scripts/stop-services.sh` |
| Parar a infraestrutura | `scripts/infra-down.sh` |
| Apagar também os dados | `scripts/infra-down.sh --volumes` |
| Testes rápidos (sem Docker) | `./mvnw -DskipITs verify` |
| Build completo com integração | `./mvnw verify` |
| Testes de um módulo | `./mvnw -pl inventory-service -am verify` |
| Varredura de segredos | `scripts/check-secrets.sh` |
| Consistência de imagens | `scripts/check-image-versions.sh` |

## 4. Endpoints de gerenciamento

Desde a revisão final, o Actuator fica numa **porta de gerenciamento** própria; a porta da API devolve 404 em `/actuator/**`. No Linux, `scripts/start-services.sh` liga essa porta ao *gateway* da bridge do Docker, onde o Prometheus a alcança; use `scripts/lib.sh` → `management_url <serviço> <caminho>` para montar a URL.

| Serviço | Porta da API (loopback) | Porta de gerenciamento | Health, liveness e readiness |
|---|---|---|---|
| orders | 8081 | 9081 | `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` |
| inventory | 8082 | 9082 | idem |
| payments | 8083 | 9083 | idem |

- `health` mostra o status de cada componente (`db`, `kafkaBroker`, `kafkaTopics`, `diskSpace`...) **sem detalhes** (`show-details=never`).
- **Readiness = `readinessState` + `db`.** O Kafka fica fora de propósito: com o broker indisponível, o serviço continua *ready*, e o `health` geral responde 503 com `kafkaBroker` DOWN. Comportamento validado por `KafkaOutageIT` e no teste ao vivo (evidências, seção 5).
- Endpoints expostos: `health`, `info` e `prometheus`, só na porta de gerenciamento ([observability.md](observability.md)).

## 5. Topologia do Kafka

| Item | Valor | Onde está definido |
|---|---|---|
| Broker | `apache/kafka:4.3.2`, KRaft combinado (broker + controller), nó único | `infrastructure/docker/compose.yaml` |
| Listeners | `INTERNAL` `kafka:19092` (rede Docker), `EXTERNAL` `localhost:9092` (host), `CONTROLLER` `:9093` | compose |
| Auto-criação de tópicos | **desligada** | compose (`KAFKA_AUTO_CREATE_TOPICS_ENABLE=false`) |
| Replicação | RF 1, `min.insync.replicas=1` (local, sem HA) | compose e `saga.messaging.topics.defaults` |
| Tópicos | Declarados pelo serviço dono (D9) em `saga.messaging.topics.owned` | `application.yml` de cada serviço |
| Padrão dos tópicos | 3 partições, retenção de 7 dias | `TopicsProperties` (padrões) |
| Provisionamento | Ao ficar *ready*, cada serviço cria os tópicos que faltam. Com o broker fora, tenta de novo com backoff exponencial (1s, 2s, 4s... até 60s), sem limite de tentativas. Tópicos existentes **nunca** são alterados; diferenças são só reportadas como *drift* (aumentar partições quebraria a ordem por `orderId`). | `messaging-support` |
| Produtores | `acks=all`, `enable.idempotence=true`, `max.in.flight=5`, `delivery.timeout.ms=30000` | `application.yml` |
| Consumidores | `enable.auto.commit=false`, `auto.offset.reset=earliest`, `isolation.level=read_committed`, AckMode `RECORD` | `application.yml` |

| Tópico | Dono (declara e provisiona) |
|---|---|
| `orders.created`, `orders.confirmed` | orders-service |
| `inventory.reserved`, `inventory.insufficient-stock`, `inventory.released` | inventory-service |
| `payments.authorized`, `payments.denied` | payments-service |

As 8 DLTs (`<tópico>.<serviço>.dlt`) são declaradas por cada serviço consumidor na mesma lista `owned`, com `partitions: 1` e `retention: 14d` ([dlt-runbook.md](dlt-runbook.md#2-inventário-das-8-dlts)).

## 6. Bancos de dados

| Banco | Instância | Usuário | Privilégios |
|---|---|---|---|
| `orders_db` | MySQL 8.4.13 (compartilhada, D3) | `ORDERS_DB_USERNAME` | Apenas `orders_db.*` |
| `payments_db` | MySQL 8.4.13 (compartilhada, D3) | `PAYMENTS_DB_USERNAME` | Apenas `payments_db.*` |
| `inventory_db` | PostgreSQL 18.7 | `INVENTORY_DB_USERNAME` | Dono do banco, sem superusuário; `PUBLIC` sem `CONNECT` |

- Para usar instâncias MySQL independentes no futuro, basta apontar `ORDERS_DB_URL` e `PAYMENTS_DB_URL` para hosts diferentes. O código não muda.
- O isolamento é `READ COMMITTED` nos três bancos (pool Hikari e servidor MySQL).
- Cada banco tem as tabelas técnicas `outbox_events` e `processed_messages`, as tabelas do próprio domínio e as de controle do Liquibase.
- Changesets aplicados nunca são editados. Correções sempre entram como um changeset novo, e cada changeset tem `--rollback`.

## 7. Perfil leve (notebook com ~4 GB)

- Rode apenas o perfil `core` e de um a três serviços. A observabilidade é um perfil separado (`observability`, ~0,5 GiB a mais, medido).
- `SERVICE_JAVA_OPTS` padrão: `-Xms64m -Xmx256m -XX:+UseSerialGC -Xss512k`.
- Consumo medido em repouso (nuvem): Kafka 300 MiB, MySQL 198 MiB, PostgreSQL 42 MiB e cerca de 292 MiB de RSS por serviço, **~1,4 GiB no total**. No notebook, IDE e navegador somam a isso.
- Testes de integração no notebook: um módulo por vez (`./mvnw -pl <módulo> -am verify`). O build completo roda no CI.

## 8. Troubleshooting

| Sintoma | Causa provável | Ação |
|---|---|---|
| `.env not found` | `.env` não foi criado | `scripts/init-env.sh` |
| MySQL `Access denied` depois de regenerar o `.env` | O volume foi inicializado com as senhas antigas | `scripts/infra-down.sh --volumes` e depois `scripts/infra-up.sh core` |
| Porta 3306, 5432 ou 9092 ocupada | Serviço local na mesma porta | Ajuste `MYSQL_HOST_PORT`, `POSTGRES_HOST_PORT` e `KAFKA_HOST_PORT` no `.env` (e as URLs correspondentes) |
| `kafkaTopics` DOWN e `kafkaBroker` DOWN | Broker fora do ar | `scripts/infra-up.sh core`. O provisionamento retoma sozinho (log: `Kafka topics provisioned after N attempt(s)`) |
| `kafkaTopics` UP com WARN de *drift* | Tópico existente com partições ou RF diferentes | Avaliar manualmente. Nunca aumente partições de tópicos com dados sem um plano de reordenação |
| Serviço não fica *ready* | Banco inacessível ou senha errada | `tail .run/<serviço>.log`; conferir as variáveis `*_DB_*` |
| Testcontainers não sobe containers | Docker indisponível | Verifique `docker info`. Os testes `*IT` exigem Docker; `-DskipITs` roda só os unitários |
| `-Xmx256m: command not found` ao carregar o `.env` | Valor com espaços sem aspas (defeito corrigido nesta fase) | Use aspas em `SERVICE_JAVA_OPTS="..."` |
