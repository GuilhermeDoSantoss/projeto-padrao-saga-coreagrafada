# Registro dos 20 cenários E2E

> Registro de acompanhamento dos cenários definidos no MASTER ENGINEERING PROMPT V2.0 (§21.4) e detalhados na [estratégia de testes](test-strategy.md#3-mapa-e2e-01e2e-20).
> **Regra:** um cenário só fica ✅ Validado quando o teste existe **e** foi executado com sucesso, com evidência (run do CI ou registro em `docs/testing/evidence/`). Legenda no [checklist mestre](../PROJECT_CHECKLIST.md#3-legenda-de-estados).

**Situação em 2026-12-14 (commit de referência [`1b9bd6c`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/1b9bd6c)):** nenhum cenário E2E foi implementado ainda. Os fluxos de negócio começam na Fase 2. A Fase 1 entregou só a base técnica que alguns cenários vão usar (indicada na coluna "Base existente").

| ID | Objetivo | Fase | Teste / classe | Base existente (Fase 1) | Estado | Resultado | Evidência | Última execução |
|---|---|---|---|---|---|---|---|---|
| E2E-01 | Pedido bem-sucedido: Order `CONFIRMED`, Payment `AUTHORIZED`, Reservation `CONFIRMED` | 4 | — | — | ⚪ Não iniciado | — | — | — |
| E2E-02 | Estoque insuficiente: Order `CANCELLED`, nenhum pagamento | 4 | — | — | ⚪ | — | — | — |
| E2E-03 | Pagamento recusado: estoque liberado e Order `CANCELLED` | 4 | — | — | ⚪ | — | — | — |
| E2E-04 | Evento duplicado não gera efeito duplicado | 3–5 | — | PK da inbox validada (`*FoundationIT.inboxRejectsADuplicateDeliveryOfTheSameEvent`) | ⚪ | — | — | — |
| E2E-05 | Kafka indisponível depois do commit: evento preservado no outbox | 2, 5 | — | `KafkaOutageIT` (serviço segue *ready* com o Kafka fora); tabela `outbox_events` | ⚪ | — | — | — |
| E2E-06 | Consumer falha depois do commit: reentrega sem duplicação | 3, 5 | — | Tabela `processed_messages` | ⚪ | — | — | — |
| E2E-07 | Reinício de microsserviço: o processamento é retomado | 5 | — | Scripts `start-services`/`stop-services` | ⚪ | — | — | — |
| E2E-08 | Evento atrasado ou fora de ordem: a máquina de estados continua consistente | 4 | — | — | ⚪ | — | — | — |
| E2E-09 | Concorrência pelo último item: sem overselling | 3 | — | — | ⚪ | — | — | — |
| E2E-10 | Pagamento com timeout não vira recusa (`UNKNOWN` e reconciliação) | 4–5 | — | — | ⚪ | — | — | — |
| E2E-11 | Compensação temporariamente indisponível: o pedido fica pendente até a liberação | 5 | — | — | ⚪ | — | — | — |
| E2E-12 | Banco temporariamente indisponível: retry ou estado recuperável | 5 | — | Readiness inclui `db` (`*FoundationIT`) | ⚪ | — | — | — |
| E2E-13 | `Idempotency-Key` repetida devolve o mesmo recurso | 2 | — | — | ⚪ | — | — | — |
| E2E-14 | Mesma chave com payload diferente: 409 sem efeito (D6) | 2 | — | — | ⚪ | — | — | — |
| E2E-15 | Relay falha depois da publicação: a duplicata é tolerada pelo consumidor | 2, 5 | — | — | ⚪ | — | — | — |
| E2E-16 | Evento incompatível: erro controlado, DLT, sem corrupção | 3–5 | — | — | ⚪ | — | — | — |
| E2E-17 | Confirmação tardia depois do cancelamento: rejeitada (`ANOMALY`) | 4 | — | — | ⚪ | — | — | — |
| E2E-18 | Falha na publicação da compensação: o outbox permite retomar | 5 | — | — | ⚪ | — | — | — |
| E2E-19 | Consumidores concorrentes: invariantes preservadas | 5 | — | — | ⚪ | — | — | — |
| E2E-20 | Redis indisponível | — | — | — | ⚫ Não aplicável | — | Redis fora da v1 ([ADR-012](../adr/ADR-012-redis-not-in-v1.md)) | — |

## Como atualizar

Ao implementar um cenário, preencha a classe de teste (por exemplo, `OrdersIdempotencyIT.sameKeyAndPayloadReturnsSameOrder`), o run do CI ou o arquivo de evidência, a data da execução e o resultado observado. Diferencie onde o teste rodou: Claude Code, GitHub Actions ou notebook. Um teste que existe mas não foi executado continua 🟢 Implementado, não validado.
