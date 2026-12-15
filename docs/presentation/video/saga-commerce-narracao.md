# Saga Commerce — vídeo técnico de 5 minutos

> Texto para a sua narração, em primeira pessoa. Cada bloco corresponde a uma cena do vídeo e cabe na janela de tempo indicada num ritmo calmo (cerca de 130 palavras por minuto). `/` marca uma pausa curta para respirar; a linha em branco entre parágrafos, uma pausa maior. Gerado de `narration.json` por `build_text.py`: altere o JSON e gere de novo para manter as legendas sincronizadas.

## Cena 1 — Introdução (00:00–00:35)

*69 palavras · 118 palavras por minuto nesta janela*

Esse é um projeto que desenvolvi para rodar localmente, com Docker Compose.

Estou aprofundando meus conhecimentos em System Design e resolvi construir o Saga Commerce para colocar esses conceitos em prática.

É uma simulação de e-commerce em que três serviços precisam trabalhar juntos para processar um pedido: / registrar a compra, reservar o estoque e cobrar o pagamento.

O desafio é manter tudo consistente, mesmo quando uma dessas etapas falha.

## Cena 2 — Construindo e inicializando o sistema (00:35–01:05)

*66 palavras · 132 palavras por minuto nesta janela*

Usei Java 21, Spring Boot e Apache Kafka.

São três microsserviços: / Orders para pedidos, Inventory para estoque e Payments para pagamentos, com um provedor simulado.

Cada um tem o próprio banco: / MySQL para pedidos e pagamentos, PostgreSQL para o estoque.

Por dentro, seguem DDD e arquitetura hexagonal. / Um script sobe a infraestrutura, outro inicia os serviços, e os health checks confirmam que está tudo no ar.

## Cena 3 — Uma compra (01:05–01:30)

*52 palavras · 125 palavras por minuto nesta janela*

Agora vamos acompanhar uma compra.

Uma pessoa escolhe um teclado mecânico, adiciona ao carrinho e finaliza o pedido.

Essa tela é só uma simulação visual, porque o projeto é backend. / Mas o pedido que aparece aqui foi enviado de verdade para a API, e é ele que vamos seguir até o final.

## Cena 4 — O fluxo técnico da compra (01:30–02:30)

*113 palavras · 113 palavras por minuto nesta janela*

O Orders recebe a requisição, grava o pedido como PENDING e, na mesma transação, registra o evento na Outbox. / Assim, o pedido nunca fica salvo sem o seu evento.

Um relay publica esse evento no Kafka, no tópico orders.created.

O Inventory consome a mensagem, confere o estoque, reserva uma unidade no PostgreSQL e publica inventory.reserved.

O Payments recebe a reserva, registra o pagamento e chama o provedor simulado. / Com a autorização, publica payments.authorized.

O Orders confirma o pedido e publica orders.confirmed, e o Inventory transforma a reserva em venda.

Em nenhum momento um serviço chama a API de outro para coordenar a compra. / Cada um reage a eventos. / Essa é a Saga Coreografada.

## Cena 5 — Falhas e compensações (02:30–03:25)

*112 palavras · 122 palavras por minuto nesta janela*

E quando algo dá errado?

Se alguém pede cinco unidades e só existem duas, o Inventory rejeita a reserva e publica inventory.insufficient-stock. / O Orders cancela o pedido, e nenhum pagamento é feito.

No segundo cenário, o estoque foi reservado, mas o pagamento foi recusado. / Aí a saga precisa desfazer o que já aconteceu.

O Inventory libera a reserva, e a unidade volta para o saldo disponível. / O Orders deixa o pedido em cancelamento pendente e só confirma o cancelamento quando recebe a prova da devolução. / Isso é a compensação.

E se o provedor não responder, o pagamento não é tratado como recusado: / fica como desconhecido até a reconciliação confirmar a decisão real.

## Cena 6 — Confiabilidade (03:25–04:00)

*78 palavras · 134 palavras por minuto nesta janela*

Em sistemas distribuídos, uma mensagem pode chegar duas vezes. / A Inbox registra cada evento processado, então uma repetição não reserva estoque de novo nem gera outra cobrança.

Falhas temporárias têm retry automático, mas limitado. / Neste teste, o banco do estoque ficou fora por mais tempo que as tentativas, e a mensagem foi para uma Dead Letter Topic.

Quando o banco voltou, nada foi reprocessado sozinho. / Um replay manual e auditado recuperou a mensagem, e o pedido foi confirmado.

## Cena 7 — Observabilidade (04:00–04:35)

*62 palavras · 106 palavras por minuto nesta janela*

Para enxergar tudo isso, integrei OpenTelemetry, Jaeger, Loki, Prometheus e Grafana.

No Jaeger, o pedido que acompanhamos aparece como um único trace, passando pelos três serviços e pelo Kafka.

No Loki, os logs dos três serviços são filtrados pelo mesmo trace ID.

E no Grafana, com as métricas do Prometheus, acompanho as sagas, a latência, a Outbox, o Kafka e os pagamentos.

## Cena 8 — Testes e encerramento (04:35–05:05)

*54 palavras · 108 palavras por minuto nesta janela*

Para validar, usei JUnit, Mockito, Testcontainers e ArchUnit, também no GitHub Actions. / A última execução completa registrou 550 testes aprovados, com bancos e Kafka reais e cenários de ponta a ponta.

Esse projeto me ajudou a conectar System Design com problemas reais de engenharia: / comunicação, consistência, falhas e observabilidade. / O código está no GitHub.

---

**Total:** 606 palavras para 05:05 de vídeo.
