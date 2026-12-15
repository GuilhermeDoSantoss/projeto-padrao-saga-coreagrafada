# Revisão final — PR 1: correções e estabilização

> Registro da primeira das três entregas da revisão final (correções de código; as outras duas são segurança, arquitetura e performance, e depois apresentação). Base: `main` `db544e5` (merge do #40). Tudo foi executado no ambiente de nuvem do Claude Code com MySQL 8.4.13, PostgreSQL 18.7 e Kafka 4.3.2 reais (Testcontainers e Compose). Nada foi executado no notebook pessoal.

## 1. Como a revisão foi feita

- **Duas revisões independentes**, só leitura e em paralelo, com escopos separados:
  - mensageria, Orders e Inventory;
  - Payments, `ops-cli`, E2E e observabilidade.
  Cada uma recebeu a arquitetura aprovada e a lista das pendências já conhecidas, para não repeti-las. Cada achado veio com cenário de falha, motivo de os testes não o pegarem e correção mínima sugerida.
- **Triagem própria antes de corrigir:** cada achado foi conferido no código. O M2 foi medido no MySQL real, e os achados de código ganharam um teste que falha antes da correção, sempre que viável.
- **Escopo:** os achados de alertas (F1 a F3) pertencem à PR 2 (SLOs e alertas). Ficaram registrados, não descartados.

## 2. Achados da revisão independente

| ID | Severidade | Achado (resumo) | Verificação | Correção | Teste de regressão | Commit |
|---|---|---|---|---|---|---|
| M1 | Média | O limite de falhas **não classificadas** do relay era comparado com `attempts`, que também conta falhas retriáveis e retomadas de *lease*. Depois de uma queda do broker, a primeira falha não classificada estacionava o evento e bloqueava o pedido | Confirmado: teste vermelho (estacionou na 1ª falha) | Coluna `unclassified_failures` (migrations orders 0007, inventory 0008, payments 0009); o requeue a zera | `AbstractOutboxRelayIT.anUnclassifiedFailureAfterALongOutageIsRetriedUntilItsOwnLimit` (MySQL e PostgreSQL) | `391d0b1` |
| M2 | Baixa–média | A reconciliação do Orders travava **todos** os candidatos durante a execução, e os consumidores esperavam por ela | Confirmado no MySQL 8.4.13 com 3.000 pedidos `PENDING`: `EXPLAIN` com varredura completa e *filesort*; a consulta devolve 100 linhas e mantém **2.881** *locks* (`performance_schema.data_locks`) | Leitura sem *lock*, uma consulta por status ordenada pelo índice; cada pedido é travado por id com `SKIP LOCKED` numa transação curta | `OrderSagaEventsIT.reconciliationSkipsAnOrderAConsumerHoldsAndLocksNothingBetweenRows` | `8c0cf5c` |
| L3 | Baixa | Uma violação de CHECK ou NOT NULL num consumidor era retentada por ~91 s e ia para a DLT como `TECHNICAL`, oferecida para replay | Confirmado: teste vermelho (`TECHNICAL`, 3 entregas) | `DataIntegrityViolationException` vira `SEMANTIC`; a `DuplicateKeyException` continua retentada (corrida de inserção) | `DeadLetterErrorHandlersIT.anIntegrityViolationIsSemanticAtOnceButADuplicateKeyIsRetried` (broker real) | `4dd8247` |
| F4 | Média (teste) | As verificações "uma cobrança" e "um pagamento" do E2E eram verdadeiras por construção (chaves únicas), então o teste das duas JVMs passava mesmo com processamento duplo | Confirmado na leitura | O teste exige um único `AUTHORIZE:AUTHORIZED` por pagamento; o *crash* exige recuperação por consulta de status | `ReliabilityIT` (duas JVMs e *crash*), executados: 3/3 | `1557dc5` |
| F5 | Baixa–média | Uma falha ao gravar um resultado fazia o worker perder as métricas do lote, inclusive a anomalia `CONTRADICTED` | Confirmado na leitura | `AttemptsFailedException` carrega os *attempts* concluídos; o worker os reporta | `PaymentUseCasesTest.aFailureToStoreOneResultDoesNotHoldBackTheRestOfTheBatch` | `ee860d2` |
| F6 | Baixa | O `ops-cli` ignorava argumentos desconhecidos: `--recrod` transformava o replay de um registro no replay do tópico inteiro | Confirmado na leitura | Cada comando recusa o que não consome, antes de conectar ao cluster | `OpsCliArgumentsTest` (4) | `00b5bf5` |
| F7 | Baixa (teste) | O teste "backend de traces fora" aceitava `{null}` | Confirmado | `.doesNotContainNull()` | `SagaObservabilityIT` | `1557dc5` |
| F8 | Baixa | O *retry* do smoke de observabilidade nunca consultava de novo (`$(...)` avaliado uma vez) | Confirmado | Função chamada pelo `eventually` | `shellcheck` ok; smoke de observabilidade | `00b5bf5` |
| F9 | Baixa | Um *attempt* pulado por *lease* vencido ficava com `result` nulo para sempre | Confirmado | Fechado como `FENCED`, com o motivo no detalhe | `PaymentUseCasesTest` e `PaymentWorkerIT` | `ee860d2` |
| F1–F3 | Média | Alertas: a DLT dispara pelo nível (não pelo aumento), o primeiro evento de um contador novo é perdido pelo `increase()`, e faltam alertas de divergência com o provedor, *leases* vencidos e atrasos | Confirmados na leitura | **PR 2** (alertas e SLOs) | — | — |

**Áreas que as revisões conferiram sem achar defeito:** cobrança dupla, fronteiras de transação, `UNKNOWN`, valores e moeda, *fencing* do relay e do worker, Inbox, ordem dos *locks* do Inventory, máquinas de estado, propagação de trace e MDC, cardinalidade das métricas, nomes das métricas nas consultas PromQL, portas do Compose e SQL dinâmico.

## 3. Pendências resolvidas

| Pendência | O que era | Correção | Evidência | Commit |
|---|---|---|---|---|
| PEND-AUD-01 | Uma exceção não classificada do provedor deixava o pagamento `PROCESSING`, retomado a cada 30 s para sempre | `AttemptResult.Failed`: `UNKNOWN` com revisão manual na hora, *backoff* e reconciliação pela **mesma chave**; nunca `DENIED`, nunca segunda autorização | 2 testes vermelhos antes, verdes depois; `PaymentFlowIT` com o cenário `sim-bug-` (aprova, registra e falha) no MySQL: uma única cobrança | `936e7d3` |
| PEND-F5-01 | A reconciliação consultava a última hora inteira a cada minuto e **nunca** chegava aos pagamentos além dos 200 mais antigos | *Checkpoint* com paginação *keyset* `(finalized_at, id)` e índice (payments 0008); cada pagamento é conferido uma vez; para antes de um provedor sem resposta | `ReconcilePaymentsUseCaseTest` (5) e `PaymentWorkerIT` no MySQL (a 2ª execução confere 0 pagamentos, e a divergência continua reportada) | `eccc092` |
| E2E-15 | Só havia prova por composição | Teste único de ponta a ponta pelo relay real, sem ponto de falha no código de produção (seção 4) | `ReliabilityIT.aRelayThatDiedAfterTheBrokerAckRepublishesAndTheSagaIgnoresTheDuplicate` | `c982f0d` |
| PEND-F1-03 | Senha ausente aparecia como "Access denied" | Teste provou a causa: o *binder* deixa o *placeholder* literal como senha. `DatabaseCredentialsGuard` barra o pool antes de conectar, sem imprimir o valor | `DatabaseCredentialsGuardTest` (5); os ITs dos serviços com Testcontainers provam que não há falso positivo | `975a227` |
| PEND-F1-04 | *Helpers* de teste duplicados | *Codec* UUID↔`BINARY(16)` único por módulo (`BinaryUuids` no Orders; Payments e E2E pela classe base) | Mesmos testes, mesma contagem | `cfd6dae`, `1557dc5` |
| PEND-F6-02 | Erros RFC 9457 sem `traceId` | Membro `traceId` em todos os `ProblemDetail` dos três serviços | 400, 404 e 409 reais em `OrderApiIT`, `InventoryApiIT` e `PaymentFlowIT`; `ApiExceptionHandlerTest` | `ed2afc0` |
| PEND-F6-08 | O appender `2.34.0-alpha` não tinha teste no CI | Teste com o `logback-spring.xml` real e um exportador em memória: registro exportado, correlação com trace e span, MDC configurado sim, MDC não listado não | `OpenTelemetryLogExportIT` | `df23043` |

## 4. Decisões tomadas nesta entrega

- **E2E-15 sem ponto de falha injetável.** A autorização permitia um *failpoint* restrito a testes, "caso seja a forma mais segura e determinística". Não foi necessário. O estado que um relay morto deixa entre o *ack* e o `SENT` é inteiramente dado pelo banco: linha `IN_FLIGHT`, *lease* de outro dono vencido, evento já no Kafka. O teste cria esse estado e deixa o relay vivo agir. O *crash* real de um processo naquele instante já é provado no nível do relay. Assim, nenhum código de teste vai para produção.
- **`traceId` por serviço, não num *advice* compartilhado.** A primeira tentativa, um `ResponseBodyAdvice` no `messaging-support`, foi barrada pelo `MessagingSupportArchitectureTest`: a decisão D4 proíbe dependência web no módulo compartilhado. A regra foi mantida.
- **Sem módulo `test-support` entre serviços.** Acoplaria os testes de serviços independentes por causa de *helpers* de duas linhas. A duplicação foi removida dentro de cada módulo.
- **PEND-AUD-01 mais estrita que o critério P7-01:** nenhuma retomada antes da revisão manual, e *backoff* exponencial em vez de uma tentativa a cada *lease*.

## 5. Gate executado

Todos no Claude Code, com os bancos e o Kafka reais.

| Verificação | Resultado |
|---|---|
| `./mvnw clean verify` no commit `09ee230` (*worktree* limpo; término 2026-12-15T10:04:09Z; 15:36) | **512 testes, 0 falhas**, BUILD SUCCESS. Unitários e de arquitetura: 103 (`messaging-support`) + 78 (Orders) + 59 (Inventory) + 46 (Payments) + 10 (`ops-cli`) = **296**. Integração: 60 + 41 + 55 + 30 + 6 = **192**. E2E: 4 (`SagaFlowsIT`) + 5 (`SagaResilienceIT`) + 10 (`ReliabilityIT`) + 5 (`SagaObservabilityIT`) = **24**. Baseline de `main` `db544e5`: 487 → **+25 testes** |
| SpotBugs | **0 achados** nos 5 módulos de código, sem exclusão nova |
| Spotless | Sem violações |
| JaCoCo (informativo, linhas / ramos) | `messaging-support` 79,8% / 73,6%; Orders 92,7% / 77,1%; Inventory 94,4% / 82,0%; Payments 88,2% / 75,3%; `ops-cli` 75,8% / 59,1% |
| Smoke funcional (`smoke-test.sh --with-services`, volumes novos, perfis `demo,observability`, *jars* do gate) | **70/70** |
| Smoke de observabilidade (`observability-smoke.sh`) | **33/33**; 60 de 63 consultas dos dashboards com dados logo após o tráfego (as 3 vazias: DLT, replays e duplicatas, que não ocorreram) |
| Falha rápida sem senha (*jar* real do Orders) | Variável ausente: sai com código 1 e `Database password ... is not set (${ORDERS_DB_PASSWORD} was never resolved)`. Variável vazia: `... is not set (empty)`. Nenhum "Access denied" |
| `actionlint` 1.7.12, `shellcheck` (todos os scripts), `check-image-versions.sh` | Sem achados |
| gitleaks (`check-secrets.sh`, encadeado com `&&` antes de cada commit) | Sem vazamentos em todos os commits |
| Links relativos e blocos Mermaid | 534 links, 0 quebrados; Mermaid sem falhas |

**Testes que falharam antes da correção (vermelho → verde):**
- PEND-AUD-01: 2 testes de `PaymentUseCasesTest`;
- M1: `anUnclassifiedFailureAfterALongOutageIsRetriedUntilItsOwnLimit`;
- L3: `anIntegrityViolationIsSemanticAtOnceButADuplicateKeyIsRetried`;
- PEND-F6-08: o primeiro `OpenTelemetryLogExportIT` falhou por um defeito do próprio teste, que lia o exportador depois do `close()`, quando o `shutdown()` já o limpa. Corrigido e reexecutado.

**Mudanças de API, mapeadas para não se perderem na leitura do diff:**
- `PaymentDiagnostics.finalizedSince` virou `finalizedAfter`, com posição *keyset*;
- `runOnce` lança `AttemptsFailedException`;
- `AttemptResult.Failed` é um resultado novo;
- os `ApiExceptionHandler` ganharam o `MessageTracing` no construtor.

## 6. Riscos residuais desta entrega

- **Alertas (F1–F3):** os limiares e as expressões ainda são os de demonstração. Ficam para a PR 2, junto com os SLOs medidos.
- **Checkpoint da reconciliação em memória:** depois de um restart, a última hora é conferida de novo. É seguro (uma decisão do provedor é imutável), e o custo tem limite (`check-limit` por execução).
- **E2E-15:** prova o estado deixado por um relay morto, não a morte do processo naquele instante exato; esta última é provada no nível do relay.
