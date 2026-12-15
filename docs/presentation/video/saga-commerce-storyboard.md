# Storyboard — Saga Commerce em 5 minutos

> Vídeo de 5min05s, 1920 × 1080, 30 FPS, H.264, sem narração (faixa de áudio silenciosa pronta para ser trocada pela sua voz). Cada cena indica o que aparece, o que é **real** e o que é **ilustrativo**. Os dados reais vêm de uma execução na stack local em 15/12/2026 (commit `bada129`), guardada em [`data/`](data/) e nas capturas de [`img/`](img/).

Um selo no topo de cada trecho diz ao espectador o tipo de material: *Execução real*, *Simulação visual*, *Animação com dados reais*, *Captura real* ou *Resultados registrados*.

## Cena 1 — Introdução (00:00–00:35)

| Tempo | Na tela | Origem |
|---|---|---|
| 00:00–00:12 | Logo (três serviços ligados por eventos), título "Saga Commerce", subtítulo "Distributed Order Processing" e os selos Java 21, Spring Boot, Apache Kafka, DDD e Saga Coreografada. | Identidade visual do projeto |
| 00:13–00:28 | "Uma compra simples pode envolver várias transações distribuídas." Três cartões: Pedido (Orders, MySQL `orders_db`), Estoque (Inventory, PostgreSQL `inventory_db`) e Pagamento (Payments, MySQL `payments_db`), cortados pela linha "Não existe transação global entre os três bancos". | Arquitetura real (um banco por serviço) |
| 00:29–00:35 | "Consistência com transações locais, eventos e compensações" e a nota "Projeto de estudo · executado localmente com Docker Compose · foco em System Design". | — |

## Cena 2 — Construindo e inicializando o sistema (00:35–01:05)

| Tempo | Na tela | Origem |
|---|---|---|
| 00:35–00:56 | À esquerda, a arquitetura é montada: módulos Maven (`messaging-support`, `orders-service`, `inventory-service`, `payments-service`, `ops-cli`, `e2e-tests`), o contorno do Docker Compose, Kafka 4.3 em KRaft, os três serviços com as camadas `domain`/`application`/`infrastructure`, os bancos com Liquibase e a observabilidade. | Estrutura real do repositório |
| 00:36–01:05 | À direita, o terminal mostra os comandos e a saída **reais** de `scripts/infra-up.sh core observability` (16 s), `scripts/start-services.sh` (31 s) e dos três health checks (`"status":"UP"`). Os indicadores dos componentes acendem quando a saída correspondente aparece. O tempo é comprimido e o terminal avisa "trechos acelerados". | [`data/infra-up.txt`](data/infra-up.txt), [`data/start-services.txt`](data/start-services.txt), [`data/health.txt`](data/health.txt) |

## Cena 3 — Uma compra (01:05–01:30)

| Tempo | Na tela | Origem |
|---|---|---|
| 01:05–01:15 | Navegador com a "Loja Demo": teclado mecânico TKL, R$ 349,90, 3 unidades. O cursor clica em "Adicionar ao carrinho"; o carrinho abre e o cursor clica em "Finalizar pedido". | **Ilustrativo.** Interface criada só para o vídeo, identificada na barra de endereço e no selo "Simulação visual da compra". Nome, preço e saldo são os do produto real criado na API. |
| 01:15–01:18 | "Pedido recebido" com o id real `01a27b25-3eb0-7175-a036-c395443c839a` e o status `PENDING`. | [`data/a-post.json`](data/a-post.json) |
| 01:18–01:30 | O navegador encolhe e aparece a **requisição real**: `POST /api/v1/orders`, `Idempotency-Key`, corpo, `201 Created` e a resposta. | [`data/a-post.json`](data/a-post.json) |

## Cena 4 — O fluxo técnico da compra (01:30–02:30)

Animação com os três serviços, os três bancos e o Kafka. O único traço HTTP é o do cliente para o Orders; entre os serviços só há eventos, que descem até a faixa do Kafka e sobem até quem os consome. Topo: id do pedido, status e o saldo do teclado (disponível, reservado, vendido) com os valores reais.

| Tempo | Passo | Origem dos dados |
|---|---|---|
| 01:30–01:44 | 1 · Orders recebe o POST, grava `PENDING` e `orders.created` na Outbox, na mesma transação. Cartão: linha real da Outbox (`created_at` 19:19:28.232). | [`data/a-orders-outbox.tsv`](data/a-orders-outbox.tsv) |
| 01:44–01:50 | 2 · O relay publica `orders.created` (a linha passa a `SENT`, `published_at` 19:19:28.738). | idem |
| 01:50–01:59 | 3 · Inventory: Inbox `APPLIED`, reserva `RESERVED`, saldo 3/0/0 → 2/1/0, publica `inventory.reserved`. Cartão: evento real. | [`data/a-timeline.json`](data/a-timeline.json), [`data/a-kafka-events.jsonl`](data/a-kafka-events.jsonl) |
| 01:59–02:10 | 4 · Payments: pagamento `PENDING`, provedor simulado, `AUTHORIZED`, publica `payments.authorized`. | [`data/a-payment.json`](data/a-payment.json) |
| 02:10–02:19 | 5 · Orders `CONFIRMED`, publica `orders.confirmed`; Inventory confirma a reserva e o saldo vai a 2/0/1. | [`data/a-reservation.json`](data/a-reservation.json), [`data/stock-after.json`](data/stock-after.json) |
| 02:19–02:30 | Resumo: "Nenhum serviço chama a API de outro. Cada um reage a eventos: Saga Coreografada". Tempos medidos (reserva visível em +0,9 s, `CONFIRMED` em +2,6 s, consulta a cada 50 ms), trace de 20 spans em 2,7 s e os ids reais dos quatro eventos. | [`data/a-timeline.json`](data/a-timeline.json), captura do Jaeger |

## Cena 5 — Falhas e compensações (02:30–03:25)

Diagramas de sequência animados (Orders, Kafka, Inventory, Payments), iguais aos do README, com os valores da execução real.

| Tempo | Na tela | Origem |
|---|---|---|
| 02:31–02:47 | **Estoque insuficiente:** pedido de 5 com 2 disponíveis; `REJECTED`, `inventory.insufficient-stock`, pedido `CANCELLED · INSUFFICIENT_STOCK`, "nenhuma cobrança". | [`data/b-*.json`](data/) |
| 02:47–03:05 | **Pagamento recusado:** reserva (disponível 2 → 1), provedor recusa (`DENIED`), `payments.denied` consumido em paralelo pelo Inventory (`RELEASED`, disponível 1 → 2) e pelo Orders (`CANCELLATION_PENDING`); `inventory.released` leva o pedido a `CANCELLED · PAYMENT_DENIED`. | [`data/c-*.json`](data/) |
| 03:07–03:25 | Faixa: "Provedor sem resposta ≠ recusa: `PROCESSING` → `UNKNOWN` → a reconciliação consulta o provedor → `AUTHORIZED` ou `DENIED`". | Comportamento do código (`ReconcilePaymentsUseCase`); conceito, sem execução nesta gravação |

## Cena 6 — Confiabilidade (03:25–04:00)

| Tempo | Na tela | Origem |
|---|---|---|
| 03:25–03:41 | Cartões: Transactional Outbox, Inbox e idempotência, retry limitado (8 entregas, backoff de 1 s a 30 s, cerca de 91 s de espera) e Dead Letter Topic (8 DLTs). | Configuração real (ADR-017, `DeadLetterErrorHandlers`) |
| 03:35–04:00 | Linha do tempo da **execução real** de `scripts/demo-long-outage.sh`: PostgreSQL pausado → 8 entregas (**retry automático, limitado**) → DLT após 145 s → banco de volta e pedido ainda `PENDING` → **replay manual e auditado** (`1 replayed, 0 failed`) → `CONFIRMED` → a segunda execução não publica nada. Os 145 s aparecem em 6 s, com o aviso "tempo acelerado". Rodapé: "Entrega at-least-once + efeitos idempotentes (não é exactly-once)" e "Replay nunca é automático". | [`data/long-outage.txt`](data/long-outage.txt) |

## Cena 7 — Observabilidade real (04:00–04:35)

Capturas reais, sem edição, com aproximação lenta sobre a parte que importa e uma legenda.

| Tempo | Captura | Origem |
|---|---|---|
| 04:00–04:09 | Jaeger: trace do pedido A, `orders-service` → `inventory-service` → `payments-service` → `orders-service`, 20 spans. | [`img/jaeger-trace-a.webp`](img/jaeger-trace-a.webp) |
| 04:09–04:16 | Loki no Grafana Explore: logs dos três serviços com o mesmo `trace_id`. | [`img/loki-trace-a.webp`](img/loki-trace-a.webp) |
| 04:16–04:22 | Grafana, Saga Overview: desfechos e duração p50/p95. Avisa que o tráfego foi gerado localmente para a demonstração. | [`img/grafana-saga-overview.webp`](img/grafana-saga-overview.webp) |
| 04:22–04:27 | Grafana, Kafka & Messaging: Outbox por status, publicações, fato → ack. | [`img/grafana-kafka-messaging.webp`](img/grafana-kafka-messaging.webp) |
| 04:27–04:31 | Grafana, Payments & Reliability: `UNKNOWN`, revisão manual, latência do provedor. | [`img/grafana-payments-reliability.webp`](img/grafana-payments-reliability.webp) |
| 04:31–04:35 | Prometheus: p95 da duração da saga por desfecho, calculado do histograma. | [`img/prometheus-saga-p95.webp`](img/prometheus-saga-p95.webp) |

## Cena 8 — Testes e encerramento (04:35–05:05)

| Tempo | Na tela | Origem |
|---|---|---|
| 04:35–04:49 | "550 testes automatizados aprovados · 0 falhas": 330 unitários e de arquitetura, 196 de integração (Testcontainers com MySQL, PostgreSQL e Kafka reais) e 24 de ponta a ponta. Ferramentas: JUnit 6, Mockito, Testcontainers, ArchUnit, SpotBugs e GitHub Actions. Rodapé com o commit da execução (`6823442`), o de `main` (`bada129`, mesmo código) e o CI verde. | [`data/tests.json`](data/tests.json) |
| 04:49–05:05 | Logo, "Saga Commerce — Engenharia de Software, System Design e Sistemas Distribuídos.", o endereço do repositório e "Projeto de estudo executado localmente · pagamentos simulados · não é um e-commerce em produção". | — |

## O que o vídeo não afirma

- Não existe frontend no repositório: a loja é uma simulação visual, identificada como tal.
- Não há pagamento real: o provedor é simulado.
- Não há replay automático nem *exactly-once* distribuído.
- Os números de tempo são de uma execução local, não medidas de capacidade.
