# Evidências da Fase 4 — Payments Service e saga completa

> Execução real no ambiente de nuvem do Claude Code (Linux, Docker, JDK 21), sobre o branch `claude/phase-4-payments-saga`, criado a partir de `main` em [`2eb811a`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/2eb811a) (merge do #34). Nada aqui foi executado no notebook pessoal, que não é requisito.
> Arquitetura implementada: [payments-service.md](../../architecture/payments-service.md), [orders-service.md](../../architecture/orders-service.md) e [inventory-service.md](../../architecture/inventory-service.md). Cenários: [E2E_SCENARIOS.md](../E2E_SCENARIOS.md).

## 0. Pré-condições verificadas antes de começar

| Verificação | Resultado |
|---|---|
| `origin/main` | `2eb811a` (merge do [#34](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/34), 2026-12-14T22:41:15Z, com os 9 commits da Fase 3) |
| CI do PR #34 no head `971bf53` | Run [49411281626](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49411281626): os 4 jobs com *success* (build, integração, gitleaks e *Dependency review*) |
| CI de `main` em `2eb811a` | Push run [49411330138](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49411330138): build, integração e gitleaks com *success* |
| Branch padrão | `main` (API `default_branch=main`) |
| PRs abertos | Só o [#27](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/27) (código superado da Fase 2; fechamento recomendado, depende do responsável) |

## 1. Build e testes

Comando: `./mvnw -B clean verify` (6 módulos: compilação, Spotless, SpotBugs, testes unitários e de arquitetura, integração com Testcontainers, E2E com os jars reais e JaCoCo).

**Resultado final** (commit [`f2e94c8`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/f2e94c8), depois das correções da revisão independente; término 2026-12-15T00:11:15Z, 7min50s): **BUILD SUCCESS, 393 testes, 0 falhas e 0 ignorados**, SpotBugs com **0 achados** nos 4 módulos de produção, Spotless sem violações.

| Módulo | Unitários, contrato e arquitetura (Surefire) | Integração (Failsafe, Testcontainers) | Falhas | Cobertura de linhas (JaCoCo, informativa) |
|---|---|---|---|---|
| `messaging-support` | 62 | 47 | 0 | 89,4% (644/720); ramos 77,9% (sem mudança de código) |
| `orders-service` | 71 (+13) | 37 (+10) | 0 | 93,9% (718/765); ramos 73,3% |
| `inventory-service` | 59 | 51 (+1) | 0 | 95,0% (1002/1055); ramos 82,6% |
| `payments-service` | 32 (+29) | 25 (+16) | 0 | 87,8% (754/859); ramos 70,8% |
| `e2e-tests` (novo) | — | 9 | 0 | — (só código de teste) |
| **Total** | **224** | **169** | **0** | |

Baseline da Fase 3: 315 testes (182 + 133). A Fase 4 acrescentou **78 testes**. A cobertura do Orders caiu de 95,3% para 93,9% porque o código novo dos consumers tem ramos de erro (contrato, DLT) cobertos pelos testes de integração, mas não todos os ramos de log.

**Primeira execução completa** (antes das correções da revisão): os 4 módulos de serviço passaram inteiros; no `e2e-tests`, 7 de 9 testes passaram, incluindo E2E-01, 02 e 03. As 2 falhas eram corridas no próprio teste (F4-D03 e F4-D04).

### 1.1. Testes novos e o que provam

| Classe | Tipo | O que prova |
|---|---|---|
| `PaymentTest` (10) | Unitário | Máquina de estados do pagamento: decisão final exclusiva e nunca sobrescrita; `UNKNOWN` não é recusa; revisão manual só para `UNKNOWN` e limpa pela decisão; invariantes de um pagamento relido |
| `PaymentUseCasesTest` (12) | Unitário (fakes) | Consumer só grava `PENDING`; duplicata e mesmo fato com outro id; timeout → `UNKNOWN` sem evento e com backoff; reconciliação por consulta; *fencing* (`FENCED` e `CONTRADICTED`); falha de um item não segura o lote |
| `SimulatorProfileGuardTest` (2) | Unitário | Cenários de falha só sobem com o perfil `demo` ou `test` (D11) |
| `PaymentEventContractTest` (3) | Contrato | `payments.authorized` e `payments.denied` produzidos contra os JSON Schemas; fixtures de `inventory.reserved` aceitas pelo schema e pelo consumer |
| `PaymentFlowIT` (9) | Integração (MySQL e Kafka reais) | Aprovado, recusado, limite do cartão, resposta perdida (aprovação e recusa), provedor fora, duplicata, valor inconsistente na DLT, leitura por pedido |
| `PaymentWorkerIT` (7) | Integração | 4 workers concorrentes → nenhum pagamento processado duas vezes; crash depois da resposta do provedor → reconciliado sem segunda autorização; worker com lease vencido descartado; fila justa para `UNKNOWN`; lease vencido não chama o provedor; mesma chave com outro valor recusada; `CHECK`s |
| `OrderSagaUseCasesTest` (8), `OrderTest` (+6) | Unitário | Os 4 casos de uso (Inbox, lock, transição, outbox com causation); intercalações; anomalias para outro pagamento, outra reserva e reserva rejeitada |
| `OrderSagaEventsIT` (9) | Integração (MySQL e Kafka reais) | Os 4 consumers; `orders.confirmed` válido no schema e com `causationId`; duplicata sem efeito; liberação antes da recusa; eventos atrasados → `ANOMALY`; motivo `PRODUCT_UNAVAILABLE`; **eventos contraditórios concorrentes em 10 pedidos → exatamente um vence por pedido**; `stalled_since` preservado (inclusive alterado dentro da transação); DLT de contrato e semântica |
| `SagaFlowsIT` (4) | **E2E** (3 JVMs reais + MySQL, PostgreSQL e Kafka) | E2E-01, 02, 03 e 13 (seção 3) |
| `SagaResilienceIT` (5) | **E2E** | E2E-09 (6 compradores, 2 unidades), E2E-10 (resposta perdida, aprovada e recusada), provedor indisponível, E2E-07 (Payments parado com o evento já no Kafka) |
| `*FoundationIT` (atualizados) | Integração | Changesets novos; DLTs do Orders e do Payments; **Swagger `404` sem o perfil `demo`** (Orders e Inventory) |

## 2. Smoke test na stack Docker Compose

Comandos: `scripts/infra-down.sh --volumes`, `scripts/infra-up.sh core`, `scripts/start-services.sh` (perfil `demo` por padrão), `scripts/smoke-test.sh --with-services`. Resultado: **68/68** verificações (48 anteriores, menos 1 que deixou de fazer sentido, mais 21 da Fase 4). A contagem exclui a linha final "all smoke checks passed". Última execução: **2026-12-15T00:14Z**, com os jars do commit `f2e94c8` e **volumes recriados do zero**.

A verificação removida, "saldos `1/2/0` depois da reserva", era um retrato intermediário: com o Payments funcionando, a reserva é confirmada em seguida. Ela foi substituída por "saldos `1/0/2`" no fluxo A. A checagem da reserva passou a aceitar `RESERVED` ou `CONFIRMED`.

```text
[info] Saga end to end (Phase 4)
[ ok ] payments_db has the Phase 4 changesets (payments, attempts, simulated provider)
[ ok ] dead-letter topic inventory.insufficient-stock.orders-service.dlt has 1 partition
[ ok ] dead-letter topic inventory.released.orders-service.dlt has 1 partition
[ ok ] dead-letter topic payments.authorized.orders-service.dlt has 1 partition
[ ok ] dead-letter topic payments.denied.orders-service.dlt has 1 partition
[ ok ] dead-letter topic inventory.reserved.payments-service.dlt has 1 partition
[ ok ] unknown product: order CANCELLED (PRODUCT_UNAVAILABLE)
[ ok ] flow A: payment AUTHORIZED
[ ok ] flow A: order CONFIRMED
[ ok ] flow A: reservation CONFIRMED
[ ok ] flow A: balances available=1 reserved=0 sold=2
[ ok ] flow A: payments.authorized on Kafka
[ ok ] flow A: orders.confirmed on Kafka
[ ok ] flow B: order CANCELLED (INSUFFICIENT_STOCK)
[ ok ] flow B: no payment was created
[ ok ] flow C: payment DENIED (AMOUNT_LIMIT_EXCEEDED)
[ ok ] flow C: reservation RELEASED
[ ok ] flow C: order CANCELLED (PAYMENT_DENIED) after the release
[ ok ] flow C: balances back to available=3 reserved=0 sold=0
[ ok ] flow C: payments.denied on Kafka
[ ok ] flow C: inventory.released on Kafka
[ ok ] all smoke checks passed
```

## 3. Exemplos reais (para documentação e vídeo)

Capturados na stack Compose em 2026-12-15T00:14Z, logo depois do smoke. IDs são UUIDv7 reais da execução.

### 3.1. Fluxo A — do `POST` ao pedido confirmado

```text
$ curl -i -X POST http://localhost:8081/api/v1/orders -H 'Idempotency-Key: video-flow-a-0001' \
    -d '{"customerId":"demo-customer-001","productId":"01a2770d-1c99-741b-b788-8d3fba92e92b","quantity":2,"paymentType":"PIX"}'
HTTP/1.1 201
Location: /api/v1/orders/01a2770d-1cb3-7431-8ad2-dfde4e08b8d9
{"orderId":"01a2770d-1cb3-7431-8ad2-dfde4e08b8d9","status":"PENDING","createdAt":"2026-12-15T00:14:37.747422Z"}

$ curl http://localhost:8081/api/v1/orders/01a2770d-1cb3-7431-8ad2-dfde4e08b8d9
{"status":"CONFIRMED","totalAmountCents":25980,"currency":"BRL","updatedAt":"2026-12-15T00:14:39.209474Z", ...}

$ curl 'http://localhost:8083/api/v1/payments?orderId=01a2770d-1cb3-7431-8ad2-dfde4e08b8d9'
{"status":"AUTHORIZED","amountCents":25980,"attemptCount":1,
 "attempts":[{"attemptNumber":1,"operation":"AUTHORIZE","result":"AUTHORIZED",
              "startedAt":"2026-12-15T00:14:39.049047Z","finishedAt":"2026-12-15T00:14:39.055865Z"}], ...}

$ curl http://localhost:8082/api/v1/products/01a2770d-1c99-741b-b788-8d3fba92e92b/stock
{"available":3,"reserved":0,"sold":2,"updatedAt":"2026-12-15T00:14:39.252847Z"}
```

O `POST` responde `PENDING` (pedido aceito, não saga concluída). Do `POST` ao `CONFIRMED` visto pelo `GET` foram **~1,5 s** nesta medição única, dominada pelo *polling* do worker de pagamento (1 s) e dos relays. Não é baseline de desempenho.

### 3.2. A cadeia de eventos no Kafka (chave = `orderId`)

```text
{"eventType": "orders.created",      "eventId": "01a2770d-1cb7-…35f5", "causationId": null,                  "occurredAt": "…00:14:37.747422Z"}
{"eventType": "inventory.reserved",  "eventId": "01a2770d-1e9f-…9b95", "causationId": "01a2770d-1cb7-…35f5", "occurredAt": "…00:14:38.237969Z"}
{"eventType": "payments.authorized", "eventId": "01a2770d-21d0-…f698", "causationId": "01a2770d-1e9f-…9b95", "occurredAt": "…00:14:39.055865Z"}
{"eventType": "orders.confirmed",    "eventId": "01a2770d-226b-…70bf", "causationId": "01a2770d-21d0-…f698", "occurredAt": "…00:14:39.209474Z"}
```

Cada evento aponta para o que o causou: a coreografia, sem orquestrador, fica rastreável só pelos eventos.

### 3.3. Logs (INFO), um por passo

```text
00:14:38.240Z [inventory-service] orders.created …35f5 -> APPLIED reservation …bd0f RESERVED
00:14:38.647Z [payments-service]  inventory.reserved …9b95 -> APPLIED payment …22d0 PENDING
00:14:39.213Z [orders-service]    payments.authorized …f698 -> APPLIED order …b8d9 CONFIRMED
00:14:39.253Z [inventory-service] orders.confirmed …70bf -> APPLIED reservation …bd0f CONFIRMED
```

### 3.4. Fluxo C — pagamento recusado e compensação

`CREDIT_CARD` de 2 × R$ 600,00 (acima do limite de R$ 1.000,00 do provedor simulado):

```text
pedido:    {'status': 'CANCELLED', 'cancellationReason': 'PAYMENT_DENIED'}
pagamento: {'status': 'DENIED', 'denialReason': 'AMOUNT_LIMIT_EXCEEDED', 'amountCents': 120000} [('AUTHORIZE', 'DENIED')]
reserva:   {'status': 'RELEASED', 'totalAmountCents': 120000, 'releasedAt': '2026-12-15T00:15:35.543187Z'}
pedido cancelado em 00:15:35.862842Z: depois da liberação, nunca antes
```

### 3.5. Resposta do provedor perdida (perfil `demo`, `customerId` com `sim-timeout-`)

```text
AUTHORIZED [('AUTHORIZE', 'UNKNOWN',    'simulated timeout: the provider decided, the answer was lost'),
            ('RECONCILE', 'AUTHORIZED', 'reference sim-01a2770d-fbc5-77ed-b267-ed8da27ce499')]
```

A primeira tentativa não recebeu resposta: o pagamento ficou `UNKNOWN`, **não** `DENIED`, e nenhum evento saiu. Cerca de 5 s depois, a reconciliação consultou o provedor pela mesma chave, encontrou a aprovação já registrada e confirmou o pedido, **sem segunda cobrança**.

## 3.6. CI no GitHub Actions

| Run | Commit | Resultado |
|---|---|---|
| Push do branch [49425068542](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49425068542) | `6f11167` | Build com **falha real** do Spotless (comentário editado depois do último `spotless:apply`); corrigida no `f2e94c8` |
| Push do branch [49425382626](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49425382626) | `f2e94c8` | Attempt 1: POM pai não resolvido (429 do Maven Central). **Attempt 2: build, integração (393 testes, com o E2E em 1min41s) e gitleaks verdes** |
| PR [#35](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/35) [49426917991](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49426917991) | `f2e94c8` | **Os 4 jobs verdes**, incluindo o *Dependency review* (terminou às 00:22:55Z; o merge foi às 00:13:00Z) |
| Push de `main` [49426960539](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49426960539) | `cf248f0` (merge do #35) | Build falhou nas attempts 1 e 2: **HTTP 429** do Maven Central em todas as tentativas do POM pai; o log mostra "maven cache is not found". Integração não rodou; gitleaks verde |
| Push do branch [49428052638](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49428052638) | `67d1edd` (registro) | Build, integração e gitleaks verdes |

**Causa raiz do vermelho em `main`:** o `setup-java` com `cache: maven` indexa o repositório Maven local pelo hash de todos os `pom.xml`, sem *fallback*. A Fase 4 mudou os POMs, então todo run passou a começar com o cache frio e a baixar tudo do Maven Central, que limita a taxa por pool de IPs dos runners. Reexecutar não resolve enquanto o cache estiver frio. **Correção:** `actions/cache` em `~/.m2/repository` com `restore-keys` para o cache mais próximo (inclusive os salvos antes pelo `setup-java`), no PR de registro. Nenhuma verificação foi desligada.

## 4. Defeitos encontrados e corrigidos durante a fase

| ID | Defeito | Como foi encontrado | Correção | Teste de regressão |
|---|---|---|---|---|
| F4-D01 | 3 alertas `CT_CONSTRUCTOR_THROW` do SpotBugs nas classes `@Transactional` do Payments (construtores *fail-fast*) | `verify` do Payments | As 3 classes exatas entraram na exclusão já existente, com a mesma justificativa das Fases 2 e 3 (nenhuma exclusão genérica) | SpotBugs 0 |
| F4-D02 | A nova `CHECK` `ck_orders_denied_has_payment` passou a disparar antes da que o teste de INV-07 esperava: o *fixture* do teste gravava `payment_outcome = DENIED` sem `payment_id` | `OrderApiIT.checkConstraintsGuardTheInvariantsBelowTheDomain` falhou no `verify` | O *fixture* grava o pagamento junto com o desfecho, como o domínio faz; o teste ganhou asserções para as duas `CHECK`s novas | O mesmo teste |
| F4-D03 | E2E-13 lia os saldos logo depois do `CONFIRMED` do pedido; o Inventory ainda não tinha consumido `orders.confirmed` (`9/1/0` em vez de `9/0/1`) | `SagaFlowsIT` na primeira execução | Espera explícita pelos saldos (`awaitBalances`), em todos os testes E2E: é consistência eventual, não defeito | `SagaFlowsIT`, `SagaResilienceIT` |
| F4-D04 | E2E-07: a espera pela reserva abortava quando a linha ainda não existia (a asserção dentro do `until` lançava exceção) | `SagaResilienceIT` na primeira execução | `reservationStatus` devolve `null` enquanto não há decisão; a espera do status do pedido ignora erros transitórios | O mesmo teste |

## 5. Revisão independente e correções

Um revisor independente (agente separado, sem acesso às minhas conclusões) leu todo o código da fase com os requisitos aprovados. **Não encontrou defeito crítico nem alto.** Confirmou, lendo o código: nenhuma chamada ao provedor com transação aberta; claim com `SKIP LOCKED` e lease; finalização com *fencing* por `attempt_count`; chave do provedor = `paymentId`; `RECONCILE` consulta antes de reenviar; timeout só vira `UNKNOWN`; outbox na transação da decisão; Orders com Inbox, lock de linha e domínio decidindo; `PAYMENT_DENIED` só com `inventory.released`; Swagger e cenários do simulador desligados por padrão; domínio sem Spring, JPA ou Kafka.

| # | Achado | Classificação | Decisão |
|---|---|---|---|
| R4-01 | "Uma cobrança no provedor" era contada pela chave primária do simulador, então nunca passava de 1 | Defeito de teste (médio) | **Corrigido**: os testes também exigem **nenhuma cobrança órfã** (chave que não pertence a nenhum pagamento), que é o que uma segunda autorização com chave nova deixaria |
| R4-02 | O claim ordenava por `status`: um fluxo contínuo de `PENDING` deixaria `UNKNOWN` e tentativas abandonadas sem vez | Defeito (médio) | **Corrigido**: tentativas abandonadas primeiro; depois `PENDING` e `UNKNOWN` numa fila única por `next_attempt_at`. Teste `unknownPaymentsAreNotStarvedByAStreamOfNewOnes` |
| R4-03 | O lote compartilha um lease, mas é processado item a item: sem checar o lease antes de cada chamada, e uma exceção abortava o resto | Risco (médio) | **Corrigido**: item com lease vencido não chama o provedor (`LEASE_EXPIRED`); falha de um item não segura os outros e é relançada no fim do ciclo. Testes `anAttemptWhoseLeaseRanOutIsNotSentToTheProvider` e `anUnexpectedFailureOfOneAttemptDoesNotHoldBackTheRestOfTheBatch` |
| R4-04 | O E2E-03 exigia `payments.denied:APPLIED` no Orders, mas o desenho permite `inventory.released` chegar antes (então `NO_OP`) | Defeito de teste (médio) | **Corrigido**: aceita `APPLIED` ou `NO_OP` e espera as duas linhas da Inbox |
| R4-05 | Fato de pagamento para pedido cancelado por **reserva rejeitada** virava `NO_OP`, sem métrica de anomalia | Defeito (baixo) | **Corrigido**: vira `ANOMALY`; liberação de **outra** reserva também. Testes em `OrderTest` e `OrderSagaEventsIT` |
| R4-06 | `stalled_since` só não era sobrescrito por causa do lock; o teste não distinguia | Risco (baixo) | **Corrigido**: coluna `updatable = false`; teste novo muda a coluna **dentro** da transação depois da leitura e prova que o `UPDATE` não a toca |
| R4-07 | Sem barreira no banco contra sobrescrever decisão final | Defesa em profundidade (baixo) | **Corrigido**: `UPDATE ... WHERE attempt_count = ? AND status = 'PROCESSING'` (e o equivalente no claim) |
| R4-08 | Resposta atrasada que **contradiz** a decisão final era gravada só como `FENCED` | Observabilidade (baixo) | **Corrigido**: `CONTRADICTED`, com log ERROR e `saga.anomalies` no worker |
| R4-09 | `requires_manual_review` continuava `true` depois da decisão | Defeito (baixo) | **Corrigido**: a decisão limpa a marcação |
| R4-10 | O simulador devolvia a primeira decisão mesmo com outro valor para a mesma chave | Defeito (baixo) | **Corrigido**: recusa, como um provedor real |
| R4-11 | Cenários de falha ligáveis por propriedade fora dos perfis `demo` e `test` | Segurança (baixo) | **Corrigido**: o serviço não sobe nesse caso (`SimulatorProfileGuardTest`) |
| R4-12 | Harness E2E: processos e containers vivos depois de falha no start; jar escolhido por padrão de nome; logs acumulados; verificação trivial no E2E-07; espera sem tolerância a erro transitório | Robustez de teste (baixo) | **Corrigido**: limpeza no start com falha; jar exato da versão do build (`saga.version`); log novo por execução; E2E-07 prova que `inventory.reserved` já estava no Kafka; espera tolerante |
| R4-13 | Invariante quebrada ao reler um pagamento do banco era classificada como erro de contrato (DLT imediata) | Risco (baixo) | **Corrigido**: estado corrompido lança `IllegalStateException`, tratada como erro técnico |

## 6. Não executado nesta fase (e por quê)

| Item | Motivo | Quando |
|---|---|---|
| Matar um serviço **no meio** de uma transação (E2E-07 completo), banco fora durante a saga (E2E-12), compensação indisponível (E2E-11), falha ao publicar a compensação (E2E-18) | Injeção de falhas é escopo da Fase 5 (Reliability); a Fase 4 cobre a parada limpa e os crashes simulados no worker | Fase 5 |
| Reconciliação do Orders (`stalled_since`) e do Inventory; painel e runbook de `UNKNOWN` em revisão manual; replay das DLTs | Fase 5 por desenho (ADR-014) | Fase 5 |
| Métricas no Prometheus, traces e dashboards | Fase 6 | Fase 6 |
| Baseline de latência da saga (p50/p95) | Só uma medição isolada (~1,5 s, seção 3.1); baseline formal precisa de carga controlada | Fase 5/7 |
| Execução no notebook pessoal | Não é requisito | — |

