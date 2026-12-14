# ADR-004 — Apache Kafka e semântica de entrega

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
Os eventos da saga precisam de durabilidade, ordem por pedido, vários consumidores por evento (`payments.denied`) e possibilidade de replay.

## Problema
Qual broker usar e quais garantias assumir?

## Decisão
1. **Apache Kafka em modo KRaft** (`apache/kafka:4.3.2`, imagem JVM; ver R-15 sobre imagens nativas), com um broker local. Clientes `kafka-clients` 4.4.0, gerenciados pelo BOM do Spring Boot.
2. **At-least-once** ponta a ponta. Exactly-once **não** é prometido. Os efeitos são idempotentes (ADR-006).
3. **Chave** `orderId` em todos os tópicos. Ordem garantida só por partição e por tópico.
4. **3 partições**, RF 1 local, retenção de 7 dias. DLT por assinatura com 1 partição e retenção de 14 dias.
5. **Consumer group** por assinatura, no formato `<serviço>.<tópico>`.
6. **Produtor** com `acks=all` e idempotência habilitada. **Consumidor** com commit manual depois da transação no banco (AckMode `RECORD`).
7. **Kafka transactions não são usadas**: os efeitos vão para o banco, e outbox mais inbox resolvem.
8. **Tópicos declarados pelo dono** (`NewTopic`) e auto-criação desligada (D9).
9. Avaliar `group.protocol=consumer` (KIP-848) na Fase 1.

## Alternativas consideradas
- **RabbitMQ**: roteamento rico e menos memória, mas sem replay nativo por offset. O prompt exige Kafka.
- **Redpanda**: binário único e leve, mas desvia do Kafka "padrão" esperado no portfólio. Não verificamos se exige instruções de CPU além de SSE4.2.
- **1 partição por tópico**: ordem total, mas não demonstra concorrência entre consumidores (E2E-19).
- **Um consumer group por serviço**: menos grupos, mas o rebalance de um tópico afeta os outros e o lag fica agregado.

## Consequências
- (+) Replay por offset, vários grupos independentes, ordem por pedido.
- (−) Broker único local: ponto único de falha e sem HA (documentado).
- (−) Como não existe ordem entre tópicos, os consumidores precisam de máquinas de estado (ADR-008).
- (−) Sem garantia de exactly-once, a idempotência é obrigatória em toda parte.

## Trade-offs
Escolhemos at-least-once com idempotência em vez de EOS. É mais simples e cobre efeitos em banco, que o EOS do Kafka não cobre.

## Riscos
Configuração local (RF 1) copiada para produção. Mitigação: alertas explícitos nos docs e no `.env.example`.

## Reavaliar quando
For preciso processar Kafka → Kafka (stream processing), caso em que EOS faz sentido, ou houver requisito de HA.

## Referências
fidelissauro.dev/mensageria-eventos-streaming (partições, consumer groups, `acks` e DLQ).
