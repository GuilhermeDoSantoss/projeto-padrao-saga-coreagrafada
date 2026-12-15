# Roteiros de apresentação — Saga Commerce

> Dois roteiros: um curto, para entrevistas e recrutadores, e um técnico, para o portfólio. Os dois usam só o que existe e foi verificado: comandos executados na stack local, capturas reais e testes com resultado registrado. O vídeo de 5 minutos, renderizado a partir de dados reais e pronto para a narração, está em [video/](video/README.md).

## Antes de gravar

**1. Subir a stack com a observabilidade e verificar.**

```bash
scripts/infra-up.sh core observability
```

```bash
./mvnw -DskipTests package
```

```bash
SPRING_PROFILES_ACTIVE=demo,observability scripts/start-services.sh
```

```bash
scripts/smoke-test.sh --with-services && scripts/observability-smoke.sh
```

**2. Deixar abertos:**
- um terminal na raiz do repositório;
- Jaeger em `http://localhost:16686`;
- Grafana em `http://localhost:3000` (dashboards *Saga Overview* e *Kafka & Messaging*; Explore com o Loki);
- o diagrama de arquitetura do README.

**3. Gerar dados recentes para os dashboards:** rode `scripts/demo-saga-flows.sh` uma vez antes de gravar.

**O que não afirmar:**
- O projeto não está "pronto para produção": não há autenticação, o Kafka tem um broker só e o pagamento é simulado.
- Os números de performance são de **uma máquina de 4 vCPUs** compartilhada com bancos, Kafka e observabilidade; não são capacidade.
- Os SLOs são **candidatos**, ainda não calibrados com tráfego real.
- O sistema não tem *exactly-once* distribuído: tem entrega *at-least-once* com efeitos idempotentes.

---

## Roteiro A — apresentação curta (3 a 4 min)

Para entrevistas técnicas e recrutadores. Uma ideia por tela, sem entrar em código.

| Tempo | Tela | Narração (resumo) | Evidência que aparece |
|---|---|---|---|
| 0:00–0:25 | README: banner e "Em 30 segundos" | "Um pedido de e-commerce depende de estoque e pagamento, que pertencem a serviços diferentes, cada um com o seu banco. Não existe transação global. O Saga Commerce mostra como manter a consistência mesmo assim." | Banner |
| 0:25–1:00 | Diagrama de arquitetura | "Três microsserviços Java 21 com Spring Boot. Eles só conversam por eventos no Kafka, sem orquestrador central. Cada um tem o próprio banco: MySQL para pedidos e pagamentos, PostgreSQL para o estoque." | `docs/assets/architecture.svg` |
| 1:00–1:45 | Terminal: `scripts/demo-saga-flows.sh` | "Três pedidos, três desfechos: aprovado; sem estoque, sem nenhuma cobrança; e pagamento recusado, em que o estoque volta. Esse último é a compensação da saga." | Saída do script: pedido, reserva, pagamento e saldo antes e depois |
| 1:45–2:25 | README: confiabilidade | "Dois problemas clássicos. Perder um evento entre o banco e o broker: o Transactional Outbox grava o evento na mesma transação. Processar duas vezes a mesma mensagem: a Inbox guarda o id de cada evento. E uma falha longa estaciona a mensagem numa DLT, recuperada por um replay auditado." | Diagrama de confiabilidade |
| 2:25–3:05 | Jaeger: trace do pedido aprovado | "Um pedido, um trace, atravessando os três serviços e o Kafka. Dá para ver onde o tempo é gasto." | `docs/assets/img/jaeger-trace-confirmed.png` ou o trace ao vivo |
| 3:05–3:40 | README: testes e evidências | "550 testes automatizados, com bancos e Kafka reais nos testes de integração, 19 cenários de falha de ponta a ponta, CI com quatro checks obrigatórios e um benchmark que achou e corrigiu um gargalo real." | Tabela de testes; performance-baseline.md |
| 3:40–4:00 | Roadmap | "O que está validado, o que está em aperfeiçoamento e o que está planejado, sem percentuais inventados." | `docs/assets/roadmap.svg` |

**Mensagem final:** consistência entre microsserviços não vem de mágica: vem de transações locais, eventos, idempotência e compensações, e de testes que provam cada uma dessas peças.

---

## Roteiro B — apresentação técnica (10 a 15 min)

Para portfólio e conversas com Tech Leads. Cada bloco aponta a classe, o teste e a evidência.

### 1. O problema e a escolha da coreografia (0:00–1:30)

- **Requisito:** confirmar só com estoque reservado e pagamento autorizado; sem transação ACID entre três bancos. Riscos: *overselling*, cobrança duplicada, pedido cancelado com estoque preso, evento perdido.
- **Por que saga coreografada:** cada serviço reage a fatos, sem um coordenador que vire ponto único de acoplamento ([ADR-001](../adr/ADR-001-choreographed-saga.md)).
- **Trade-off:** o fluxo fica distribuído pelos serviços e é mais difícil de visualizar. A resposta do projeto é a observabilidade (bloco 8).
- **Quando escolher orquestração:** muitos passos, fluxo que muda com frequência, necessidade de um ponto único de estado. Aqui são três participantes e um fluxo estável.
- **Honestidade de produto:** para um e-commerce deste porte, um monólito modular seria mais simples; a complexidade é intencional, para demonstrar o problema.

### 2. Arquitetura e DDD (1:30–3:00)

- Diagrama de arquitetura: três *bounded contexts*, banco por serviço, sete tópicos com chave `orderId` (ordem por pedido dentro de cada tópico).
- Hexagonal igual nos três: `domain` em Java puro (`Order`, `StockReservation`, `Payment`), `application` com casos de uso e portas, `infrastructure` com adaptadores. As regras são testadas: `HexagonalArchitectureTest`.
- O módulo compartilhado `messaging-support` só tem infraestrutura, sem domínio: outbox, inbox, envelope e DLT (decisão D4, ArchUnit).

### 3. Pedido aprovado, passo a passo (3:00–5:00)

Tela: diagrama A do README e, em paralelo, o trace no Jaeger.

1. `OrderController` → `PlaceOrderUseCase`: numa transação, a `Idempotency-Key`, o pedido `PENDING` e o evento no outbox (`OutboxWriter`). Resposta `201`: pedido **aceito**, não saga concluída.
2. `OutboxRelay`: *claim* com `FOR UPDATE SKIP LOCKED`, *lease* e publicação fora da transação. Só marca `SENT` depois do *ack* do broker (*fencing*).
3. `InventoryEventListeners` → `ReserveStockUseCase`: Inbox (`JdbcInbox`) como primeira gravação, *lock* da linha de estoque, `ReservationPolicy` decide, reserva `RESERVED` e `inventory.reserved` no outbox.
4. `PaymentEventListeners` → `RequestPaymentUseCase` registra o pagamento; `ProcessPaymentsUseCase` chama o provedor **fora** da transação, com chave idempotente estável.
5. `payments.authorized` → `Order` vai a `CONFIRMED` → `orders.confirmed` → `ConfirmStockReservationUseCase` move de reservado para vendido.

Evidência: `SagaFlowsIT` (E2E-01) e o trace de 20 spans em 3 serviços.

### 4. Sem estoque e pagamento recusado (5:00–6:30)

- **Sem estoque:** a decisão `REJECTED` fica gravada com `UNIQUE(order_id)`, então um reprocessamento posterior não reserva estoque para um pedido já cancelado. Nenhum pagamento é criado.
- **Recusa:** `payments.denied` vai para dois consumidores. O Inventory libera (`ReleaseStockReservationUseCase`, uma única vez); o Orders passa a `CANCELLATION_PENDING` e só cancela com o `inventory.released`. Se a liberação chegar antes, o pedido vai direto a `CANCELLED`, e o evento atrasado não tem efeito.
- **Invariantes** no domínio e no banco: um pedido não fica `CANCELLATION_PENDING` sem o pagamento recusado e a reserva (INV-14), nem confirmado sem pagamento autorizado (INV-06).
- Demonstração: `scripts/demo-saga-flows.sh` (saldos antes e depois).

### 5. Concorrência e idempotência (6:30–7:45)

- **Estoque:** `SELECT … FOR UPDATE` e ordem fixa dos *locks*; testes com 12 pedidos simultâneos pelo último item e 20 compradores para um produto escasso, sem *overselling* (`StockConcurrencyIT`).
- **HTTP:** a mesma chave devolve o mesmo pedido; a mesma chave com outro corpo responde 409; 10 requisições concorrentes geram 1 pedido.
- **Mensagens:** a Inbox descarta duplicatas. O teste reconsome tudo nos 8 *consumer groups*, com e sem a Inbox, para provar que é ela quem segura.

### 6. Pagamento `UNKNOWN` (7:45–8:45)

- Um *timeout* não é uma recusa: o pagamento vira `UNKNOWN` e é consultado de novo com a **mesma chave**. Nunca há segunda autorização.
- Um pagamento autorizado com outro valor nunca é aceito; vai para revisão manual.
- A reconciliação (`ReconcilePaymentsUseCase`) só diagnostica: confere decisões com o provedor e acusa divergências, sem cobrar ou compensar sozinha.
- Evidência: `SagaResilienceIT` (E2E-10, resposta perdida reconciliada sem segunda cobrança).

### 7. Falha prolongada, DLT e replay (8:45–10:30)

Tela: terminal com `scripts/demo-long-outage.sh` (congela o PostgreSQL por ~2 min).

- **Retry:** 8 entregas com *backoff*, cerca de 91 s **só de espera**. O tempo real até a DLT é maior, porque cada tentativa espera o *timeout* do banco (147 s a 171 s nas execuções registradas).
- **DLT:** `DeadLetterErrorHandlers` estaciona o registro com a categoria do erro. Contrato inválido vai direto, sem retry.
- **O banco voltar não reprocessa nada.** O operador usa o `ops-cli`: lista, confere a causa, faz o replay com motivo e auditoria (`DltReplayer`, `ReplayPolicy`). Só erros técnicos, no máximo 3 vezes, e só para o tópico de origem. O mesmo `eventId` volta, e a Inbox garante um único efeito.
- Decisão: [ADR-017](../adr/ADR-017-dlt-replay-operations.md). Alertas: `DeadLetterNewArrivals` disparou na stack real ([slos.md](../operations/slos.md#5-validação)).

### 8. Observabilidade (10:30–12:30)

Siga o [roteiro de telas da observabilidade](../operations/observability-demo-script.md):

1. **Jaeger:** o trace do pedido; o contexto foi gravado na linha do outbox e continuou pelo cabeçalho Kafka (`MessageTracing`). Por isso o *relay* em outra thread não quebra o trace.
2. **Loki:** os logs do mesmo pedido pelo `trace_id`, com `orderId` e `eventId` em cada linha.
3. **Grafana:** duração da saga p50/p95, backlog e idade do outbox, *lag* dos consumidores e DLTs, sem nenhum identificador como *label*.
4. **Alertas:** SLIs e alertas de *burn rate*; com o Kafka parado, `OutboxEventsWaiting` disparou e resolveu sozinho quando o broker voltou.

### 9. Qualidade, segurança e performance (12:30–14:00)

- **550 testes** no gate do commit `ba06cf6` (330 unitários e de arquitetura, 196 de integração com Testcontainers, 24 E2E); 19 de 20 cenários de falha validados.
- **Gates:** SpotBugs, Spotless, ArchUnit, gitleaks, scanner OSV, Dependency review; CI com 4 checks obrigatórios.
- **Segurança:** API em loopback, Actuator numa porta separada, limite de corpo, privilégios de banco explícitos, replay restrito ao tópico de origem ([revisão](../testing/evidence/final-review-pr2.md)).
- **Performance:** a 20 pedidos/s, saga p95 de ~2,1 s. A medição achou o worker de pagamento limitando a ~10 pagamentos/s (p95 de 66 s) e a correção foi medida antes e depois ([performance-baseline.md](../testing/evidence/performance-baseline.md)).

### 10. Fechamento (14:00–15:00)

- O que fica: transações locais, outbox, inbox, compensações, reconciliação e observabilidade, cada uma com teste e evidência.
- O que falta: licença, gravação do vídeo e os itens planejados do roadmap.
- Próximo projeto: a mesma saga **orquestrada**, para comparar acoplamento, visibilidade do fluxo e custo de mudança.

---

## Sequência de demonstração verificada

Executada na stack local em 15/12/2026, com os perfis `demo,observability`:

| Passo | Comando ou tela | Resultado observado |
|---|---|---|
| Três desfechos | `scripts/demo-saga-flows.sh` | A: `CONFIRMED` / `CONFIRMED` / `AUTHORIZED`; B: `CANCELLED` / `REJECTED` / sem pagamento; C: `CANCELLED` / `RELEASED` / `DENIED`; saldo de 3 → `available` 2, `sold` 1 |
| Pedido manual | passo 7 do README (`curl`) | `"CONFIRMED"` em 3 s |
| Health pela porta de gerenciamento | `source scripts/lib.sh && curl -s "$(management_url orders-service /actuator/health)"` | `UP`, com `db`, `kafkaBroker`, `kafkaTopics` e `outboxRelay` |
| Falha prolongada | `scripts/demo-long-outage.sh` | Registrado nas evidências de confiabilidade: DLT em 147 s a 171 s, nada reprocessado sozinho, replay auditado → `CONFIRMED` |
| Traces, logs e dashboards | [observability-demo-script.md](../operations/observability-demo-script.md) | Capturas reais em [docs/testing/evidence/img](../testing/evidence/img/) |

## Material visual

| Material | Arquivo |
|---|---|
| Banner, arquitetura e roadmap (SVG; roadmap também em PNG 2×) | [docs/assets](../assets/) |
| Capturas reais recortadas para o README | [docs/assets/img](../assets/img/) |
| Capturas originais (Jaeger, Loki, Grafana, Prometheus) | [docs/testing/evidence/img](../testing/evidence/img/) |
| Diagramas editáveis (Mermaid) | [diagrams.md](../architecture/diagrams.md) |
