# messaging-support

Módulo **técnico e compartilhado** de infraestrutura de mensageria do Saga Commerce (decisão D4, aprovada com condições).

## Regra do módulo

Pode conter apenas componentes **genéricos** de infraestrutura, iguais para todos os serviços. **É proibido** colocar aqui aggregates, regras de negócio, casos de uso, repositories de negócio ou estados específicos de Orders, Inventory ou Payments. A regra é verificada por `MessagingSupportArchitectureTest` (ArchUnit). Se a abstração ficar complexa demais, a decisão é voltar para implementações locais em cada serviço.

## Componentes

| Componente | Responsabilidade | Desde |
|---|---|---|
| `TopicsProperties` / `TopicSpec` | Tópicos de que cada serviço é dono (`saga.messaging.topics.owned`), com 3 partições, retenção de 7 dias e RF 1 por padrão | Fase 1 |
| `TopicProvisioner` / `TopicProvisioningScheduler` | Cria os tópicos que faltam, sem alterar os existentes, e tenta de novo com backoff enquanto o broker estiver fora | Fase 1 |
| `KafkaBrokerHealthIndicator` / `KafkaTopicsHealthIndicator` | Componentes de health `kafkaBroker` e `kafkaTopics` | Fase 1 |
| `EventEnvelope` / `EnvelopeSerializer` | Envelope comum dos eventos ([catálogo §2](../docs/events/event-catalog.md)) serializado com Jackson 3 | Fase 2 |
| `UuidV7Generator` | UUIDv7 monotônico (ids de eventos e de agregados, ordenáveis no índice) | Fase 2 |
| `OutboxWriter` | Grava o evento na tabela `outbox_events` **dentro** da transação de negócio. Sem transação ativa, falha. | Fase 2 |
| `OutboxRelay` / `OutboxRelayScheduler` | Claim com `FOR UPDATE SKIP LOCKED` numa transação curta, em duas consultas na ordem do índice (só trava as linhas devolvidas); envio fora dela, com o ciclo inteiro dentro do `send-timeout`; `SENT` só depois do ack; lease e fencing (`lease_owner` + `attempts`); ordem por agregado; backoff com jitter e teto; `PARKED` só para erros do próprio registro. O agendador repete o ciclo depois de falhas operacionais, para de forma visível em erros fatais da JVM e não gira em falso com o broker fora. | Fase 2 |
| `OutboxRelayHealthIndicator` | Componente de health `outboxRelay`: DOWN depois de um erro fatal do relay; UP enquanto roda; UP com `relay=disabled` nos serviços sem relay | Fase 2 (revisão) |
| `OutboxSqlDialect` | Diferenças MySQL/PostgreSQL (UUID binário ou nativo, JSON ou `jsonb`, timestamps) | Fase 2 |
| `PublishFailureClassifier` | Retriável (broker fora, timeout, autenticação/autorização, versão incompatível, interrupção), não retriável (registro grande demais, não serializável, nome de tópico inválido) ou não classificado | Fase 2 |
| `KafkaProducerLoggingAutoConfiguration` | Registra falhas de envio **sem** o conteúdo do registro (os payloads têm identificadores de clientes) | Fase 2 |
| `JdbcInbox` | Transactional Inbox em `processed_messages` ([ADR-006](../docs/adr/ADR-006-transactional-inbox-idempotency.md)): `register` é a **primeira instrução** da transação do consumer e lança `DuplicateMessageException` na violação da PK, o que desfaz a transação; `recordOutcome` grava `NO_OP`/`ANOMALY`; `purgeProcessedBefore` apaga em lotes. Igual em MySQL e PostgreSQL. Exige transação ativa | Fase 3 |
| `EnvelopeReader` / `InvalidEventException` | Lê e valida o envelope recebido: campos obrigatórios, `eventType` igual ao tópico, `schemaVersion` suportada, inteiros só como inteiros JSON, campos desconhecidos ignorados. Toda violação vira `InvalidEventException` (erro de contrato) | Fase 3 |
| `DeadLetterErrorHandlers` / `ConsumerRetryProperties` / `ErrorCategory` | Error handler dos consumers (blueprint §15): erro técnico tem retry bloqueante com backoff exponencial e jitter (`saga.messaging.consumer.retry.*`), depois DLT `<tópico>.<serviço>.dlt`; erros classificados como `CONTRACT` ou `SEMANTIC` vão direto para a DLT, com o header `x-error-category`. Se a DLT não puder ser escrita, o offset não é confirmado | Fase 3 |

O relay só é criado com `saga.messaging.outbox.relay.enabled=true`; hoje, Orders e Inventory o ligam. A Inbox (`JdbcInbox`) é criada para todo serviço que tem `JdbcTemplate`; o error handler é montado por cada serviço, que informa quais exceções são de contrato ou semânticas. Configuração em `OutboxProperties` (`saga.messaging.outbox.relay.*`): intervalo de polling, tamanho do lote, lease, timeout de envio, backoff, jitter e limite de falhas não classificadas. A validação na inicialização exige lease maior que o timeout de envio.

## Planejado

- **Fase 5 (entregue neste módulo):** `OutboxMaintenance` e `OutboxMaintenanceJob` (purga só de `SENT` antigos, em lotes, ciente do dialeto; *gauges* `saga.outbox.events{status}` e `saga.outbox.oldest.pending.age`; WARN com `PARKED`) e `DeadLetterTopicMetrics` (*gauge* `saga.dlt.records{topic}`, WARN quando cresce). O replay de DLT fica fora deste módulo, no [`ops-cli`](../ops-cli/README.md) (ADR-017).
- **Fase 6:** `traceparent` gravado no outbox e propagado nos headers; métricas de DLT e da Inbox expostas.

## Testes

```bash
./mvnw -pl messaging-support verify
```

São 60 testes unitários e de arquitetura e 47 de integração. O contrato do outbox (`AbstractOutboxRelayIT`) e o da Inbox (`AbstractJdbcInboxIT`, com entregas concorrentes reais) rodam contra **MySQL e PostgreSQL** reais. O error handler é testado contra um Kafka real com a auto-criação de tópicos desligada (`DeadLetterErrorHandlersIT`: retry, DLT imediata e offset não confirmado enquanto a DLT não existe). Os testes de integração exigem Docker.
