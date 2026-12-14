# ADR-001 — Saga coreografada

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
Um pedido envolve Orders, Inventory e Payments, cada um com banco próprio. Não existe transação ACID global entre eles. O projeto também tem objetivo didático: demonstrar a abordagem coreografada e, no futuro, compará-la com uma versão orquestrada.

## Problema
Como coordenar transações locais e compensações entre os três serviços sem 2PC/XA?

## Decisão
Saga **coreografada**. Cada serviço reage a eventos de fato publicados no Kafka e publica novos fatos depois da sua transação local. Não existe coordenador central. O Orders é dono do estado do pedido, mas não emite comandos. A autorização de pagamento é a transação pivô. Antes dela, os passos são compensáveis (pedido e reserva). Depois dela, os passos são retriáveis (confirmar pedido e confirmar reserva).

## Alternativas consideradas
- **Saga orquestrada** (orquestrador próprio, Temporal ou Camunda): o fluxo fica explícito e fácil de rastrear, mas centraliza lógica e cria um componente a mais. Fica reservada ao projeto comparativo.
- **2PC/XA**: exige suporte de todos os participantes, bloqueia recursos e não combina com Kafka como transporte.
- **Monolito modular com transação única**: o mais simples para um negócio desse porte, mas não atende ao objetivo do projeto (ver R-17 no blueprint).

## Consequências
- (+) Serviços autônomos, sem ponto central de decisão, e novos consumidores podem reagir a fatos existentes.
- (+) Os contratos de evento tornam explícita a interface entre os domínios.
- (−) O fluxo fica distribuído entre os serviços e é mais difícil de entender e rastrear, o que exige observabilidade forte (ADR-010).
- (−) A coordenação é indireta: mudar o fluxo exige mudar contratos em vários serviços.
- (−) Reconciliação e compensação exigem disciplina (ADR-008 e ADR-014).

## Trade-offs
A coreografia elimina o orquestrador como ponto de falha, mas **não** elimina Kafka e bancos como pontos de falha. Ela não é superior à orquestração em geral. É adequada aqui porque o fluxo é curto (três passos) e linear.

## Riscos
- O fluxo crescer (mais passos, ramificações) e virar uma "teia de eventos" difícil de evoluir.
- O Orders deslizar para orquestrador implícito, por exemplo com reconciliação que envia comandos. Mitigação: regra explícita de que a reconciliação só observa o próprio domínio.

## Reavaliar quando
O fluxo passar de cerca de cinco passos, houver ramificações condicionais complexas ou for necessário controle centralizado de prazos e compensações.

## Referências
fidelissauro.dev/saga-pattern (seções "Modelo Orquestrado" e "Modelo Coreografado"); *Microservices Patterns*, C. Richardson (classificação das transações: compensável, pivô e retriável).
