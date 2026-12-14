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

## Nota de implementação (Fase 3, 2026-12-14)
A decisão não mudou. O que foi materializado e por quê:
- **JDBC explícito em vez de JPA no Inventory.** O lock é `SELECT ... FOR UPDATE` escrito no adapter (`JdbcStockLevelRepository.lock` e `JdbcStockReservationRepository.lockByOrderId`), o mesmo SQL que o `PESSIMISTIC_WRITE` do JPA geraria. Motivo: os fluxos leem a reserva sem lock e depois a relêem com lock na mesma transação; um *persistence context* poderia devolver a instância já carregada sem relê-la depois do lock. Com JDBC, cada leitura vai ao banco. O Orders continua com JPA; a escolha é local ao adapter e não muda nenhuma porta.
- **`lock_timeout = 2s`** configurado na conexão (`options=-c lock_timeout=2s` no Hikari). O SQLSTATE 55P03 vira `CannotAcquireLockException` graças ao `sql-error-codes.xml` do serviço (no Spring 6+, o tradutor por código de erro só é usado quando esse arquivo existe); é tratado como erro técnico: retry no consumer, 503 com `Retry-After` na API.
- **Ordem dos locks:** `stock_levels` → `stock_reservations`, em todos os fluxos. Na reserva, a consulta da decisão existente vem **depois** do lock do saldo, o que fecha a corrida do achado I1 mesmo quando o mesmo pedido chega com `eventId`s diferentes.
- **Evidência:** `StockConcurrencyIT` (12 threads pelo último item, 20 threads em produto escasso, 8 entregas concorrentes do mesmo evento, corrida confirmação × liberação, timeout de lock) e `InventorySchemaIT`. Detalhes em [inventory-service.md](../architecture/inventory-service.md) e [phase-3.md](../testing/evidence/phase-3.md).
