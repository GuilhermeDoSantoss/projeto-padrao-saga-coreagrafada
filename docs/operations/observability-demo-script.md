# Roteiro de demonstração — observabilidade

Roteiro técnico para a apresentação e o vídeo (os roteiros completos estão em [roteiros-video.md](../presentation/roteiros-video.md)). Cada passo usa a stack real; as capturas de
referência ficam em [docs/testing/evidence/img/](../testing/evidence/img/) e foram produzidas com estes comandos.
Duração estimada: 12 a 15 minutos.

## Preparação (fora da gravação)

```bash
scripts/infra-up.sh core observability
```

```bash
SPRING_PROFILES_ACTIVE=demo,observability scripts/start-services.sh
```

```bash
scripts/observability-smoke.sh
```

O smoke executa os três fluxos e deixa dados reais em todos os painéis. Abra em abas: Grafana (`:3000`), Jaeger
(`:16686`) e Prometheus (`:9090/alerts`).

## Parte 1 — O problema (1 min)

> "Uma compra atravessa três serviços, três bancos e sete tópicos, de forma assíncrona. Quando um pedido não confirma,
> onde ele parou? A observabilidade precisa responder isso sem mudar nada no fluxo de negócio."

Mostrar o diagrama da §1 de [observability.md](observability.md).

## Parte 2 — Um pedido de ponta a ponta no Jaeger (4 min)

1. Jaeger → *Search* → service `orders-service`, *Tags* `saga.order.id=<pedido do fluxo A>`.
2. Abrir o trace. Mostrar a árvore: `http post /api/v1/orders` → `order.create` → `outbox publish` →
   `orders.created send` → (Inventory) `stock.reserve` → `outbox publish` → (Payments) `payment.request` →
   `payment attempt` → `payment provider authorize` → (Orders) `order.confirm` → (Inventory) `stock.confirm`.
3. Pontos a explicar:
   - **Outbox**: o `outbox publish` começa depois do commit, em outra thread, e ainda assim é filho do pedido — o
     `traceparent` foi gravado na mesma transação do pedido ([§3.2](observability.md#32-propagação-pelo-transactional-outbox)).
   - **Worker de pagamentos**: `payment attempt` também é filho, embora rode no worker; o contexto está na linha do
     pagamento.
   - **Tempo por serviço**: a barra de cada span; o intervalo entre spans é o tempo em fila (relay + Kafka).
4. Abrir o trace do fluxo C (pagamento recusado): mostrar `stock.release` (compensação) e os dois ramos paralelos
   (`order.begin-cancellation` e `order.complete-cancellation`), consequência da coreografia.

## Parte 3 — Do trace aos logs (2 min)

1. No span `stock.reserve`, *Logs for this span* → Loki filtrado pelo `trace_id`.
2. Mostrar uma linha JSON: `orderId`, `eventId`, `eventType`, `topic`, `trace_id`.
3. No Grafana → Explore → Loki: `{service_name=~".+-service"} | orderId="<pedido>"` → as linhas dos três serviços.
4. Clicar em *Open trace in Jaeger* numa linha (campo derivado).

## Parte 4 — Métricas e dashboards (3 min)

1. **Saga Overview**: pedidos, desfechos, compensações; painel *Saga duration p50 / p95 by outcome* —
   `histogram_quantile` sobre histogramas, não médias. Explicar que os números são de demonstração.
2. **Kafka & Messaging**: outbox por estado (estado atual, não volume), lag por assinatura (visão do broker), DLTs.
3. **Payments & Reliability**: respostas do provider; `UNCERTAIN` vira `UNKNOWN`, nunca recusa.
4. Cardinalidade: "o id do pedido não é label de métrica; está no trace e no log".

## Parte 5 — Falhas visíveis (3 min)

1. **Kafka fora**: `docker pause saga-commerce-kafka-1`; criar um pedido; *Kafka & Messaging* mostra
   `saga_outbox_events{status="PENDING"}` subindo e o pedido em `PENDING`. `docker unpause` → o relay publica, o trace
   continua o mesmo (o `outbox publish` aparece com o atraso real).
2. **Telemetria fora**: `docker pause saga-commerce-jaeger-1`; criar um pedido; ele é confirmado normalmente.
   Despausar: os spans exportados durante a pausa foram descartados — o negócio não depende do backend de tracing.
3. **DLT e replay**: `scripts/demo-long-outage.sh`. No Grafana, `saga_dlt_records` sobe e o alerta
   `DeadLetterRecordsRetained` dispara; após o replay auditado, `saga_replays_received_total` registra o reprocessamento
   e o trace do pedido ganha os spans do replay.

## Parte 6 — Alertas (1 min)

Prometheus → `/alerts`: 14 regras. Diferenciar limiares de regra de negócio (qualquer evento `PARKED`, qualquer
registro em DLT, pagamento em revisão manual) de limiares de demonstração (backlog, lag, p95).

## Fechamento

> "Mesmo pedido, três ferramentas: o trace diz onde e quanto tempo, o log diz o quê, a métrica diz quantos e com que
> frequência. E nada disso participa da decisão de negócio."
