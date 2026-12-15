# Revisão final — PR 2: segurança, arquitetura, performance e SLOs

> Registro da segunda das três entregas da revisão final. Base: `main` `06b978b` (merge do PR #41). Tudo foi executado no ambiente de nuvem do Claude Code, com MySQL 8.4.13, PostgreSQL 18.7 e Kafka 4.3.2 reais (Testcontainers e Compose). Nada foi executado no notebook pessoal.

## 1. Como a revisão foi feita

- **Três revisões independentes**, só leitura e em paralelo, cada uma com o próprio escopo:
  - **A:** segurança, APIs, bancos e pagamentos;
  - **B:** arquitetura, Kafka, consistência e confiabilidade;
  - **C:** performance, observabilidade, métricas e alertas.
- **Triagem antes de corrigir.** Cada achado foi conferido no código. Os defeitos de código ganharam um teste que falha antes da correção, e a falha foi observada em todos os casos.
- **Medição antes de otimizar.** Os *hot spots* apontados pelo revisor C foram medidos na stack real. Só foi corrigido o que a medição mostrou limitar o sistema (seção 6).
- **O que não mudou:** a Saga coreografada, os contratos Kafka, os bancos exclusivos e os mecanismos de confiabilidade. Nenhuma verificação foi desligada, e nenhuma exclusão foi adicionada ao SpotBugs.

## 2. Segurança (revisor A)

| ID | Severidade | Achado | Verificação | Correção | Teste de regressão | Commit |
|---|---|---|---|---|---|---|
| F1 | Média | A API escutava em todas as interfaces | Confirmado | `server.address` padrão `127.0.0.1` | Smoke: a API recusa conexão no endereço da bridge, onde a porta de gerenciamento responde | `2b518e9`, `3b52c77` |
| F7 / PEND-F6-03 | Média | Actuator na porta da API; o filtro de observação olhava a URI crua (`//actuator` escapava) | Confirmado | Porta de gerenciamento por serviço (9081 a 9083); a porta da API devolve 404 em `/actuator/**`; o filtro usa o caminho despachado | `*FoundationIT` (3), `SagaObservabilityIT`, `ObservabilityComponentsTest`, smoke | `2b518e9` |
| F2 | Média | `GET /api/v1/payments` expunha nome de exceção e mensagem do provedor | Confirmado em `PaymentFlowIT` | Códigos estáveis `UNCLASSIFIED_PROVIDER_FAILURE` e `PROVIDER_AMOUNT_MISMATCH`; o detalhe fica só no log | `PaymentFlowIT` (o corpo não contém `java.`, `Exception` nem `SQL`) | `be4af16` |
| F3 | Alta | A consulta de status não trazia o valor: um `UNKNOWN` podia ser fechado com uma decisão registrada para **outro valor** | Confirmado na leitura | `ProviderStatus.Found` carrega o valor; divergência → `Failed(PROVIDER_AMOUNT_MISMATCH)` e revisão manual; alerta `PaymentProviderUnclassifiedFailure` | `PaymentUseCasesTest.aDecisionRecordedForAnotherAmountIsNeverAccepted`, `ReconcilePaymentsUseCaseTest.aDecisionRecordedForAnotherAmountIsReported`, `alerts-test.yml` | `be4af16`, `7766771` |
| F4 | Média | O *checkpoint* da conferência com o provedor podia pular um commit tardio e parava no primeiro pagamento sem resposta | Confirmado na leitura | Só lê pagamentos finalizados há mais de `settle-lag` (1 min); os sem resposta são consultados de novo sem segurar o *checkpoint* e reportados ao sair da janela | `ReconcilePaymentsUseCaseTest` (3 novos), `PaymentWorkerIT` | `be4af16` |
| F5 | Média | O `ops-cli` reenviava para o tópico indicado num cabeçalho que qualquer produtor da DLT controla | Confirmado: teste vermelho | O destino precisa ser o tópico que dá nome à DLT | `ReplayPolicyTest.aForgedOriginHeaderCannotRedirectTheReplayToAnotherTopic`, `DltReplayerIT` | `b9a7900` |
| F6 | Média | Corpo de requisição sem limite | Confirmado: um JSON válido de 20 KiB era aceito com 201 | `RequestBodyLimit` (16 KB, `Content-Length` e *chunked*) → 413 RFC 9457 | `OrderApiIT` (declarado e *chunked*), `InventoryApiIT` | `527bd9d` |
| F8 | Média | `GRANT ALL ON orders_db.*`: `_` é curinga, e o usuário podia criar `orders1db` | Confirmado: teste vermelho | Nome escapado e privilégios listados, sem `ALL` e sem `GRANT OPTION` | `SharedMySqlIsolationIT` (2 novos); stack recriada com volumes novos e Liquibase aplicado | `2315655` |
| F9 | Baixa | CI: *actions* por *tag*, token persistido no checkout, imagem do gitleaks por *tag*, distribuição do Maven sem *checksum* | Confirmado | SHAs de commit, `persist-credentials: false`, *digest* e `distributionSha256Sum` | `actionlint`; o *wrapper* falha com SHA errado (testado) | `185977a` |
| F10 | — | Sem autenticação na v1 | Já aceito no ADR-015 | Mantido | — | — |

**Dependências Java.** O GitHub Advisory Database global não é acessível desta sessão. Por isso, o `scripts/check-dependency-vulnerabilities.sh` (scanner OSV com o `ComparableVersion` do Maven) cruza a árvore resolvida com a base do OSV.

| Antes | Depois |
|---|---|
| 6 avisos em *runtime*, todos transitivos do `kafka-clients` 4.4.0: `snappy-java` 1.1.10.7 (GHSA-gwq9-9ffj-mvrv HIGH, GHSA-q233-g92q-qxp6 HIGH, GHSA-xqrx-qh46-34m7 MODERATE) e `lz4-java` 1.11.2 (GHSA-mcr4-qmvw-px4g HIGH, GHSA-gm45-99xc-r7wv MODERATE, GHSA-343h-94h5-c4wr LOW) | `snappy-java` 1.1.10.9 e `lz4-java` 1.11.4 fixados no `dependencyManagement`: **0 avisos** em 156 dependências de *runtime* e 207 de teste |

O appender `opentelemetry-logback-appender-1.0` 2.34.0-alpha não tem aviso conhecido. O sufixo *alpha* se refere à API de instrumentação, e o comportamento usado é coberto pelo `OpenTelemetryLogExportIT` desde a PR 1. Nenhuma outra versão foi alterada.

**Imagens Docker** (Trivy, HIGH e CRITICAL, base do Trivy pelo espelho do Docker Hub):

| Imagem | HIGH+CRITICAL | CRITICAL | Com correção no fornecedor |
|---|---|---|---|
| `apache/kafka:4.3.2` | 21 | 1 | 21 |
| `grafana/grafana:13.4.0` | 9 | 0 | 9 |
| `jaegertracing/jaeger:2.20.0` | 39 | 0 | 39 |
| `kafbat/kafka-ui:v1.5.1` (perfil `tools`) | 13 | 2 | — |
| `mysql:8.4.13` | 35 | 2 | — |
| `postgres:18.7` | 104 | 2 | 38 |
| `grafana/loki`, `otel/opentelemetry-collector-contrib`, `prom/prometheus` | 0 | 0 | — |

"—" = a contagem de corrigíveis não foi registrada para essa imagem.

Os achados estão em pacotes do sistema operacional, no Go *stdlib* de binários auxiliares e em *jars* embutidos. Nenhum está no código do projeto. Todas as imagens já estão no *patch* mais recente da própria linha, e o Jaeger fica na 2.20 por compatibilidade com o Grafana (ADR-010). Trocar de linha só para zerar o relatório seria uma atualização em massa sem validação, o que a autorização proíbe. O risco é aceito para a demonstração local: todas as portas ficam em `127.0.0.1` (ADR-015) e o Kafka UI só sobe no perfil `tools`.

## 3. Arquitetura (revisor B)

| ID | Severidade | Achado | Decisão | Teste ou evidência | Commit |
|---|---|---|---|---|---|
| D1 | Média | O ArchUnit do Orders não cobria os *listeners* Kafka; o `ops-cli` não tinha regra nenhuma | Corrigido: *listeners* só alcançam persistência por caso de uso; o `ops-cli` só pode usar JDK, Kafka, Jackson e SLF4J (sem `java.sql`) | `HexagonalArchitectureTest`, `OpsCliArchitectureTest` | `5189b2c` |
| D2 | Média | `CANCELLATION_PENDING` sem invariante no domínio e no banco | Corrigido: INV-14 no `Order` e CHECK na migration orders 0008 (com `COALESCE`, porque um CHECK `NULL` passa no MySQL) | `OrderTest` (vermelho antes), `OrderApiIT`, `OrderSagaEventsIT` | `15ca204` |
| D3 | Média | O Orders só testava o contrato do evento que produz | Corrigido: fixtures dos 4 eventos consumidos, validadas contra o JSON Schema **e** contra o desserializador; cada violação precisa ser rejeitada pelos dois | `ConsumedEventContractTest` (17) | `0b19184` |
| D4 | Baixa | Verificações de "mesmo fato" desiguais entre serviços | Pendência registrada (PEND-F7-02) | — | — |
| D5 | Info | Nomes `order_id` e `saga.order.id` no `messaging-support` | *Trade-off* aceito: é o identificador de correlação da saga, não uma regra de domínio | — | — |
| D6 | — | Classificar `IllegalStateException` como `SEMANTIC` | **Rejeitado:** um estado corrompido fica `TECHNICAL` de propósito, para permitir replay depois da correção (comentário em `Payment.checkInvariants`) | — | — |
| D7 | Baixa | `state-machines.md` §2 e §5 divergiam do código | Corrigido | Leitura de `ReserveStockUseCase` e `ReservationTransitions` | `294fde9` |
| D8 | Baixa | *Outcomes* do Payments como *strings* | Pendência registrada (PEND-F7-03) | — | — |
| D9 | Info | `causationId` de `orders.created` não verificado; nenhum consumidor cruza `aggregateId` com o *payload* | Pendência registrada (PEND-F7-04) | — | — |

**Matriz de conformidade.**

| Decisão aprovada | Estado | Evidência |
|---|---|---|
| Java 21, Spring Boot 4.2.0 | Conforme | `pom.xml`, Maven Enforcer |
| Saga coreografada, sem orquestrador e sem HTTP entre serviços | Conforme | Nenhum cliente HTTP entre serviços; ArchUnit; E2E |
| Bancos exclusivos (Orders e Payments em MySQL, Inventory em PostgreSQL) | Conforme, e reforçado | `SharedMySqlIsolationIT`, `PostgresLeastPrivilegeIT`, grants explícitos |
| DDD e arquitetura hexagonal | Conforme, e reforçado | `HexagonalArchitectureTest` (3 serviços) e `OpsCliArchitectureTest`; domínio sem *framework* |
| Regras fora de *controllers* e *listeners* | Conforme | ArchUnit (D1) |
| Outbox, Inbox, *lease* e *fencing* | Conforme | `AbstractOutboxRelayIT` (MySQL e PostgreSQL), ITs de Inbox |
| DLT, replay auditado (ADR-017) | Conforme, e reforçado | F5 |
| Reconciliação e compensações | Conforme, e reforçado | F3, F4, INV-14 |
| Contratos Kafka v1 inalterados | Conforme | Nenhum schema alterado; testes de contrato dos dois lados |
| `messaging-support` só com infraestrutura genérica (D4) | Conforme | `MessagingSupportArchitectureTest`. O limite de corpo HTTP ficou nos serviços para não pôr dependência web no módulo compartilhado |

## 4. Observabilidade e alertas (revisor C e PEND-F6-04, PEND-F7-01)

| ID | Achado | Correção | Evidência | Commit |
|---|---|---|---|---|
| N1 | Crítico: o histograma de `saga.duration` parava em 30 s; `SagaDurationSlow` nunca disparava | Tetos (`maximum-expected-value`) e *buckets* de SLO por métrica | `promtool`, consultas ao vivo | `2b518e9` |
| N2 | *Gauges* voltam a 0 num restart e ficam parados quando a atualização falha | `keep_firing_for` nos alertas de negócio; resíduo documentado | `alerts-test.yml` (restart com `PARKED`) | `7766771` |
| N3 | O alerta de backlog por contagem dispara sob carga sem falha | Alerta por idade | `alerts-test.yml` (400 eventos pendentes há 3 s não disparam) | `7766771` |
| N4, N5 | O *lag* não cresce com o serviço fora; a doc citava o status `SENT` | Documentado | `observability.md` | `294fde9` |
| N6 | Não há métrica de atraso de consumo | Pendência (PEND-F7-05) | — | — |
| F1 | A DLT disparava pelo nível retido | Chegadas novas por `saga_dlt_published_total`; nível só como informação | `alerts-test.yml` | `7766771` |
| F2 | O `increase()` perdia o primeiro evento de um contador novo | Série nova também dispara, com a guarda de *scrape* anterior | `alerts-test.yml` | `7766771` |
| F3 | Faltavam alertas de divergência com o provedor, *leases* e atrasos | Criados, mais `CompensationStalled` e `PaymentProviderUnclassifiedFailure` | `alerts-test.yml` | `7766771` |
| Novo | A *tag* `job` do temporizador de reconciliação virava `exported_job` no Prometheus; regras e dashboards agrupavam pelo *job* de coleta | *Tag* `task` | `SagaStepObserverTest` | `7766771` |
| Novo | Um contador antigo parecia novo por uma janela depois de um restart do Prometheus | `and on (service) up offset <janela>` | `alerts-test.yml` | `7766771` |
| Novo | SLIs e alertas em grupos diferentes: o alerta lia o SLI do ciclo anterior ou do atual (mesma entrada, dois resultados) | Mesmo grupo, avaliação em ordem | `alerts-test.yml`, 3 execuções idênticas | `7766771` |
| Novo | A idade do outbox era recalculada no *scrape* e crescia até 30 s depois da publicação | Idade medida na fotografia | `OutboxMaintenanceJobTest` (esperava 2 s, era 27 s) | `67fe4ec` |
| Novo | O Jaeger foi morto 2 vezes por falta de memória durante o benchmark (cgroup de 384 MiB; `dmesg`), e todos os traces se perderam. O *all-in-one* guarda até 100.000 traces de ~45 KB | `observability/jaeger.yaml` (a configuração padrão da 2.20.0 com `max_traces: 2000`) e `GOMEMLIMIT` | Smoke de observabilidade (o check de reinícios falhou antes); 3.603 sagas depois: memória estável em ~157 MiB, sem reinício | `48bf975` |

SLIs, SLOs e cada alerta, com finalidade, expressão, valor inicial e calibração: [docs/operations/slos.md](../../operations/slos.md).

## 5. Performance

Método, ambiente, cenários e todos os números: [performance-baseline.md](performance-baseline.md). Resultados brutos: [benchmark/](benchmark/). Resumo da bateria final (k6 a taxa constante; quantis tirados dos histogramas dos próprios serviços):

| Cenário | Taxa | Saga p50 / p95 | HTTP servidor p95 | Drenagem |
|---|---|---|---|---|
| `light` | 5/s | 1,45 s / 2,06 s | 21 ms | 2,1 s |
| `moderate` | 20/s | 1,52 s / 2,14 s | 13 ms | 2,0 s |
| `hot-product` (1 produto) | 20/s | 1,49 s / 2,11 s | 12 ms | 2,0 s |
| `many-products` (200) | 20/s | 1,50 s / 2,13 s | 11 ms | 2,0 s |
| `denied` (compensação) | 10/s | 1,50 s / 2,20 s | 12 ms | 2,1 s |
| `insufficient-stock` | 10/s | 0,58 s / 0,89 s | 11 ms | 1,0 s |
| `kafka-outage` (30 s congelado) | 10/s | 1,73 s / 28,9 s | 11 ms | recuperação em 42 s |

**Defeito encontrado pela medição:** o worker de pagamento processava um lote de 10 por segundo e limitava a saga a ~10 pagamentos/s. A 20 pedidos/s, o p95 da saga era 65,8 s, e a fila levava 70 s para esvaziar. Corrigido em `16a52b4`: o p95 caiu para 2,14 s e a drenagem para 2 s.

**Outros resultados:**
- A contenção no produto concorrido não apareceu a 20 pedidos/s.
- Nenhuma requisição falhou, nem com o Kafka congelado.
- O custo da instrumentação ficou abaixo do ruído do ambiente.

## 6. Decisões tomadas nesta entrega

- **Limite de corpo por serviço, não no `messaging-support`.** A decisão D4 mantém o módulo compartilhado sem dependência web (mesmo precedente da PR 1). O Payments não recebe corpo.
- **Sem atualização em massa.** Só foram fixadas as duas bibliotecas com aviso conhecido. As imagens com CVEs de sistema ficaram na versão testada, com o risco registrado.
- **SLOs como candidatos.** Os alvos vêm do benchmark de uma máquina; o documento separa métrica, SLI, SLO e alerta, e marca o que exige tráfego real.
- **Correção de performance só com medida antes e depois.** Os *hot spots* apontados pelo revisor C que a medição não confirmou (pool de 5 conexões, concorrência 1 por *listener*, *lock* da linha de estoque, *scheduler* de 4 *threads*) ficaram como estão. Nenhuma *thread* esperou conexão em regime.
- **D6 rejeitado** (seção 3), com o motivo registrado no código.
- **README público:** só correções factuais (portas do Actuator). A reformulação é da PR 3, sem a linguagem de fases.

## 7. Gate executado

Tudo no Claude Code, com os bancos e o Kafka reais.

| Verificação | Resultado |
|---|---|
| `./mvnw clean verify` em `ba06cf6` (*worktree* limpo; término 2026-12-15T12:59:58Z; 16:35 min) | **550 testes, 0 falhas**, BUILD SUCCESS. Unitários e de arquitetura: 107 (`messaging-support`) + 97 (Orders) + 59 (Inventory) + 54 (Payments) + 13 (`ops-cli`) = **330**. Integração: 60 + 44 + 56 + 30 + 6 = **196**. E2E: **24**. Baseline de `main` `06b978b`: 512 → **+38 testes** |
| Commits depois do gate | `48bf975` (configuração do Jaeger e Compose) e documentação, sem código Java; validados pelos smokes abaixo |
| SpotBugs | **0 achados** nos 5 módulos de código, sem exclusão nova. Um achado real (`CT_CONSTRUCTOR_THROW` no `RequestBodyLimit`) foi corrigido com `final`, não com exclusão |
| Spotless | Sem violações |
| JaCoCo (informativo, linhas / ramos) | `messaging-support` 81,5% / 74,3%; Orders 92,9% / 80,2%; Inventory 94,5% / 81,1%; Payments 88,3% / 75,1%; `ops-cli` 76,0% / 59,9% |
| Smoke funcional (`smoke-test.sh --with-services`, perfis `demo,observability`, *jars* do código final, stack recriada com volumes novos) | **76/76** (eram 70: +3 "sem Actuator na porta da API" e +3 "API só em loopback") |
| Smoke de observabilidade | **34/34** depois da correção do Jaeger (antes dela, 33/34: o check de reinícios pegou o OOM); 61 de 63 consultas dos dashboards com dados |
| Regras de alerta (`check-alert-rules.sh`) | `promtool check`: 37 regras; `promtool test`: aprovado |
| Alertas na stack real | `OutboxEventsWaiting` disparou e resolveu; `DeadLetterNewArrivals` disparou com um registro de contrato inválido ([slos.md](../../operations/slos.md) §5) |
| Benchmarks | 3 baterias de 7 cenários e 2 variantes de instrumentação (seção 5) |
| Scanner OSV (`check-dependency-vulnerabilities.sh`) | 0 avisos em 156 dependências de *runtime* |
| `actionlint` 1.7.12, `shellcheck` (todos os scripts), `check-image-versions.sh`, `docker compose config` | Sem achados |
| gitleaks (`check-secrets.sh`, encadeado com `&&` antes de cada commit) | Sem vazamentos |

**Testes que falharam antes da correção (vermelho → verde):**
- F5: `ReplayPolicyTest`;
- F6: `OrderApiIT` (um corpo de 20 KiB era aceito com 201);
- F8: `SharedMySqlIsolationIT` (o usuário criou `orders1db`);
- D2: `OrderTest`;
- desempenho: `PaymentWorkerTest` (3 de 4);
- *gauge*: `OutboxMaintenanceJobTest` (2 de 2);
- *tag* `task`: `SagaStepObserverTest`;
- falsos positivos de alertas: `alerts-test.yml`.

**Defeito introduzido e corrigido dentro da entrega:** o *helper* `http404` do E2E não declarava `IOException`, e o CI do *push* de `294fde9` falhou na compilação. Corrigido em `6bb3109`; desde então, todos os módulos são compilados antes de cada *push*.

**Mudanças de API, mapeadas para não se perderem na leitura do diff:**
- `ProviderStatus.Found` ganhou `amountCents`;
- `PaymentDiagnostics.finalizedAfter` ganhou `finalizedUntil`;
- `ReconcilePaymentsUseCase` recebe `settleLag`;
- `PaymentReconciliationReport` ganhou `unanswered` e `expiredUnconfirmed`;
- `PaymentsProperties.Worker` ganhou `maxBatchesPerPoll`;
- a *tag* da métrica `saga.reconciliation` passou de `job` para `task`.

## 8. Riscos residuais e pendências desta entrega

- **CVEs das imagens de terceiros** (seção 2): dependem dos fornecedores. Ficam em PEND-F7-06, para revisar a cada *patch* das linhas fixadas.
- **SLOs candidatos:** calibrados numa máquina compartilhada. Precisam de tráfego real ([slos.md](../../operations/slos.md) §6).
- **Partida a frio:** logo depois de um reinício, as sagas levam até ~27 s (*rebalance* e JIT), sem perda ([performance-baseline.md](performance-baseline.md) §5).
- **Achados de baixa severidade registrados sem correção:** D4, D8 e D9 (PEND-F7-02 a F7-04) e N6 (PEND-F7-05).
- **Fora desta entrega, por decisão do responsável:** licença (PEND-GOV-04) e limpeza de branches (PEND-GOV-07).

