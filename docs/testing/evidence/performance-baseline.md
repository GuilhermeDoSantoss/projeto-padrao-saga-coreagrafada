# Baseline de performance

> Medições reais da stack completa (três serviços, Kafka, MySQL e PostgreSQL), feitas na revisão final (PR 2, 2026-12-15) no ambiente de nuvem do Claude Code. **É o baseline de uma máquina, não a capacidade de produção.** Os números só são comparáveis entre si, porque saíram do mesmo ambiente, com o mesmo método e na mesma sessão.

## 1. Método

**Ferramentas.**
- **Carga HTTP:** `grafana/k6:2.4.0`, executor `constant-arrival-rate`. A taxa é fixa e independente da latência, então uma fila no sistema aparece como fila e não como redução da carga.
  - Script: [`scripts/benchmark/saga-load.js`](../../../scripts/benchmark/saga-load.js). Cada pedido usa uma `Idempotency-Key` única.
- **Medição:** [`scripts/benchmark/run-benchmark.py`](../../../scripts/benchmark/run-benchmark.py), só com a biblioteca padrão do Python.
  - Lê o `/actuator/prometheus` de cada serviço **antes e depois** da execução. Os quantis vêm da diferença dos histogramas, com a mesma interpolação do `histogram_quantile` do PromQL. Assim, cada número cobre exatamente a janela da execução, sem depender do intervalo de coleta do Prometheus.
  - Os *gauges* (backlog e idade do outbox, *lag*, conexões Hikari, CPU, heap) são amostrados a cada segundo, durante a carga e até as sagas terminarem.
  - CPU e memória dos contêineres vêm do `docker stats`; o RSS das JVMs vem do `/proc`.
  - Resultados brutos: [`docs/testing/evidence/benchmark/`](benchmark/), um JSON por cenário.

**Procedimento.**
1. Stack recriada com volumes novos e perfis `demo,observability` (amostragem de traces 100%, exportação OTLP ligada).
2. Aquecimento descartado: 5 pedidos/s por 30 s, para a JIT e os *pools*.
3. Cenários em sequência, com 10 s de pausa entre eles. Cada um cria os próprios produtos, para não herdar estado.
4. Uma execução termina quando **todas** as sagas aceitas chegam a um estado final (`saga_duration_seconds_count`), com limite de 5 min. "Drenagem" é o tempo entre o fim da carga e esse momento.
5. A bateria completa rodou três vezes na mesma sessão:
   - **(a)** antes da correção do worker de pagamento: arquivos `*--before-worker-fix.json`;
   - **(b)** depois dela, ainda com o defeito do *gauge* de idade do outbox: valores citados na seção 3;
   - **(c)** com o código final desta entrega: arquivos sem sufixo, usados nas tabelas da seção 2.

   A diferença entre (b) e (c) dá uma ideia da variação entre execuções.

**Reproduzir:**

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
ORDERS_METRICS_URL=http://172.17.0.1:9081/actuator/prometheus INVENTORY_METRICS_URL=http://172.17.0.1:9082/actuator/prometheus PAYMENTS_METRICS_URL=http://172.17.0.1:9083/actuator/prometheus python3 scripts/benchmark/run-benchmark.py moderate
```

No Linux, as portas de gerenciamento escutam no *gateway* da bridge do Docker (`172.17.0.1` neste ambiente; `scripts/lib.sh` → `management_address`). Use `--list` para ver os cenários.

**Ambiente medido.**

| Item | Valor |
|---|---|
| CPU e memória | 4 vCPUs, 15 GiB (contêiner de nuvem compartilhado; sem isolamento de CPU) |
| Runtime | OpenJDK 21.0.13.1, Docker 29.9.3 |
| Infraestrutura | MySQL 8.4.13, PostgreSQL 18.7, Kafka 4.3.2 (1 broker, KRaft), mais o perfil `observability` (Collector, Jaeger, Loki, Prometheus, Grafana) na mesma máquina |
| Serviços | `*.jar` de `./mvnw -DskipTests package`, sem *flags* de JVM, pool Hikari de 5 conexões por serviço |
| Gerador de carga | k6 na mesma máquina (`--network host`) |

Tudo divide as mesmas 4 vCPUs: gerador, três JVMs, três bancos, broker e observabilidade. As latências incluem essa contenção.

**Cenários (definidos antes da execução).**

| Cenário | Taxa | Duração | Produtos | Estoque por produto | O que mede |
|---|---|---|---|---|---|
| `light` | 5/s | 60 s | 20 | 10.000 | Latência sem fila |
| `moderate` | 20/s | 60 s | 20 | 10.000 | Carga moderada, pagamentos autorizados |
| `hot-product` | 20/s | 60 s | **1** | 100.000 | Contenção no *lock* da linha de estoque (R-01) |
| `many-products` | 20/s | 60 s | 200 | 1.000 | Muitos produtos diferentes |
| `denied` | 10/s | 60 s | 20 | 10.000 | Pagamentos recusados, compensação (liberação do estoque) |
| `insufficient-stock` | 10/s | 60 s | 20 | **0** | Rejeição e cancelamento, sem pagamento |
| `kafka-outage` | 10/s | 90 s | 20 | 10.000 | Kafka congelado (`docker pause`) de 20 s a 50 s: backlog do outbox e retomada |

## 2. Resultados com o código final (bateria c)

Nenhuma requisição recusada e nenhuma iteração descartada pelo k6 em nenhum cenário. Todas as sagas aceitas terminaram.

**Vazão e latência HTTP** (`POST /api/v1/orders`; cliente medido pelo k6, servidor pelo histograma `http_server_requests_seconds`).

| Cenário | Pedidos aceitos | Vazão (pedidos/s) | Cliente p50 / p95 / p99 (ms) | Servidor p50 / p95 / p99 (ms) |
|---|---|---|---|---|
| `light` | 300 | 4,98 | 12,6 / 22,7 / 36,2 | 11,3 / 21,4 / 36,4 |
| `moderate` | 1.200 | 19,93 | 7,4 / 14,1 / 18,5 | 6,8 / 12,8 / 17,2 |
| `hot-product` | 1.201 | 19,94 | 7,3 / 13,3 / 18,0 | 6,7 / 12,3 / 16,8 |
| `many-products` | 1.200 | 19,93 | 6,8 / 12,4 / 17,3 | 6,3 / 11,4 / 15,8 |
| `denied` | 601 | 9,98 | 7,2 / 12,8 / 16,1 | 6,7 / 11,5 / 15,7 |
| `insufficient-stock` | 601 | 9,97 | 7,2 / 11,8 / 15,2 | 6,6 / 11,0 / 14,7 |
| `kafka-outage` | 900 | 9,97 | 7,1 / 11,9 / 16,3 | 6,6 / 10,9 / 15,4 |

A latência HTTP não depende do Kafka: com o broker congelado, o `POST` continua em p99 de 16 ms, porque grava o pedido e o evento na mesma transação local e responde (outbox, ADR-005). A carga leve ficou mais lenta que as outras. A explicação provável é ter sido a primeira depois do aquecimento, com a JIT menos aquecida.

**Duração da saga** (`saga_duration_seconds`, do pedido gravado ao estado final).

| Cenário | Desfecho | Sagas | p50 | p95 | p99 | Drenagem após a carga |
|---|---|---|---|---|---|---|
| `light` | `CONFIRMED` | 300 | 1,45 s | 2,06 s | 2,35 s | 2,1 s |
| `moderate` | `CONFIRMED` | 1.200 | 1,52 s | 2,14 s | 2,43 s | 2,0 s |
| `hot-product` | `CONFIRMED` | 1.201 | 1,49 s | 2,11 s | 2,41 s | 2,0 s |
| `many-products` | `CONFIRMED` | 1.200 | 1,50 s | 2,13 s | 2,43 s | 2,0 s |
| `denied` | `CANCELLED_PAYMENT_DENIED` (com compensação) | 601 | 1,50 s | 2,20 s | 2,44 s | 2,1 s |
| `insufficient-stock` | `CANCELLED_INSUFFICIENT_STOCK` | 601 | 0,58 s | 0,89 s | 0,98 s | 1,0 s |
| `kafka-outage` | `CONFIRMED` | 900 | 1,73 s | 28,89 s | 33,13 s | 2,1 s |

**Onde o tempo da saga é gasto.** Os passos locais são rápidos: no `moderate`, o p95 é 11 ms em `order.create`, 5,7 ms em `stock.reserve`, 5,1 ms em `stock.confirm`, 5,9 ms em `payment.request` e 3,1 ms no provedor simulado. Quase todo o tempo é espera planejada:
- cada salto pelo outbox espera o *poll* do relay (500 ms), com p50 de ~0,3 s e p95 de ~0,5 s **por salto**;
- uma saga confirmada faz 4 publicações em sequência (`orders.created`, `inventory.reserved`, `payments.authorized`, `orders.confirmed`);
- há ainda o *poll* de 1 s do worker de pagamento.

Isso explica os ~1,5 s de p50. A rejeição por estoque tem só 2 saltos e não passa pelo worker: 0,58 s. Reduzir esses intervalos trocaria latência por consultas ao banco; não há motivo para isso com os SLOs atuais.

**Atraso de publicação do outbox** (`saga_outbox_publish_delay_seconds`, do commit ao *ack* do broker).

| Cenário | Orders p50 / p95 / p99 | Inventory p50 / p95 / p99 | Payments p50 / p95 / p99 |
|---|---|---|---|
| `moderate` | 325 / 551 / 612 ms | 296 / 507 / 531 ms | 291 / 523 / 593 ms |
| `kafka-outage` | 372 ms / **22,2 s** / 30,1 s | 241 / 505 / 531 ms | 318 / 533 / 656 ms |

**Kafka indisponível e retomada (`kafka-outage`).** O broker ficou congelado por 30 s, com 10 pedidos/s chegando.
- **Durante o congelamento:** nenhum pedido falhou, porque a API só depende do MySQL. O outbox do Orders acumulou até **236** eventos, e a idade do mais antigo chegou a 23 s no *gauge*.
- **Depois:** todas as 900 sagas aceitas chegaram ao estado final **42 s** depois do descongelamento; nenhuma se perdeu. O *lag* máximo do Inventory foi 83 registros.
- **Por que 42 s, e não ~0 s (hipótese, não medida separadamente):** depois de um `docker pause`, os clientes Kafka precisam perceber as conexões presas e reconectar. O provável é que esse tempo domine, e não o volume a drenar (236 eventos drenam em segundos).

**Contenção no produto concorrido.** Com todos os pedidos no **mesmo** produto (`hot-product`, *lock* pessimista da linha de estoque), o resultado ficou igual ao de 200 produtos diferentes: saga p95 2,11 s contra 2,13 s, `stock.reserve` p95 6,1 ms contra 5,0 ms. A 20 pedidos/s, o *lock* não é gargalo (R-01 continua um limite teórico, não observado nesta carga).

**Recursos** (máximo das amostras de 1 s; a CPU do processo é a fração das 4 vCPUs).

| Recurso | Orders | Inventory | Payments |
|---|---|---|---|
| CPU do processo (máx., `moderate`) | 14,5% | 13,3% | 8,7% |
| Heap usado (máx., `moderate`) | 84 MiB | 61 MiB | 62 MiB |
| RSS da JVM (fim do `moderate`) | 472 MiB | 392 MiB | 388 MiB |
| Conexões Hikari ativas, máximo de todos os cenários (pool de 5) | 2 | 2 | 2 |
| Threads esperando conexão (máx.) | 0 | 0 | 0 |

Na variante com amostragem de 10% (seção 4), uma única amostra registrou 3 conexões ativas e 1 *thread* esperando no Orders.

Contêineres no fim do `moderate`: MySQL 251 MiB, PostgreSQL 74 MiB, Kafka 565 MiB. Os percentuais de CPU do `docker stats` são uma única leitura e não foram usados como medida.

**Backlog e *lag* em regime.** No `moderate`, o backlog do outbox ficou em até 7 eventos no Orders, 12 no Inventory e 21 no Payments (média de 4, 10 e 15: o que está entre dois *polls*). O *lag* máximo foi de 3 registros. No `many-products`, o *lag* chegou a 22 registros no Orders. Fora do `kafka-outage`, a idade do evento pendente mais antigo ficou em 0 s em todas as medições.

## 3. Defeitos encontrados pela medição

**1. O worker de pagamento limitava a saga a ~10 pagamentos/s** (corrigido em `16a52b4`).

Cada `poll()` processava um lote de 10 e esperava 1 s. A 20 pedidos/s, os pagamentos `PENDING` acumulavam durante toda a carga, com todos os passos rápidos e *lag* 0. Agora, um lote cheio é seguido de outro na hora, até 50 por `poll` (como o relay do outbox). `PaymentWorkerTest` falhava antes.

| Cenário | Saga p50 / p95 antes (a) | Depois (b) | Código final (c) | Drenagem a → c |
|---|---|---|---|---|
| `moderate` | 35,5 s / 65,8 s | 1,53 s / 2,15 s | 1,52 s / 2,14 s | 69,9 s → 2,0 s |
| `hot-product` | 35,7 s / 66,2 s | 1,50 s / 2,19 s | 1,49 s / 2,11 s | 70,8 s → 2,0 s |
| `many-products` | 34,3 s / 64,7 s | 1,47 s / 2,10 s | 1,50 s / 2,13 s | 68,7 s → 2,0 s |
| `denied` | 3,40 s / 5,39 s | 1,74 s / 2,39 s | 1,50 s / 2,20 s | 5,1 s → 2,1 s |
| `light` | 1,32 s / 1,97 s | 1,37 s / 1,94 s | 1,45 s / 2,06 s | 2,1 s → 2,1 s |
| `insufficient-stock` (sem pagamento) | 0,56 s / 0,89 s | 0,61 s / 0,95 s | 0,58 s / 0,89 s | 1,0 s → 1,0 s |
| `kafka-outage`: recuperação depois do descongelamento | 76,2 s | 41,2 s | 42,2 s | — |

`light` e `insufficient-stock` não mudaram: abaixo de 10 pagamentos/s, ou sem pagamento, o worker não era o limite. A variação entre (b) e (c) ficou dentro de ~0,25 s no p50.

**2. A idade do outbox era recalculada no *scrape*** (corrigido em `67fe4ec`).

O *gauge* subia até ~29 s com o atraso real de publicação em 0,5 s (bateria b), e isso alimentava o alerta `OutboxEventsWaiting`. Depois da correção, ele fica em 0 s em regime e mostra 20 s a 23 s durante o congelamento de 30 s (bateria c). `OutboxMaintenanceJobTest` falhava antes (esperava 2 s, era 27 s).

## 4. Impacto da instrumentação

O cenário `moderate` rodou mais duas vezes, cada uma depois de reiniciar os serviços e de um aquecimento de 30 s:

| Variante | Saga p50 / p95 | HTTP servidor p50 / p95 / p99 | RSS Orders / Inventory / Payments |
|---|---|---|---|
| Referência: perfis `demo,observability`, amostragem 100%, exportação OTLP | 1,52 s / 2,14 s | 6,8 / 12,8 / 17,2 ms | 472 / 392 / 388 MiB |
| Amostragem 10% (`MANAGEMENT_TRACING_SAMPLING_PROBABILITY=0.1`) | 1,64 s / 2,37 s | 10,5 / 22,4 / 32,2 ms | 457 / 369 / 366 MiB |
| Sem exportação de telemetria (perfil `demo`, amostragem padrão de 10%) | 1,61 s / 2,32 s | 9,1 / 19,2 / 27,3 ms | 470 / 366 / 351 MiB |

**Conclusão: o custo da instrumentação ficou abaixo do que este ambiente consegue medir.** As duas variantes com menos telemetria saíram *mais lentas* que a referência, o que não faz sentido como efeito da telemetria. A explicação provável é a ordem de execução: cada variante rodou logo depois de um reinício, com a JIT menos aquecida que a referência, que veio depois do aquecimento e do `light`. Não se pode afirmar ganho em reduzir a amostragem. A diferença de memória (de 2 a 37 MiB de RSS por serviço com a exportação ligada) é coerente com os *buffers* do SDK, mas é uma única leitura. Uma medição conclusiva exigiria máquina dedicada e execuções alternadas.

## 5. Partida a frio

O aquecimento da bateria (c), logo depois de reiniciar os três serviços, teve saga p50 de **13,2 s** e p95 de **26,8 s**, contra ~1,5 s em regime. Na partida, os consumidores entram nos grupos e esperam a atribuição de partições (*rebalance*) antes de processar, e a JIT ainda não otimizou o código. Por isso o aquecimento é descartado. Numa operação real, isso significa que um *deploy* atrasa as sagas em andamento por dezenas de segundos, sem perder nenhuma (os eventos esperam no Kafka e no outbox).

## 6. Limites e o que não foi medido

- **Uma máquina compartilhada:** gerador, serviços, bancos, broker e observabilidade dividem 4 vCPUs. Os números não são capacidade de produção nem se comparam com medições de outro ambiente.
- **Taxa máxima:** a carga foi até 20 pedidos/s. Não houve teste de ruptura; o ponto de saturação não foi procurado.
- **Uma instância por serviço** e Kafka com 1 broker. O escalonamento horizontal (3 partições por tópico) não foi exercitado sob carga.
- **Provedor de pagamento simulado**, com latência de ~1,5 ms. Um provedor real acrescentaria a própria latência ao passo de pagamento.
- **Execuções únicas por cenário em cada bateria.** A variação entre as baterias (b) e (c) aparece na seção 3.

