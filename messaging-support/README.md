# messaging-support

Módulo **técnico e compartilhado** de infraestrutura de mensageria do Saga Commerce (decisão D4, aprovada com condições).

## Regra do módulo

Pode conter apenas componentes **genéricos** de infraestrutura, iguais para todos os serviços. **É proibido** colocar aqui aggregates, regras de negócio, casos de uso, repositories de negócio ou estados específicos de Orders, Inventory ou Payments. A regra é verificada por `MessagingSupportArchitectureTest` (ArchUnit). Se a abstração ficar complexa demais, a decisão é voltar para implementações locais em cada serviço.

## O que existe hoje (Fase 1, validado)

| Componente | Responsabilidade |
|---|---|
| `TopicsProperties` / `TopicSpec` | Declaração dos tópicos de que cada serviço é dono (`saga.messaging.topics.owned`), com padrões de 3 partições, retenção de 7 dias e RF 1 |
| `TopicProvisioner` | Cria os tópicos que faltam. **Nunca altera** um tópico existente, só reporta *drift*, porque aumentar partições quebraria a ordem por `orderId`. |
| `TopicProvisioningScheduler` | Provisiona quando a aplicação fica *ready* e tenta de novo com backoff exponencial (1s → 60s) enquanto o broker estiver fora |
| `KafkaBrokerHealthIndicator` | Componente de health `kafkaBroker` (consulta de metadados com timeout) |
| `KafkaTopicsHealthIndicator` | Componente de health `kafkaTopics` (estado do provisionamento) |
| `MessagingSupportAutoConfiguration` | Registra os beans. O admin client tem timeouts limitados e `client.id` próprio (`<serviço>-saga-admin`). |

## Planejado

- **Fase 2:** envelope de eventos, Transactional Outbox (claim com `SKIP LOCKED`, lease, fencing, backoff), Transactional Inbox ([ADR-005](../docs/adr/ADR-005-transactional-outbox-polling.md), [ADR-006](../docs/adr/ADR-006-transactional-inbox-idempotency.md)).
- **Fase 5:** classificação de erros, retry bloqueante e DLT ([ADR-014](../docs/adr/ADR-014-timeouts-retries-reconciliation.md)).

## Testes

```bash
./mvnw -pl messaging-support verify
```

São 19 testes unitários e de arquitetura e 6 de integração com Kafka real (Testcontainers). Os testes de integração exigem Docker.
