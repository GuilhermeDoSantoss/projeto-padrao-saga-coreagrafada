# Evidências da Fase 4 — Payments Service e saga completa

> Execução real no ambiente de nuvem do Claude Code (Linux, Docker, JDK 21), sobre o branch `claude/phase-4-payments-saga`, criado a partir de `main` em [`2eb811a`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/2eb811a) (merge do #34). Nada aqui foi executado no notebook pessoal, que não é requisito.
> Arquitetura implementada: [payments-service.md](../../architecture/payments-service.md), [orders-service.md](../../architecture/orders-service.md) e [inventory-service.md](../../architecture/inventory-service.md). Cenários: [E2E_SCENARIOS.md](../E2E_SCENARIOS.md).

> **Estado deste arquivo:** em preenchimento durante a fase. Os números finais do gate (seção 1) e do smoke (seção 2) entram quando a execução terminar; até lá, só aparece o que já foi observado.

## 0. Pré-condições verificadas antes de começar

| Verificação | Resultado |
|---|---|
| `origin/main` | `2eb811a` (merge do [#34](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/34), 2026-12-14T22:41:15Z, com os 9 commits da Fase 3) |
| CI do PR #34 no head `971bf53` | Run [49411281626](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49411281626): os 4 jobs com *success* (build, integração, gitleaks e *Dependency review*) |
| CI de `main` em `2eb811a` | Push run [49411330138](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/49411330138): build, integração e gitleaks com *success* |
| Branch padrão | `main` (API `default_branch=main`) |
| PRs abertos | Só o [#27](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/27) (código superado da Fase 2; fechamento recomendado, depende do responsável) |

## 1. Build e testes

Comando: `./mvnw -B clean verify` (6 módulos: compilação, Spotless, SpotBugs, testes unitários e de arquitetura, integração com Testcontainers, E2E com os jars reais e JaCoCo).

**Primeira execução completa (antes das correções da revisão independente):** os 4 módulos de serviço passaram inteiros (SpotBugs 0). No `e2e-tests`, **7 de 9 testes passaram**, incluindo E2E-01, 02 e 03. As 2 falhas eram corridas no próprio teste, não defeitos do sistema (F4-D03 e F4-D04, seção 4).

**Resultado final:** aguardando a execução com as correções (seção 5).

## 4. Defeitos encontrados e corrigidos durante a fase

| ID | Defeito | Como foi encontrado | Correção | Teste de regressão |
|---|---|---|---|---|
| F4-D01 | 3 alertas `CT_CONSTRUCTOR_THROW` do SpotBugs nas classes `@Transactional` do Payments (construtores *fail-fast*) | `verify` do Payments | As 3 classes exatas entraram na exclusão já existente, com a mesma justificativa das Fases 2 e 3 (nenhuma exclusão genérica) | SpotBugs 0 |
| F4-D02 | A nova `CHECK` `ck_orders_denied_has_payment` passou a disparar antes da que o teste de INV-07 esperava: o *fixture* do teste gravava `payment_outcome = DENIED` sem `payment_id` | `OrderApiIT.checkConstraintsGuardTheInvariantsBelowTheDomain` falhou no `verify` | O *fixture* grava o pagamento junto com o desfecho, como o domínio faz; o teste ganhou asserções para as duas `CHECK`s novas | O mesmo teste |
| F4-D03 | E2E-13 lia os saldos logo depois do `CONFIRMED` do pedido; o Inventory ainda não tinha consumido `orders.confirmed` (`9/1/0` em vez de `9/0/1`) | `SagaFlowsIT` na primeira execução | Espera explícita pelos saldos (`awaitBalances`), em todos os testes E2E: é consistência eventual, não defeito | `SagaFlowsIT`, `SagaResilienceIT` |
| F4-D04 | E2E-07: a espera pela reserva abortava quando a linha ainda não existia (a asserção dentro do `until` lançava exceção) | `SagaResilienceIT` na primeira execução | `reservationStatus` devolve `null` enquanto não há decisão; a espera do status do pedido ignora erros transitórios | O mesmo teste |

## 5. Revisão independente e correções

Um revisor independente (agente separado, sem acesso às minhas conclusões) leu todo o código da fase com os requisitos aprovados. **Não encontrou defeito crítico nem alto.** Confirmou, lendo o código: nenhuma chamada ao provedor com transação aberta; claim com `SKIP LOCKED` e lease; finalização com *fencing* por `attempt_count`; chave do provedor = `paymentId`; `RECONCILE` consulta antes de reenviar; timeout só vira `UNKNOWN`; outbox na transação da decisão; Orders com Inbox, lock de linha e domínio decidindo; `PAYMENT_DENIED` só com `inventory.released`; Swagger e cenários do simulador desligados por padrão; domínio sem Spring, JPA ou Kafka.

| # | Achado | Classificação | Decisão |
|---|---|---|---|
| R4-01 | "Uma cobrança no provedor" era contada pela chave primária do simulador, então nunca passava de 1 | Defeito de teste (médio) | **Corrigido**: os testes também exigem **nenhuma cobrança órfã** (chave que não pertence a nenhum pagamento), que é o que uma segunda autorização com chave nova deixaria |
| R4-02 | O claim ordenava por `status`: um fluxo contínuo de `PENDING` deixaria `UNKNOWN` e tentativas abandonadas sem vez | Defeito (médio) | **Corrigido**: tentativas abandonadas primeiro; depois `PENDING` e `UNKNOWN` numa fila única por `next_attempt_at`. Teste `unknownPaymentsAreNotStarvedByAStreamOfNewOnes` |
| R4-03 | O lote compartilha um lease, mas é processado item a item: sem checar o lease antes de cada chamada, e uma exceção abortava o resto | Risco (médio) | **Corrigido**: item com lease vencido não chama o provedor (`LEASE_EXPIRED`); falha de um item não segura os outros e é relançada no fim do ciclo. Testes `anAttemptWhoseLeaseRanOutIsNotSentToTheProvider` e `anUnexpectedFailureOfOneAttemptDoesNotHoldBackTheRestOfTheBatch` |
| R4-04 | O E2E-03 exigia `payments.denied:APPLIED` no Orders, mas o desenho permite `inventory.released` chegar antes (então `NO_OP`) | Defeito de teste (médio) | **Corrigido**: aceita `APPLIED` ou `NO_OP` e espera as duas linhas da Inbox |
| R4-05 | Fato de pagamento para pedido cancelado por **reserva rejeitada** virava `NO_OP`, sem métrica de anomalia | Defeito (baixo) | **Corrigido**: vira `ANOMALY`; liberação de **outra** reserva também. Testes em `OrderTest` e `OrderSagaEventsIT` |
| R4-06 | `stalled_since` só não era sobrescrito por causa do lock; o teste não distinguia | Risco (baixo) | **Corrigido**: coluna `updatable = false`; teste novo muda a coluna **dentro** da transação depois da leitura e prova que o `UPDATE` não a toca |
| R4-07 | Sem barreira no banco contra sobrescrever decisão final | Defesa em profundidade (baixo) | **Corrigido**: `UPDATE ... WHERE attempt_count = ? AND status = 'PROCESSING'` (e o equivalente no claim) |
| R4-08 | Resposta atrasada que **contradiz** a decisão final era gravada só como `FENCED` | Observabilidade (baixo) | **Corrigido**: `CONTRADICTED`, com log ERROR e `saga.anomalies` no worker |
| R4-09 | `requires_manual_review` continuava `true` depois da decisão | Defeito (baixo) | **Corrigido**: a decisão limpa a marcação |
| R4-10 | O simulador devolvia a primeira decisão mesmo com outro valor para a mesma chave | Defeito (baixo) | **Corrigido**: recusa, como um provedor real |
| R4-11 | Cenários de falha ligáveis por propriedade fora dos perfis `demo` e `test` | Segurança (baixo) | **Corrigido**: o serviço não sobe nesse caso (`SimulatorProfileGuardTest`) |
| R4-12 | Harness E2E: processos e containers vivos depois de falha no start; jar escolhido por padrão de nome; logs acumulados; verificação trivial no E2E-07; espera sem tolerância a erro transitório | Robustez de teste (baixo) | **Corrigido**: limpeza no start com falha; jar exato da versão do build (`saga.version`); log novo por execução; E2E-07 prova que `inventory.reserved` já estava no Kafka; espera tolerante |
| R4-13 | Invariante quebrada ao reler um pagamento do banco era classificada como erro de contrato (DLT imediata) | Risco (baixo) | **Corrigido**: estado corrompido lança `IllegalStateException`, tratada como erro técnico |
