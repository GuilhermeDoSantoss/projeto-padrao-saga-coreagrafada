# Análise da Referência — `vsouzx/choreography-saga-pattern`

> Status: Fase 0 — documento de discovery.
> Fonte inspecionada: clone de `https://github.com/vsouzx/choreography-saga-pattern`, commit `447b5877eca8a7a6bd509b303b45b8809bb92fd4` (2026-07-06).
> Escopo da leitura: README completo, `docker-compose.yaml`, `create-kafka-topics.sh`, workflow de CI, `otel-collector-config.yaml`, `INIT.sql` dos três serviços e o código-fonte principal de domínio, serviço, repositório, consumers e relay dos três serviços.
> Não foram lidos em detalhe: testes do Inventory (apenas listados), mappers JPA, configuração de logger e tracer em Go.

## 1. Convenções deste documento

- **[Fato]**: verificado diretamente no código ou na configuração, com caminho do arquivo.
- **[Inferência]**: conclusão derivada de um fato, mas que depende de comportamento de biblioteca ou de execução que não foi testada aqui.
- O repositório de referência **não possui arquivo LICENSE**. Sem licença explícita, o código não pode ser reutilizado. Nossa implementação será escrita do zero, e a referência será creditada como inspiração funcional e arquitetural.

## 2. O que a referência implementa (fatos)

| Aspecto | Implementação na referência | Evidência |
|---|---|---|
| Serviços | Orders (Go/Gin/MySQL/Redis), Inventory (Kotlin/Spring Boot 3.4.5/PostgreSQL), Payments (Go/Gin/MySQL) | README, `inventory-service/pom.xml` |
| Tópicos | 7 tópicos, 3 partições, retenção de 7 dias | `docker-compose.yaml` (serviço `kafka-init`) |
| Outbox | Tabela de outbox em cada serviço, relay por polling | `*/INIT.sql`, `*/relay/outbox.go`, `OutboxRelayScheduler.kt` |
| Claim do relay (Go) | `SELECT ... FOR UPDATE SKIP LOCKED` seguido de `UPDATE status='PROCESSING'` na mesma transação | `orders-service/internal/repository/outbox.go` |
| Lock de estoque | `PESSIMISTIC_WRITE` (SELECT FOR UPDATE) na linha de `stocks` | `StockJpaRepository.kt` |
| Idempotência HTTP | Redis `SETNX` com TTL de 24h e `UNIQUE(idempotency_key)` em `orders` | `orders-service/internal/middleware/idempotency.go:22`, `orders-service/INIT.sql` |
| Idempotência Payments | `ExistsByOrderID` e `UNIQUE(order_id)` | `payments-service/internal/service/payment.go:42`, `payments-service/INIT.sql` |
| Idempotência Inventory | Verifica se já existe evento na outbox para o `orderId` | `ReserveStockService.kt:35` |
| Regras de pagamento | BOLETO sempre negado; CREDIT_CARD com valor > 10000 centavos negado; PIX aprovado | `payments-service/internal/service/payment.go` (`evaluate`) |
| Tracing | `traceparent` gravado na outbox e propagado em header Kafka | `*/relay/outbox.go`, consumers |
| Observabilidade | OTel Collector, Jaeger, Loki, Grafana; sem backend de métricas | `docker-compose.yaml`, `otel-collector-config.yaml` |
| Kafka | Confluent 7.6 com ZooKeeper | `docker-compose.yaml:59-73` |

## 3. O que será preservado funcionalmente

1. Os três bounded contexts: Orders, Inventory e Payments.
2. Os sete tópicos com os mesmos nomes e direções.
3. Os três fluxos: happy path, estoque insuficiente e pagamento negado com liberação compensatória.
4. Transactional Outbox com Polling Publisher em todos os serviços.
5. Lock pessimista na reserva de estoque.
6. Propagação de `traceparent` via headers Kafka e correlação log-trace no Grafana.
7. Preço em centavos, definido pelo Inventory, com valor calculado na reserva.

## 4. O que será adaptado

| Item | Referência | Nossa versão | Motivo |
|---|---|---|---|
| Linguagem | Go + Kotlin | Java 21 + Spring Boot nos três serviços | Requisito do projeto |
| Arquitetura interna | Hexagonal apenas no Inventory | Hexagonal nos três | Consistência e testabilidade |
| Consumidores de `payments.denied` | Apenas Inventory | Inventory **e** Orders | Representar `CANCELLATION_PENDING` (ADR-008) |
| Kafka | ZooKeeper, Confluent 7.6 | KRaft (Kafka 4.x não suporta mais ZooKeeper) | Menos componentes e menos memória |
| Schema de banco | `INIT.sql` no Go, `ddl-auto: update` no Kotlin | Liquibase com SQL específico por banco | Migrations versionadas e revisáveis |
| Chave Kafka | `ORDER-<id>`, `ORDER:<id>`, `PAYMENT-<paymentId>` | `orderId` em todos os tópicos | Mesma partição por pedido em todos os tópicos |
| Idempotência HTTP | Redis como primeira barreira | Banco relacional como única fonte de verdade | Redis não é durável para esse fim (ADR-012) |
| Envelope de evento | Payload "cru", sem `eventId` | Envelope com `eventId`, `correlationId`, `causationId`, `schemaVersion` | Inbox, rastreabilidade e evolução de contrato |

## 5. Problemas e limitações encontrados

Classificação de severidade usada: **Crítica** (pode violar invariante de estoque ou de pagamento), **Alta** (perda de evento ou estado inconsistente recuperável só manualmente), **Média** (comportamento incorreto em cenário de falha específico), **Baixa** (qualidade, segurança local, documentação).

### 5.1. Orders Service

| # | Sev. | Achado | Evidência | Tratamento no Saga Commerce |
|---|---|---|---|---|
| O1 | Alta | **[Inferência]** Quando o processamento falha, o consumer não confirma o offset, mas continua lendo as próximas mensagens. No `kafka-go`, confirmar o offset de uma mensagem posterior na mesma partição confirma implicitamente as anteriores. A mensagem que falhou é pulada sem ser reentregue, apesar do comentário "message will be redelivered". | `orders-service/internal/consumer/payments.go:79-87` (mesmo padrão nos outros consumers) | Spring Kafka com retry bloqueante e DLT. O offset nunca avança além de uma mensagem que não foi processada nem enviada à DLT. |
| O2 | Alta | Cancelamento não usa transação nem outbox, e não registra deduplicação. | `orders-service/internal/service/order.go:90-93` | Toda transição ocorre em transação com inbox. |
| O3 | Média | Mensagens malformadas são confirmadas e descartadas apenas com log, sem DLQ. | `consumer/*.go`, ramo de `json.Unmarshal` | Erro de contrato vai para a DLT. |
| O4 | Média | Idempotência HTTP: a chave é gravada no Redis **antes** da validação e da persistência. Um corpo inválido ou uma falha no banco "queimam" a chave por 24h. Uma repetição legítima recebe 409, não o recurso original. Se o Redis falhar, a requisição segue sem proteção (*fail-open*). | `orders-service/internal/middleware/idempotency.go:22-37` | Chave, fingerprint e pedido gravados na mesma transação. A repetição devolve o mesmo recurso. |
| O5 | Baixa | O handler responde `202 Accepted` sem corpo e sem `orderId`, mas o README documenta `201 Created`. Não existe `GET /orders/{id}`. | `orders-service/internal/handler/order.go:52` | `201` com corpo, header `Location` e `GET /api/v1/orders/{id}`. |
| O6 | Média | O relay não aplica backoff: um evento em `FAILED` volta a ser selecionado no ciclo seguinte. O valor de `max_retries` é 3 no código e 5 no banco. `DEAD_LETTER` na outbox não gera alerta. Não há *fencing*: um worker com lease expirado ainda consegue marcar o evento como `SENT` ou `FAILED`. | `orders-service/internal/repository/outbox.go`, `service/order.go` | Backoff exponencial, `PARKED` com métrica e alerta, e atualização condicional por tentativa (ADR-005). |
| O7 | Baixa | Um *consumer group* (`orders-service-group`) é compartilhado por três readers de tópicos diferentes. **[Inferência]** Isso pode provocar rebalanceamentos em cascata. | `orders-service/cmd/api/main.go` | Um *consumer group* por assinatura (ADR-004). |

### 5.2. Inventory Service

| # | Sev. | Achado | Evidência | Tratamento no Saga Commerce |
|---|---|---|---|---|
| I1 | **Crítica** | **Corrida na idempotência da reserva.** A verificação "já processado?" consulta a outbox **antes** de adquirir o lock do estoque, e não existe `UNIQUE(order_id)` em `stock_reservations`. Duas entregas concorrentes do mesmo `orders.created` (por exemplo, após um rebalance) podem passar pela verificação: a segunda espera o lock e depois reserva de novo. O resultado são duas reservas e o estoque decrementado duas vezes. | `ReserveStockService.kt:35` (verificação), `:49` (lock); `inventory-service/INIT.sql:20,29` (índice não único) | Inbox transacional com PK `(consumer_name, event_id)` e `UNIQUE(order_id)` na tabela de reservas (ADR-006). |
| I2 | **Crítica** | **A liberação não verifica o status da reserva.** Uma reserva `CONFIRMED` seria liberada e o estoque devolvido. A proteção depende apenas da existência de um evento na outbox. | `ReleaseStockService.kt:40-59` | A máquina de estados permite liberar apenas a partir de `RESERVED`. |
| I3 | Alta | **A confirmação não verifica o status** e não tem deduplicação. Uma reserva `RELEASED` pode ser sobrescrita para `CONFIRMED`. | `ConfirmReservationService.kt:23-29` | A máquina de estados permite confirmar apenas a partir de `RESERVED`. |
| I4 | Alta | A idempotência depende de manter as linhas da outbox para sempre. Limpar a outbox reabre o risco de reprocessamento. | `ReserveStockService.kt:35` | A idempotência fica na inbox e nas constraints de negócio, separada da retenção da outbox. |
| I5 | Alta | O relay é `@Transactional` e chama `kafkaTemplate.send(record).get()` dentro da transação, segurando conexão e locks durante I/O de rede. O claim usa JPQL sem `SKIP LOCKED`, e o retorno de `lockEvents` é ignorado. **[Inferência]** Com duas instâncias, ambas podem publicar o mesmo lote. O README afirma que todos os serviços usam `FOR UPDATE SKIP LOCKED`, o que não vale para o Inventory. | `OutboxRelayScheduler.kt:22,28,39` | Claim em transação curta, publicação fora da transação e finalização condicional (ADR-005). |
| I6 | Média | Só existe `quantity_available`, sem `reserved` ou `sold`. Não dá para auditar o estoque reservado nem verificar invariantes. | `inventory-service/INIT.sql` | Saldos `available`, `reserved` e `sold` com invariantes formais (ADR-007). |
| I7 | Média | `amount = price * quantity` usa `Int`, o que permite overflow silencioso. | `ReserveStockService.kt:80` | `long` em centavos com `Math.multiplyExact` e limite de quantidade. |
| I8 | Média | `PRODUCT_NOT_FOUND` e `STOCK_NOT_FOUND` são publicados no tópico `inventory.insufficient-stock`. | `ReserveStockService.kt` | Mantemos o tópico por paridade, com campo `reason` tipado e documentado (ver catálogo de eventos). |
| I9 | Baixa | `ddl-auto: update`, credenciais no `application.yaml`, `JsonDeserializer.TRUSTED_PACKAGES = "*"`. | `application.yaml:8,13`; `KafkaConfig.kt:36` | Liquibase, variáveis de ambiente e desserialização sem *type headers*. |
| I10 | Média | **[Inferência]** Sem `CommonErrorHandler` configurado, o `DefaultErrorHandler` do Spring Kafka aplica o padrão (algumas tentativas sem backoff) e descarta o registro depois disso, sem DLT. | `KafkaConfig.kt` | Classificação de erros, backoff e DLT explícitos (ADR-014). |

### 5.3. Payments Service

| # | Sev. | Achado | Evidência | Tratamento no Saga Commerce |
|---|---|---|---|---|
| P1 | Alta | Não modela timeout nem resultado desconhecido. A decisão é síncrona e local, sem provedor e sem reconciliação. | `payment.go` (`evaluate`) | Provedor simulado com `UNKNOWN`, chave idempotente e reconciliação (ADR-009). |
| P2 | Média | Uma duplicata concorrente faz o insert falhar com erro genérico. O consumer não confirma o offset, mas o problema O1 pode fazer a mensagem ser pulada. | `repository/payment.go:42` | Inbox mais `UNIQUE(order_id)`, com duplicata tratada como no-op. |
| P3 | Baixa | A chave Kafka é `PAYMENT-<paymentId>`, enquanto os outros eventos usam o `orderId`. | `payments-service/internal/relay/outbox.go:79`, `payment.go:95` | Todos os eventos usam `orderId` como chave. |

### 5.4. Infraestrutura

| # | Sev. | Achado | Evidência |
|---|---|---|---|
| X1 | Média | Imagens com tag `latest` (Redis, Jaeger, Loki, Collector, Grafana, Kafka UI), o que impede builds reprodutíveis. | `docker-compose.yaml:53,136,143,151,162,176` |
| X2 | Baixa | Grafana com acesso anônimo como Admin. Senhas `root`. Todas as portas expostas em `0.0.0.0`. | `docker-compose.yaml:167` |
| X3 | Baixa | `KAFKA_AUTO_CREATE_TOPICS_ENABLE=true`: um erro de digitação no nome do tópico cria um tópico novo silenciosamente. | `docker-compose.yaml:76` |
| X4 | Baixa | Kafka UI aponta para um `kafka-connect` que não existe. | `docker-compose.yaml:186` |
| X5 | Baixa | Sem backend de métricas: não há como medir lag, latência da saga ou backlog da outbox em dashboards. | `docker-compose.yaml` |
| X6 | Baixa | MySQL 8.0 chegou ao fim de suporte em abril de 2026, segundo o calendário público da Oracle (informação a confirmar na Fase 1). | `docker-compose.yaml` |

## 6. Hipóteses (não verificadas por execução)

- Os itens marcados **[Inferência]** derivam da leitura do código e do comportamento documentado das bibliotecas (`kafka-go`, Spring Kafka). Não foram reproduzidos em execução nesta fase.
- Não houve execução da referência: nenhum container foi iniciado e nenhum teste foi rodado.

## 7. Conclusão

A referência cumpre bem o papel didático de mostrar o fluxo coreografado e o outbox. Os pontos I1, I2 e I3 mostram, porém, que deduplicar só por "evento já existe" não substitui uma **máquina de estados com transições guardadas** nem **constraints de negócio**. Essa é a principal lição incorporada ao nosso desenho, nas invariantes 2, 3 e 4 do blueprint.
