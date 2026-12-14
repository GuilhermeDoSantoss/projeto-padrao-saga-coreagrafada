# Registro dos 20 cenários E2E

> Registro de acompanhamento dos cenários definidos no MASTER ENGINEERING PROMPT V2.0 (§21.4) e detalhados na [estratégia de testes](test-strategy.md#3-mapa-e2e-01e2e-20).
> **Regra:** um cenário só fica ✅ Validado quando o teste existe **e** foi executado com sucesso, com evidência (run do CI ou registro em `docs/testing/evidence/`). Legenda no [checklist mestre](../PROJECT_CHECKLIST.md#3-legenda-de-estados).

**Situação em 2026-12-14 (Fase 2, branch `claude/phase-2-orders-service`):**
- **E2E-13 e E2E-14 validados** no nível do serviço Orders, o único participante desses cenários: HTTP real, MySQL real e Kafka real via Testcontainers. Também foram verificados no smoke test da stack Compose.
- **E2E-05, E2E-07 e E2E-15 parciais:** a parte do produtor (Orders e outbox) está validada. A parte dos consumidores depende das Fases 3–5, então os cenários continuam 🔵 em andamento.
- Os cenários que exigem a saga completa (E2E-01/02/03 e outros) dependem de Inventory e Payments e **não** foram iniciados.
- Todas as execuções abaixo rodaram no **Claude Code** em 2026-12-14 (`./mvnw clean verify`, última execução no SHA efetivo de `main` `1aa3e65` com término 08:11:36Z, 177 testes, 0 falhas). A execução no GitHub Actions fica registrada no PR da Fase 2. Evidências: [phase-2.md](evidence/phase-2.md).

| ID | Objetivo | Fase | Teste / classe | Base existente (Fase 1) | Estado | Resultado | Evidência | Última execução |
|---|---|---|---|---|---|---|---|---|
| E2E-01 | Pedido bem-sucedido: Order `CONFIRMED`, Payment `AUTHORIZED`, Reservation `CONFIRMED` | 4 | — | — | ⚪ Não iniciado | — | — | — |
| E2E-02 | Estoque insuficiente: Order `CANCELLED`, nenhum pagamento | 4 | — | — | ⚪ | — | — | — |
| E2E-03 | Pagamento recusado: estoque liberado e Order `CANCELLED` | 4 | — | — | ⚪ | — | — | — |
| E2E-04 | Evento duplicado não gera efeito duplicado | 3–5 | — | PK da inbox validada (`*FoundationIT.inboxRejectsADuplicateDeliveryOfTheSameEvent`) | ⚪ | — | — | — |
| E2E-05 | Kafka indisponível depois do commit: evento preservado no outbox | 2, 5 | `OrderOutboxResilienceIT.acceptsOrdersWhileTheBrokerIsDownAndPublishesThemWhenItReturns`; `MySqlOutboxRelayIT`/`PostgresOutboxRelayIT.keepsEventsPendingWhileTheBrokerIsDownAndPublishesWhenItReturns` | `KafkaOutageIT` | 🔵 Em andamento (produtor ✅) | Broker pausado: POST 201, evento `PENDING` com `attempts ≥ 1` e `last_error`; ao voltar → `SENT` e consumido | [phase-2.md §1.1](evidence/phase-2.md#11-testes-novos-e-o-que-provam) | 2026-12-14 (Claude Code) |
| E2E-06 | Consumer falha depois do commit: reentrega sem duplicação | 3, 5 | — | Tabela `processed_messages` | ⚪ | — | — | — |
| E2E-07 | Reinício de microsserviço: o processamento é retomado | 2, 5 | `OrderOutboxResilienceIT.anEventCommittedBeforeARestartIsPublishedByTheNextInstance` | Scripts `start-services`/`stop-services` | 🔵 Em andamento (Orders ✅) | Instância 1 grava e encerra sem publicar; instância 2 publica e responde replay da mesma chave. Falta o reinício dos consumidores (Fases 3–5). | [phase-2.md §1.1](evidence/phase-2.md#11-testes-novos-e-o-que-provam) | 2026-12-14 (Claude Code) |
| E2E-08 | Evento atrasado ou fora de ordem: a máquina de estados continua consistente | 4 | — | — | ⚪ | — | — | — |
| E2E-09 | Concorrência pelo último item: sem overselling | 3 | — | — | ⚪ | — | — | — |
| E2E-10 | Pagamento com timeout não vira recusa (`UNKNOWN` e reconciliação) | 4–5 | — | — | ⚪ | — | — | — |
| E2E-11 | Compensação temporariamente indisponível: o pedido fica pendente até a liberação | 5 | — | — | ⚪ | — | — | — |
| E2E-12 | Banco temporariamente indisponível: retry ou estado recuperável | 5 | — | Readiness inclui `db` (`*FoundationIT`) | ⚪ | — | — | — |
| E2E-13 | `Idempotency-Key` repetida devolve o mesmo recurso | 2 | `OrderApiIT.sameKeyAndPayloadReplaysTheOriginalResponseWithoutNewEffects`, `OrderApiIT.concurrentRequestsWithTheSameKeyCreateExactlyOneOrder`; smoke | — | ✅ Validado | Resposta idêntica com `Idempotent-Replayed: true`; 1 pedido e 1 evento, inclusive com 10 requisições simultâneas | [phase-2.md](evidence/phase-2.md) | 2026-12-14 (Claude Code) |
| E2E-14 | Mesma chave com payload diferente: 409 sem efeito (D6) | 2 | `OrderApiIT.sameKeyWithAnotherPayloadIs409AndChangesNothing`; `OrderControllerTest.reusedKeyWithAnotherPayloadIs409`; smoke | — | ✅ Validado | 409 `IDEMPOTENCY_KEY_REUSED` (RFC 9457); o pedido original não muda | [phase-2.md §3.1](evidence/phase-2.md#31-criação-replay-e-conflito) | 2026-12-14 (Claude Code) |
| E2E-15 | Relay falha depois da publicação: a duplicata é tolerada pelo consumidor | 2, 5 | `MySqlOutboxRelayIT`/`PostgresOutboxRelayIT.republishesWithTheSameEventIdAfterACrashAndFencesTheStaleRelay` | — | 🔵 Em andamento (produtor ✅) | Republicação com o **mesmo** `event-id` e fencing do relay antigo. A tolerância do consumidor (Inbox) é da Fase 3. | [phase-2.md §1.1](evidence/phase-2.md#11-testes-novos-e-o-que-provam) | 2026-12-14 (Claude Code) |
| E2E-16 | Evento incompatível: erro controlado, DLT, sem corrupção | 3–5 | — | — | ⚪ | — | — | — |
| E2E-17 | Confirmação tardia depois do cancelamento: rejeitada (`ANOMALY`) | 4 | — | — | ⚪ | — | — | — |
| E2E-18 | Falha na publicação da compensação: o outbox permite retomar | 5 | — | — | ⚪ | — | — | — |
| E2E-19 | Consumidores concorrentes: invariantes preservadas | 5 | — | — | ⚪ | — | — | — |
| E2E-20 | Redis indisponível | — | — | — | ⚫ Não aplicável | — | Redis fora da v1 ([ADR-012](../adr/ADR-012-redis-not-in-v1.md)) | — |

## Como atualizar

Ao implementar um cenário, preencha a classe de teste (por exemplo, `OrdersIdempotencyIT.sameKeyAndPayloadReturnsSameOrder`), o run do CI ou o arquivo de evidência, a data da execução e o resultado observado. Diferencie onde o teste rodou: Claude Code, GitHub Actions ou notebook. Um teste que existe mas não foi executado continua 🟢 Implementado, não validado.
