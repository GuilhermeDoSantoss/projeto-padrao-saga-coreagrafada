# Publicação para o LinkedIn

> Texto em primeira pessoa, com cerca de 2.000 caracteres (o limite de uma publicação é 3.000). Anexe o vídeo com a sua narração e o arquivo de legendas `saga-commerce-legendas.srt`.

---

Uma compra simples pode envolver várias transações distribuídas.

Para aprofundar meus estudos de System Design, construí o Saga Commerce: uma simulação de e-commerce em que três microsserviços precisam concordar sobre um pedido, sem uma transação global entre eles.

🧩 Orders, Inventory e Payments, em Java 21 e Spring Boot, cada um com o próprio banco (MySQL e PostgreSQL)
📨 Comunicação só por eventos no Apache Kafka: nenhum serviço chama a API de outro

Escolhi a Saga Coreografada porque o fluxo tem três participantes e é linear: cada serviço reage a fatos publicados pelos outros, sem um orquestrador central. O custo dessa escolha é que o fluxo fica espalhado, e por isso a observabilidade fez parte do projeto desde cedo.

O que mais me ensinou foi tratar o que dá errado:
• Transactional Outbox, para o pedido nunca ficar salvo sem o seu evento
• Inbox e idempotência, para uma mensagem repetida não reservar estoque nem cobrar de novo
• Compensação: pagamento recusado devolve a reserva, e o pedido só é cancelado com a prova da devolução
• Pagamento sem resposta vira UNKNOWN e é reconciliado, nunca tratado como recusa
• Retry limitado, Dead Letter Topic e replay manual e auditado para falhas prolongadas

Para enxergar tudo isso: OpenTelemetry, Jaeger, Loki, Prometheus e Grafana, com um único trace atravessando os três serviços.

A validação ficou com 550 testes automatizados (JUnit, Mockito, Testcontainers com bancos e Kafka reais, ArchUnit) no GitHub Actions.

No vídeo, mostro uma compra passando pelos três serviços, as duas falhas com compensação e a investigação de um pedido nas ferramentas de observabilidade. É um projeto de estudo, executado localmente, com pagamentos simulados.

Se você já trabalhou com sagas, coreografadas ou orquestradas, quero ouvir: o que você faria diferente?

🔗 Código e documentação: https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada

#SystemDesign #Java #SpringBoot #ApacheKafka #Microsservicos #SistemasDistribuidos #EngenhariaDeSoftware
