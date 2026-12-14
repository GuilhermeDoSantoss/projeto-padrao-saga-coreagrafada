# ADR-012 — Redis fora da v1

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
A referência usa Redis como primeira barreira de idempotência HTTP, com `SETNX` e TTL de 24h. Isso tem problemas: a chave é queimada antes da validação, o comportamento é *fail-open* quando o Redis cai, e a repetição devolve 409 (achado O4).

## Problema
O Redis tem caso de uso justificado na primeira entrega?

## Decisão
**Não incluir Redis na v1.**
- A idempotência HTTP é durável no MySQL, na mesma transação do pedido (ADR-006).
- `GET /orders/{id}` é uma busca por PK, cujo custo no MySQL é desprezível na escala da demo. Um cache exigiria invalidação a cada transição de estado da saga e poderia mostrar estado desatualizado ao cliente.
- Pela estimativa, economiza memória no notebook.

Fica registrado como **evolução opcional** (perfil `cache`): cache de leitura do catálogo, que muda pouco, com TTL, *fallback* para o banco, métricas de hit e miss e teste com Redis indisponível (E2E-20 passa a valer só então).

## Alternativas consideradas
- **Redis como acelerador de idempotência** (consulta antes do banco): complexidade sem ganho, porque o banco continua sendo a fonte de verdade.
- **Cache de pedidos:** risco de inconsistência visível durante a saga.

## Consequências
- (+) Menos um componente, sem caminho de consistência dependente de cache, e E2E-20 simplificado.
- (−) Perde a "paridade visual" com a referência. A divergência fica documentada como decisão consciente.

## Trade-offs
Escolhemos simplicidade e consistência em vez de otimização prematura.

## Riscos
Nenhum relevante para a v1.

## Reavaliar quando
A medição mostrar leitura de catálogo ou de pedidos como gargalo, ou surgir um caso de uso de *rate limiting* ou sessão.
