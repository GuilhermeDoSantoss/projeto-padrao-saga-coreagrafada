# Evidências da Fase 3 — Inventory Service

> Execução real em **2026-12-14** no ambiente de nuvem do Claude Code (Linux, Docker, JDK 21), sobre o branch `claude/phase-3-inventory-service`, criado a partir de `main` em [`f2161fc`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/f2161fc) (merge do #33). Nada aqui foi executado no notebook pessoal, que não é requisito. O CI do GitHub Actions fica registrado no PR da Fase 3 e no checklist.
> Arquitetura implementada, diagramas de sequência e mapa de classes: [inventory-service.md](../../architecture/inventory-service.md).

## 0. Pré-condições verificadas antes de começar

| Verificação | Resultado |
|---|---|
| `origin/main` | `f2161fc79bcfb0948d027b48fe7a636da7529cf0` (merge do #33, 12:29:03Z) |
| PR #33 | Integrado (`merged=true`) |
| CI do último SHA de `main` | Push run [49286380936](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49286380936): build, integração e gitleaks com *success* (o *Dependency review* só roda em PRs) |
| Fase 2 íntegra | `./mvnw clean verify` em `f2161fc` (Claude Code, 14:13Z): **177 testes, 0 falhas**, SpotBugs 0 |
| Branch padrão | `claude/inspiring-tesla-28d0jj` às 16:12Z; o responsável autorizou começar mesmo assim, com o PR apontado explicitamente para `main`. **Às 22:29:55Z a API já respondia `default_branch=main`** (PEND-GOV-01 resolvido pelo responsável durante a fase) |

## 1. Build e testes

Comando: `./mvnw -B clean verify` (todos os módulos: compilação, Spotless, SpotBugs, testes unitários e de arquitetura, testes de integração com Testcontainers, JaCoCo).

**Resultado final (depois das correções da revisão independente), término 2026-12-14T22:33:45Z, 4min52s:** BUILD SUCCESS, **0 falhas e 0 testes ignorados**, SpotBugs com **0 achados** nos 4 módulos, Spotless sem violações.

| Módulo | Unitários, contrato e arquitetura (Surefire) | Integração (Failsafe, Testcontainers) | Falhas | Cobertura de linhas (JaCoCo, informativa) |
|---|---|---|---|---|
| `messaging-support` | 62 (+24) | 47 (+21) | 0 | 89,4% (644/720); ramos 77,9% |
| `orders-service` | 58 | 27 | 0 | 95,3% (sem mudança de código) |
| `inventory-service` | 59 (+56) | 50 (+37) | 0 | 95,7% (1010/1055); ramos 82,6% |
| `payments-service` | 3 | 9 | 0 | — (só a classe de bootstrap) |
| **Total** | **182** | **133** | **0** | |

Baseline da Fase 2: 177 testes (102 + 75). A Fase 3 acrescentou **138 testes**. A cobertura é a do código final.

### 1.1. Testes novos e o que provam

| Classe | Tipo | O que prova |
|---|---|---|
| `StockLevelTest` (8) | Unitário | Fórmulas do ADR-007; último item; confirmar ou liberar mais que o reservado quebra invariante sem alterar saldos; remoção maior que o disponível |
| `StockReservationTest` (9) | Unitário | Máquina de estados: `APPLIED` uma vez e depois `NO_OP`; `CONFIRMED` nunca é liberada e `RELEASED` nunca é confirmada (`ANOMALY`); `REJECTED` não se move; snapshot de preço |
| `ReservationPolicyAndCatalogTest` (11) | Unitário | Decisões `PRODUCT_NOT_FOUND`, `PRODUCT_INACTIVE`, `INSUFFICIENT_STOCK`; preço positivo em BRL; nome |
| `InventoryUseCasesTest` (14) | Unitário (fakes em memória) | Casos de uso; ordem dos locks (`stock` antes de `reservation`); segunda decisão para o mesmo pedido (`NO_OP`/`ANOMALY`); reserva inexistente nunca compensa; valor divergente nunca compensa; ajuste idempotente |
| `InventoryEventContractTest` (3) | Contrato (produtor) | Os três eventos do Inventory contra os JSON Schemas; chave = `orderId`; `causationId` = evento consumido; snapshot e dados repassados |
| `ConsumedEventContractTest` (9) | Contrato (consumidor) | Fixtures de `orders.created`, `orders.confirmed` e `payments.denied` aceitas pelo schema **e** pelo desserializador (com campos extras); violações rejeitadas pelos dois |
| `HexagonalArchitectureTest` (5) | Arquitetura | Camadas sem `allowEmptyShould`; adapters de entrada não chamam persistência; casos de uso sem estereótipos do Spring |
| `EnvelopeReaderTest` (15), `DeadLetterErrorHandlersTest` (9) | Unitário (`messaging-support`) | Validação do envelope (tipos estritos, versão, tópico); nome da DLT; backoff 1-2-4-8-16-30-30s; categorias; pausa quando a DLT falha |
| `PostgresJdbcInboxIT` / `MySqlJdbcInboxIT` (9 + 9) | Integração | Inbox nos dois bancos: duplicata desfaz a transação; efeito desfeito junto com o registro; **segunda entrega concorrente bloqueada na PK até a primeira terminar** (e prossegue se a primeira fizer rollback); outcome; purga em lotes |
| `DeadLetterErrorHandlersIT` (3) | Integração (Kafka real, sem auto-criação) | Erro técnico: 3 entregas e DLT com `TECHNICAL`, a partição continua; erro de contrato: DLT na 1ª falha; **DLT inexistente: o offset não é confirmado** até a DLT existir |
| `InventoryEventFlowIT` (12) | Integração | Kafka → Inbox → domínio → Outbox → Kafka; rejeições; confirmação; compensação exatamente uma vez (evento 2×); duplicatas; anomalias; DLT de contrato e semântica; valor divergente; reentrega depois de reiniciar o consumer; error handler aplicado aos 3 containers |
| `StockConcurrencyIT` (6) | Integração (concorrência real) | 12 threads pelo último item → 1 reserva; 20 threads em 5 unidades → sem overselling; 8 entregas simultâneas do mesmo evento → 1 efeito (regressão do I1); decisões concorrentes sem linha para travar → 1 decisão; confirmação × liberação → exatamente uma; `lock_timeout` de 2s vira erro retriável sem deixar rastro |
| `InventoryApiIT` (9) | Integração | API REST, paginação estável, ordenação permitida, 404/400/409 em RFC 9457, ajuste idempotente com replay idêntico, 6 requisições concorrentes com a mesma chave → 1 ajuste, OpenAPI |
| `InventorySchemaIT` (9) | Integração | `CHECK`s e `UNIQUE` como última defesa (INV-01, INV-02, INV-03; preço só em reservas aceitas; timestamps só no estado terminal correspondente) |
| `InventoryKafkaOutageIT` (1) | Integração | Broker pausado: a decisão é gravada com o evento `PENDING` (`attempts ≥ 1`), readiness continua UP; ao voltar → `SENT` |
| `InventoryServiceFoundationIT` (10, atualizado) | Integração | 6 changesets na ordem; 3 tópicos próprios e 3 DLTs (1 partição, 14 dias) |

## 2. Smoke test na stack Docker Compose

Comandos: `scripts/infra-up.sh`, `./mvnw -DskipTests package`, `scripts/start-services.sh`, `scripts/smoke-test.sh --with-services`. Resultado: **48/48** verificações (34 anteriores + 14 da Fase 3). A contagem exclui a linha final "all smoke checks passed" (lição do F2-D07). Última execução: **2026-12-14T22:36:57Z**, com o código final e **volumes recriados do zero** (`scripts/infra-down.sh --volumes`), o que também valida a instalação limpa.

```text
[info] Inventory flow (Phase 3)
[ ok ] inventory_db has the Phase 3 changesets (catalog, balances, reservations, adjustments)
[ ok ] dead-letter topic orders.created.inventory-service.dlt has 1 partition
[ ok ] dead-letter topic orders.confirmed.inventory-service.dlt has 1 partition
[ ok ] dead-letter topic payments.denied.inventory-service.dlt has 1 partition
[ ok ] order for an unknown product is REJECTED (PRODUCT_NOT_FOUND) by Inventory
[ ok ] inventory.insufficient-stock record with key = orderId is on Kafka
[ ok ] POST /api/v1/products returns 201 with Location (01a2769c-b2b2-7653-bd95-c76894835683)
[ ok ] stock adjustment is applied once per Idempotency-Key (replay, 409 on reuse)
[ ok ] removal beyond the available balance returns 409
[ ok ] orders.created consumed: order of 2 units is RESERVED
[ ok ] order of 5 units with 1 left is REJECTED (INSUFFICIENT_STOCK)
[ ok ] balances are available=1 reserved=2 sold=0
[ ok ] inventory outbox rows reach SENT
[ ok ] inventory.reserved record with key = orderId is on Kafka
[ ok ] all smoke checks passed
```

Este é o primeiro fluxo **entre serviços** do projeto: o pedido entra pelo Orders (HTTP → MySQL → outbox → Kafka) e a decisão é tomada pelo Inventory (Kafka → Inbox → PostgreSQL → outbox → Kafka), sem nenhuma chamada síncrona entre eles.

## 3. Exemplos reais (para documentação e vídeo)

Capturados na mesma stack, com dados de demonstração. Headers `Date` omitidos.

### 3.1. Catálogo e ajuste idempotente

```http
POST /api/v1/products
{"name":"Teclado mecânico","unitPriceCents":12990,"initialQuantity":3}

HTTP/1.1 201
Location: /api/v1/products/01a276a2-6cd5-7485-9ee7-5a0b2c501dad
{"productId":"01a276a2-6cd5-7485-9ee7-5a0b2c501dad","name":"Teclado mecânico","unitPriceCents":12990,"currency":"BRL","active":true,
 "stock":{"available":3,"reserved":0,"sold":0,"updatedAt":"2026-12-14T22:18:05.909580Z"},
 "createdAt":"2026-12-14T22:18:05.909580Z","updatedAt":"2026-12-14T22:18:05.909580Z"}
```

```http
POST /api/v1/products/01a276a2-6cd5-7485-9ee7-5a0b2c501dad/stock/adjustments
Idempotency-Key: demo-restock-0001
{"delta":2,"reason":"Reposição do fornecedor"}

HTTP/1.1 201
Idempotent-Replayed: false
{"adjustmentId":"01a276a2-6cf2-75b3-86e2-df12015e6cdb","productId":"01a276a2-6cd5-7485-9ee7-5a0b2c501dad","delta":2,
 "reason":"Reposição do fornecedor","available":5,"reserved":0,"sold":0,"createdAt":"2026-12-14T22:18:05.937986Z"}

# mesma chave e mesmo corpo: mesma resposta, sem novo efeito
HTTP/1.1 201
Idempotent-Replayed: true
{"adjustmentId":"01a276a2-6cf2-75b3-86e2-df12015e6cdb", ... "available":5, ... "createdAt":"2026-12-14T22:18:05.937986Z"}
```

```json
{"type":"urn:saga-commerce:problem:insufficient-available-stock","title":"Insufficient available stock","status":409,
 "detail":"product 01a276a2-6cd5-7485-9ee7-5a0b2c501dad has 5 available units, 50 requested",
 "instance":"/api/v1/products/01a276a2-6cd5-7485-9ee7-5a0b2c501dad/stock/adjustments",
 "code":"INSUFFICIENT_AVAILABLE_STOCK","timestamp":"2026-12-14T22:18:05.960853005Z"}
```

### 3.2. Pedido → reserva (Orders → Kafka → Inventory)

```http
POST http://localhost:8081/api/v1/orders            (Idempotency-Key: demo-order-0001, quantity 2)
{"orderId":"01a276a2-6d13-764e-9ca3-c0d5fda4cb8e","status":"PENDING","createdAt":"2026-12-14T22:18:05.971504Z"}

GET http://localhost:8082/api/v1/stock-reservations?orderId=01a276a2-6d13-764e-9ca3-c0d5fda4cb8e
{"reservationId":"01a276a2-6d7a-7120-9adb-54f15d74005a","orderId":"01a276a2-6d13-764e-9ca3-c0d5fda4cb8e",
 "productId":"01a276a2-6cd5-7485-9ee7-5a0b2c501dad","quantity":2,"unitPriceCents":12990,"totalAmountCents":25980,
 "currency":"BRL","status":"RESERVED","createdAt":"2026-12-14T22:18:06.074961Z","updatedAt":"2026-12-14T22:18:06.074961Z"}

GET http://localhost:8082/api/v1/products/01a276a2-6cd5-7485-9ee7-5a0b2c501dad/stock
{"available":3,"reserved":2,"sold":0,"updatedAt":"2026-12-14T22:18:06.074961Z"}
```

Do `POST` no Orders até a decisão gravada no PostgreSQL: ~103 ms (22:18:05.971 → 22:18:06.075), incluindo o relay do Orders, o Kafka e a transação do Inventory. Medida única, não é baseline de latência (a baseline é da Fase 4).

### 3.3. Estado no PostgreSQL (`inventory_db`)

```text
  status  | quantity | unit_price_cents | total_amount_cents | rejection_reason
----------+----------+------------------+--------------------+------------------
 RESERVED |        2 |            12990 |              25980 |

 available | reserved | sold
-----------+----------+------
         3 |        2 |    0

          consumer_name           |   event_type   | outcome
----------------------------------+----------------+---------
 inventory-service.orders.created | orders.created | APPLIED

     event_type     | status | attempts |             message_key
--------------------+--------+----------+--------------------------------------
 inventory.reserved | SENT   |        1 | 01a276a2-6d13-764e-9ca3-c0d5fda4cb8e
```

### 3.4. Registro no Kafka (`inventory.reserved`)

Headers, chave e valor (o valor está como o PostgreSQL devolve o `jsonb`: chaves reordenadas, conteúdo idêntico):

```text
event-id:01a276a2-6d7c-73af-9ed1-0b982d086e98,event-type:inventory.reserved,schema-version:1
Kafka record key (orderId) = 01a276a2-6d13-764e-9ca3-c0d5fda4cb8e
{"eventId": "01a276a2-6d7c-73af-9ed1-0b982d086e98", "payload": {"orderId": "01a276a2-6d13-764e-9ca3-c0d5fda4cb8e",
 "currency": "BRL", "quantity": 2, "productId": "01a276a2-6cd5-7485-9ee7-5a0b2c501dad", "customerId": "demo-customer-001",
 "paymentType": "PIX", "reservationId": "01a276a2-6d7a-7120-9adb-54f15d74005a", "unitPriceCents": 12990,
 "totalAmountCents": 25980}, "producer": "inventory-service", "eventType": "inventory.reserved", ...}
```

### 3.5. Compensação com o evento entregue duas vezes

O Payments só existe na Fase 4. Para demonstrar a compensação na stack real, o mesmo `payments.denied` (eventId `302f76a4-…`, `amountCents` 25980) foi publicado **duas vezes** com o `kafka-console-producer`:

```text
GET /api/v1/stock-reservations?orderId=01a276a2-6d13-764e-9ca3-c0d5fda4cb8e
{"reservationId":"01a276a2-6d7a-7120-9adb-54f15d74005a", ... "status":"RELEASED", "releasedAt":"2026-12-14T22:18:37.701588Z"}

GET /api/v1/products/01a276a2-6cd5-7485-9ee7-5a0b2c501dad/stock
{"available":5,"reserved":0,"sold":0, ...}

           consumer_name           |   event_type    | outcome
-----------------------------------+-----------------+---------
 inventory-service.orders.created  | orders.created  | APPLIED
 inventory-service.payments.denied | payments.denied | APPLIED      <- uma linha só: a 2ª entrega foi descartada na Inbox

     event_type     | status |             causation_id
--------------------+--------+--------------------------------------
 inventory.reserved | SENT   | 01a276a2-6d17-702a-ad5c-4dc89f2e31a3   <- eventId do orders.created
 inventory.released | SENT   | 302f76a4-8e54-400a-a8ba-17d68538d45c   <- eventId do payments.denied
```

O estoque voltou exatamente uma vez (3 + 2 = 5) e só **um** `inventory.released` foi publicado.

### 3.6. Mensagem inválida na DLT

Um registro malformado (`{"eventId":"not-a-uuid","eventType":"orders.created"}`) publicado em `orders.created` foi para `orders.created.inventory-service.dlt` na primeira falha, com os headers `kafka_dlt-original-topic:orders.created` e `x-error-category:CONTRACT`, sem nenhuma reserva criada e sem travar a partição.

### 3.7. Logs (INFO), um por evento consumido

```text
INFO [s.created-0-C-1] InventoryEventListeners : orders.created 01a276a2-6d17-702a-ad5c-4dc89f2e31a3 -> APPLIED reservation 01a276a2-6d7a-7120-9adb-54f15d74005a RESERVED (order 01a276a2-6d13-764e-9ca3-c0d5fda4cb8e)
INFO [ts.denied-0-C-1] InventoryEventListeners : payments.denied 302f76a4-8e54-400a-a8ba-17d68538d45c -> APPLIED reservation 01a276a2-6d7a-7120-9adb-54f15d74005a RELEASED (order 01a276a2-6d13-764e-9ca3-c0d5fda4cb8e)
```

Health do Inventory com os serviços rodando: `db`, `kafkaBroker`, `kafkaTopics`, `outboxRelay`, `livenessState` e `readinessState` **UP**.

## 4. Defeitos encontrados e corrigidos durante a fase

| ID | Defeito | Como foi encontrado | Correção | Teste de regressão |
|---|---|---|---|---|
| F3-D01 | `CHECK` do snapshot de preço aceitava uma reserva `RESERVED` **sem preço**: no SQL, uma expressão que resulta em `NULL` não reprova o `CHECK` | `InventorySchemaIT.anAcceptedReservationNeedsAConsistentPriceSnapshot` falhou na primeira execução | `IS NOT NULL` explícito na constraint (migration 0005, ainda não aplicada em nenhum ambiente compartilhado) | O mesmo teste |
| F3-D02 | `lock_timeout` (SQLSTATE 55P03) virava `UncategorizedSQLException`, não `CannotAcquireLockException`. No consumer o retry acontecia igual, mas a API responderia **500** em vez de **503** | `StockConcurrencyIT.aMovementWaitingLongerThanTheLockTimeout…` falhou na primeira execução | `sql-error-codes.xml` com o mapeamento do PostgreSQL copiado do spring-jdbc 7.1.0 (no Spring 6+, o tradutor por código só é usado com esse arquivo no classpath; o Orders já fazia o mesmo para o MySQL) | O mesmo teste |
| F3-D03 | Checagem do smoke "registro no Kafka" falhava com o registro **presente**: com `pipefail`, o `grep -q` fecha o pipe, o consumer morre com SIGPIPE e o pipeline retorna erro. O check do Orders da Fase 2 tinha o mesmo defeito latente (só passava porque o registro era o último do tópico) | Smoke da stack (47/48 na primeira execução) | Captura da saída antes do `grep` (`on_kafka`), usada pelos dois checks | Smoke 48/48 |
| F3-D04 | 8 alertas `EI_EXPOSE_REP2` do SpotBugs (ports injetados guardados sem validação) | `verify` | Construtores *fail-fast* com `requireNonNull` (padrão do Orders) e as 6 classes `@Transactional` exatas adicionadas à exclusão `CT_CONSTRUCTOR_THROW` já existente, com a mesma justificativa | SpotBugs 0 |
| F3-D05 | O volume local do PostgreSQL tinha a versão anterior da migration 0005 (aplicada no smoke antes da correção R3-04); o Liquibase recusou o checksum alterado ao reiniciar o Inventory | Restart para o smoke final | Nenhuma no código: a 0005 só existe neste branch, nunca integrado, então editá-la é seguro. O ambiente local foi recriado (`infra-down.sh --volumes`). **Depois do merge, uma migration aplicada nunca é editada**: correções viram uma nova migration | Smoke 48/48 com volumes novos |

## 5. Revisão independente e correções

Um revisor independente (agente separado, sem acesso às minhas conclusões) leu todo o código da fase, o blueprint e os ADRs. **Não encontrou defeito crítico nem alto.** Concluiu explicitamente que não há ciclo de locks entre reserva, confirmação, liberação, ajuste e purga, que a Inbox é a primeira instrução em todos os casos de uso, que não há auto-invocação contornando o `@Transactional`, que o `sql-error-codes.xml` é necessário e idêntico ao do spring-jdbc, e que os payloads batem com os schemas.

| # | Achado | Classificação | Decisão |
|---|---|---|---|
| R3-01 | Asserções negativas do Kafka ("nenhum `inventory.released`") podiam passar sem provar nada: leitura de 1 s logo depois de a Inbox registrar | Defeito de teste (médio) | **Corrigido**: os testes agora conferem que **não existe linha no outbox**, gravada na mesma transação da decisão (prova conclusiva) |
| R3-02 | Orçamento de retry documentado como "cerca de 3 min"; o real é 1+2+4+8+16+30+30 = **91 s** | Defeito de documentação (baixo) | **Corrigido** no Javadoc, no `application.yml`, no ADR-014 e no blueprint §15.1. A política aprovada (8 entregas) não mudou |
| R3-03 | Exceções que o Spring Kafka nunca repete (conversão, `ClassCastException`…) iam para a DLT rotuladas `TECHNICAL` | Defeito (baixo) | **Corrigido**: categoria `CONTRACT` a partir de `ExceptionClassifier.defaultFatalExceptionsList()` (sem lista copiada) |
| R3-04 | `CHECK`s incompletos: decisão `REJECTED` podia ter preço; `RESERVED`/`REJECTED` podiam ter `confirmed_at`/`released_at` | Defeito (baixo) | **Corrigido**: `ck_stock_reservations_rejected_without_price` e `ck_stock_reservations_terminal_timestamps` reescrita; 2 testes novos |
| R3-05 | Teste da Inbox "prossegue se a primeira fizer rollback" podia passar sem sobreposição real | Defeito de teste (baixo) | **Corrigido**: o teste agora prova que a segunda entrega fica bloqueada antes de liberar a primeira |
| R3-06 | Lista de mensagens processadas sem segurança entre threads no `DeadLetterErrorHandlersIT` | Defeito de teste (baixo) | **Corrigido** (`CopyOnWriteArrayList`) |
| R3-07 | Sem backoff quando a **publicação na DLT** falha para erros classificados: o consumer giraria sem parar, abrindo uma transação por volta | Risco (médio) | **Corrigido**: pausa igual ao `max-interval` (30 s) antes de relançar; teste unitário novo |
| R3-08 | Testes de concorrência podiam falhar num runner lento por `lock_timeout` | Risco de teste (baixo) | **Corrigido**: os testes repetem o timeout de lock como o error handler faria (mesmo `eventId`); as asserções continuam sobre o estado final |
| R3-09 | Fiação do error handler implícita (um segundo `CommonErrorHandler` faria o Spring Boot voltar ao padrão, que descarta) | Risco (baixo) | **Coberto por teste**: `everyListenerContainerUsesTheDeadLetterErrorHandler` |
| R3-10 | `amountCents` de `payments.denied` não era comparado ao total reservado | Opinião / contrato | **Implementado**: valor ou moeda divergentes são erro semântico → DLT, nunca compensação; testes unitário e de integração |
| R3-11 | JDBC no lugar de JPA só justificado no `pom.xml` | Documentação | **Registrado** como nota de implementação no ADR-007 |
| R3-12 | O teste de reinício rebobina o grupo compartilhado: registros de outros testes na mesma partição são reprocessados | Risco de teste (baixo) | **Aceito e documentado**: a reentrega é absorvida pela Inbox; nenhum teste depende do contador global de duplicatas |
| R3-13 | Linha corrompida manualmente no banco seria classificada como `CONTRACT` (o defeito está no dado) | Risco (baixo) | **Aceito e documentado**: as `CHECK`s impedem esse estado; listado nas limitações |
| R3-14 | Headers da DLT carregam o stack trace (padrão do Spring Kafka) | Opinião | **Aceito e documentado** (tópico interno, dados de demonstração) |

## 6. Não executado nesta fase (e por quê)

| Item | Motivo | Quando |
|---|---|---|
| E2E-01/02/03 de ponta a ponta | O Payments e os consumidores do Orders são da Fase 4 | Fase 4 |
| `orders.confirmed` e `payments.denied` produzidos pelos serviços reais | Os produtores são da Fase 4; aqui os eventos vêm dos testes e do `kafka-console-producer` | Fase 4 |
| Reconciliação de reservas antigas e de INV-13, replay de DLT | Fase 5 por desenho (ADR-014) | Fase 5 |
| Métricas no Prometheus, traces e dashboards | Fase 6 | Fase 6 |
| Baseline de latência e de throughput no produto concorrido | Medida isolada só registrada como indicação (~103 ms); baseline formal na Fase 4 | Fase 4/5 |
| Execução no notebook pessoal | Não é requisito | — |
