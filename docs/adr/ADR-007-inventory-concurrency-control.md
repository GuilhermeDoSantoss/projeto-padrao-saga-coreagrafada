# ADR-007 — Controle de concorrência do estoque

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
Vários pedidos podem disputar o último item de um produto. Overselling viola INV-01. O PostgreSQL usa MVCC, e o isolamento `READ COMMITTED` sozinho não impede *lost update* num ciclo de ler, calcular e gravar.

## Problema
Como reservar, confirmar e liberar estoque sem overselling, com regras de negócio testáveis no domínio?

## Decisão
1. Saldos em `stock_levels`: `available`, `reserved` e `sold`. A linha recebe lock por produto.
2. **Lock pessimista** (`SELECT ... FOR UPDATE` via `PESSIMISTIC_WRITE`) dentro da transação do consumer, com `lock_timeout` de 2s.
3. A regra fica no domínio (`StockLevel.reserve/confirm/release/adjust`). `CHECK (available >= 0 AND reserved >= 0 AND sold >= 0)` é a última defesa.
4. Fórmulas:
   - reservar `q`: `available -= q`, `reserved += q` (exige `available ≥ q`);
   - confirmar: `reserved -= q`, `sold += q`;
   - liberar: `reserved -= q`, `available += q`;
   - ajuste: `available += delta` (exige `available + delta ≥ 0`).
5. A reconciliação verifica INV-13: `reserved = Σ` das reservas `RESERVED`.

## Alternativas consideradas
- **Update condicional atômico** (`UPDATE ... SET available = available - :q WHERE available >= :q`): mais simples e com o menor tempo de lock, mas a regra fica no SQL e o domínio perde o controle. Boa opção se o lock pessimista der problema.
- **Lock otimista (`@Version`)**: sem lock, mas causa tempestade de retries justamente no produto concorrido.
- **`SERIALIZABLE`**: o mais correto, mas falhas de serialização viram retries em todo lugar.

## Consequências
- (+) Comportamento determinístico e testável, sem retries por conflito.
- (−) Pedidos do mesmo produto são serializados (*hot row*, R-01).
- (−) Risco de deadlock se houver locks em ordem diferente. Mitigação: sempre travar `stock_levels` antes de `stock_reservations` na mesma transação.

## Trade-offs
Escolhemos clareza e corretude em vez de vazão máxima no mesmo produto.

## Riscos
Timeout de lock sob carga, mitigado por retry classificado como técnico (ADR-014).

## Reavaliar quando
A medição mostrar contenção relevante: avaliar o update condicional ou estoque particionado em *buckets*.

## Evidência exigida
Teste de integração com N threads disputando o último item (E2E-09) e duplicata concorrente do mesmo evento (regressão do achado I1 da referência).
