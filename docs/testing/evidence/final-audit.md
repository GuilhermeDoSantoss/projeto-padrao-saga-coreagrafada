# Auditoria final de engenharia (2026-12-31)

> Objetivo: provar que qualquer pessoa consegue clonar o repositório, seguir o README e executar o sistema de ponta a ponta. Base auditada: `main` [`5c099f1`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/5c099f1). Correções no branch `claude/final-audit-fixes`.

## 1. Ambiente e método

| Item | Valor |
|---|---|
| Máquina | Nuvem, Ubuntu 24.04.5, 4 vCPUs, 16 GB de RAM |
| Ferramentas | OpenJDK 21.0.13, Docker 29.9.3, Compose v5.7.1, bash 5.2 |
| Usuário | Conta Linux nova, sem privilégio de root, só no grupo `docker` |
| Ponto de partida | Clone novo do GitHub, `~/.m2` vazio, nenhuma imagem nem volume Docker |
| Execução | Os blocos `bash` da seção "Como executar" do README, na ordem, sem adaptação |

1. **Primeira instalação limpa** (`5c099f1`): README inteiro, os três desfechos, smoke tests, falha longa com replay.
2. **Revisão adversarial**: quatro revisores independentes (mensageria, serviços e APIs, pagamentos, execução local). Cada achado foi reproduzido ou descartado antes de virar correção.
3. **Correções**, cada uma com um teste que falha sem ela.
4. **Quinto revisor**, só sobre o diff das correções.
5. **Segunda instalação limpa**, com o código corrigido, e exercícios de falha na stack real.

**O que não foi possível validar aqui:** macOS, Windows/WSL e uma máquina com 4 GB. O bash 3.2 (versão do macOS) foi executado de verdade, e o endereço de rede do Docker Desktop foi simulado. As ferramentas BSD do macOS, não.

## 2. Defeitos encontrados e corrigidos

Nenhum crítico: não há caminho para cobrança dupla, `UNKNOWN` virar recusa, venda acima do estoque ou devolução repetida.

### 2.1 Execução local

| ID | Severidade | Problema em `5c099f1` | Como foi reproduzido | Correção | Teste |
|---|---|---|---|---|---|
| D-1 | **Alta** | No bash 3.2 do macOS, o primeiro comando de infraestrutura do README falhava | `bash:3.2`: `orders: unbound variable`, saída 1 | `scripts/lib.sh` sem *arrays* associativos | `test-local-scripts.sh` em bash 3.2, no CI |
| D-2 | **Alta** | No Docker Desktop (WSL, macOS, Linux) os serviços não subiam: a porta de gerenciamento era ligada a um endereço que não é da máquina | *Stub* do `docker network inspect` com *gateway* remoto | O *gateway* só é usado se for um endereço local; senão, `127.0.0.1` | idem |
| D-3 | Média | Depois de um reboot, `stop-services.sh` matava um processo alheio que herdou o PID, e `start-services.sh` não iniciava o serviço | PID de um `sleep` no arquivo: o processo foi encerrado | O PID só vale se a linha de comando for a do jar do serviço | idem |
| D-4 | Média | As portas do `.env` não chegavam aos scripts, e trocar a porta de um banco não mudava a URL | `.env` alterado | Os scripts leem as mesmas variáveis; as URLs do `.env` acompanham as portas | idem, mais smoke completo com 9 portas trocadas |
| D-5 | Baixa | `start-services.sh` podia dar como pronto um serviço morto, se outro processo respondesse na porta | Análise e *stub* | Confere porta livre antes e processo vivo depois | idem |
| D-9 | Baixa | O MySQL ficava `healthy` sem os bancos quando o script de criação falhava | Senha com caractere inválido: `healthy`, 0 bancos | O *health check* entra em cada banco com o usuário e a senha do serviço; `infra-up.sh` explica o que fazer | Reexecução: `unhealthy` com a causa |
| D-8 | Baixa | `date +%N` não existe no `date` do macOS antigo | Análise | `$RANDOM` | — |

### 2.2 Serviços

| ID | Severidade | Problema em `5c099f1` | Causa | Correção | Teste (falha sem a correção) |
|---|---|---|---|---|---|
| A-1 | Média | Dois ajustes de estoque simultâneos com a mesma chave: o segundo recebia `409 INSUFFICIENT_AVAILABLE_STOCK`, embora o ajuste tivesse sido aplicado (19 de 20 rodadas ao vivo) | A chave só era consultada antes do *lock* | Nova consulta depois do *lock* | `InventoryApiIT.concurrentRemovalsWithTheSameKey…` |
| A-2 | Média | Conexão perdida no meio da transação respondia 500 | A falha do *rollback* encobre a original, com outro tipo | 503; `Retry-After` só quando repetir é seguro | `OrderApiIT.aConnectionKilled…`, `ApiExceptionHandlerTest` |
| B-1 | Média | Um consumidor parado por erro fatal da JVM ficava invisível: o serviço parecia saudável sem consumir | O Spring Kafka não reinicia o *container* nesse caso | Componente `kafkaListeners` na *liveness* | `KafkaListenersHealthIndicatorIT` |
| C-1 | Média | Provedor com **outro valor** registrado: nenhum log, contador ou alerta | A consulta dá certo, então o alerta de falha não a via | Log ERROR com os dois valores, contador e alerta `PaymentProviderAmountMismatch` | `PaymentWorkerIT`, `alerts-test.yml` |
| C-2 | Média | Uma exceção inesperada na consulta encerrava a reconciliação e congelava os *gauges* | Só um tipo de exceção era tratado | Conta como "sem resposta" | `ReconcilePaymentsUseCaseTest` |
| C-3 | Média | Acima de ~3 pagamentos/s, decisões finais saíam da janela de conferência sem aviso | Limite de 200 por minuto | 2.000 por execução com orçamento de tempo; atraso medido e perda avisada | idem |
| B-2 | Baixa | `ops-cli replay … --reason --dry-run` publicava de verdade | `--dry-run` virava o valor de `--reason` | Opção sem valor é erro de uso | `OpsCliArgumentsTest` |
| B-3 | Baixa | Mensagem `null` retentada por ~91 s e oferecida para replay | Classificada como erro técnico | Erro de contrato: vai direto para a DLT | `EnvelopeReaderTest` |
| B-5 | Baixa | `ops-cli` com DLT ou registro inexistente terminava com sucesso | Ausência não conferida | Erro claro, saída 1 | `DltReplayerIT` |
| C-4 | Baixa | Um segundo worker de pagamento não achava trabalho: o primeiro travava todas as linhas vencidas | Consulta com `OR` e ordenação fora do índice | Uma consulta indexada por status | `PaymentWorkerIT` |
| C-5 | Baixa | Referência do provedor maior que a coluna prenderia o pagamento em `PROCESSING` (latente) | Sem validação no domínio | 1 a 64 caracteres | `PaymentTest` |
| A-4 | Baixa | Caractere NUL em `reason` respondia 500 | Validação ausente | 400 | `InventoryApiIT` |
| A-5 | Baixa | Corpo *chunked* grande demais dentro de um campo respondia 400 | Exceção embrulhada pelo leitor de JSON | 413 | `OrderApiIT` |
| A-6 | Baixa | Parâmetro obrigatório ausente sem código próprio | — | `MISSING_PARAMETER` | `InventoryApiIT`, `PaymentFlowIT` |

### 2.3 Encontrados pelo quinto revisor nas próprias correções

| ID | Severidade | Problema | Correção |
|---|---|---|---|
| E-1 | Média | Um provedor que expira em poucas chaves gastava todo o tempo da conferência | Essas consultas usam no máximo metade do tempo |
| E-2 | Média | Depois de o serviço ou o banco ficar parado por mais de 1 h, pagamentos podiam sair da janela sem aviso; o contrário (aviso falso) também acontecia | O aviso depende de existir pagamento entre o ponto conferido e a janela |
| E-3 | Baixa | Serviço iniciado por um link simbólico não era parado pelo caminho real | Caminho físico |
| E-4 | Baixa | O *health check* do PostgreSQL aceitava senha errada (a imagem confia em `127.0.0.1`) | Conexão pelo endereço do *container* |
| E-5 | Baixa | O comando do README com `source scripts/lib.sh` não funcionava direito em zsh (já em `main`: ignorava o `.env`) | Compatível com zsh, testado em zsh 5.9 |
| E-6 | Baixa | O 503 de criação de produto (sem `Idempotency-Key`) sugeria repetir, o que podia duplicar o produto | Sem `Retry-After`, com a orientação de conferir o catálogo |
| E-7 | Baixa | Teste novo sensível a tempo | Repete o cenário com outra chave |

**Teste instável já existente:** `DeadLetterErrorHandlersIT.theOffsetIsNotCommitted…` falhava quando a primeira entrega demorava mais que a primeira sondagem (`NullPointerException` em vez de nova tentativa). Observado na suíte completa e corrigido.

### 2.4 Documentação

Versões (Spring Boot 4.2.1, Liquibase 5.0.5), número de regras de alerta, link quebrado para o log do alerta ao vivo (agora versionado), tópico inexistente descrito como `PARKED` (é retentado, verificado ao vivo), perfil `apps`, scripts e *job* que nunca existiram em `infrastructure-and-capacity.md`.

## 3. Segunda instalação limpa (commit `73c01e1`)

Usuário novo, clone do GitHub, `~/.m2` vazio, `docker system prune -af --volumes`. Os comandos foram extraídos do próprio README e executados na ordem.

| Passo do README | Tempo | Resultado |
|---|---|---|
| `scripts/init-env.sh` | < 1 s | ok |
| `scripts/infra-up.sh core observability` (com download das imagens) | 26 s | 8 contêineres de pé, tópicos criados |
| `./mvnw -DskipTests package` (com download das dependências) | 32 s | ok |
| `scripts/start-services.sh` | 21 s | 3 serviços prontos |
| `./mvnw clean verify` (com a stack no ar) | 16 min 33 s | **575 testes, 0 falhas** |
| `scripts/smoke-test.sh --with-services` | 2 min 36 s | **76/76** |
| `scripts/observability-smoke.sh` | 28 s | **34/34** |
| Pedido pelos exemplos de `curl` | 3 s | `CONFIRMED` |
| `scripts/demo-saga-flows.sh` | 10 s | os três desfechos conferidos |
| `scripts/demo-long-outage.sh` | 3 min 9 s | DLT, 1 replay auditado, segundo replay publica 0 |
| `scripts/stop-services.sh && scripts/infra-down.sh --volumes` | 2 s (serviços já parados) | nenhum contêiner, volume, rede, processo ou porta aberta restou |

- **O `clean` do Maven não derruba os serviços em execução**, embora apague os *jars* de que eles rodam: pedidos dos três desfechos, Swagger e erros de validação continuaram respondendo (Linux mantém o arquivo aberto).
- **Interrupção do ambiente:** na primeira tentativa, o Maven Central respondeu `429 Too Many Requests` ao download do Maven. Não é defeito do projeto. A repetição usou o espelho oficial `repo1.maven.org` pela variável `MVNW_REPOURL` do próprio *wrapper*.
- **Ambiente mínimo com outra configuração:** só `core`, nove portas trocadas no `.env`, bash 3.2 e *gateway* do Docker fora da máquina. Infraestrutura em 11 s, serviços em 15 s, smoke funcional completo sem falhas. As 3 conferências de *loopback* da API foram puladas, com aviso, porque o ambiente simulado não tinha outro endereço para testar.

**Desfechos na stack real** (`scripts/demo-saga-flows.sh`):

| Desfecho | Pedido | Estados finais |
|---|---|---|
| A — aprovado | `01a2ca88-84e6-74eb-99ef-ff7f44ac01f8` | pedido `CONFIRMED`, reserva `CONFIRMED`, pagamento `AUTHORIZED` |
| B — sem estoque | `01a2ca88-94fb-7270-a835-03cd2430a941` | pedido `CANCELLED`, reserva `REJECTED`, nenhum pagamento |
| C — recusado | `01a2ca88-a115-7389-bfb6-6644cbc39c02` | pedido `CANCELLED`, reserva `RELEASED`, pagamento `DENIED` |

Estoque: 3 unidades antes; 2 disponíveis, 0 reservadas e 1 vendida depois.

## 4. Gate no clone limpo

`./mvnw clean verify`, `BUILD SUCCESS`, término às 05:14Z. SpotBugs 0 e Spotless ok em todos os módulos.

| Módulo | Unitários e arquitetura | Integração |
|---|---|---|
| `messaging-support` | 109 | 62 |
| `orders-service` | 101 | 45 |
| `inventory-service` | 60 | 59 |
| `payments-service` | 62 | 32 |
| `ops-cli` | 14 | 7 |
| `e2e-tests` | — | 24 |
| **Total: 575** | **346** | **229** |

São 25 testes a mais que em `5c099f1` (550). Nenhum teste foi removido ou desabilitado.

## 5. Falhas na stack real

| Falha | O que aconteceu | Resultado |
|---|---|---|
| Kafka parado | `POST` do pedido responde 201; o evento fica no outbox | `CONFIRMED` 5 s depois da volta |
| MySQL parado | `POST` responde 503; a mesma `Idempotency-Key` depois da volta cria um único pedido | `CONFIRMED`, uma unidade vendida |
| PostgreSQL parado | O pedido é aceito e espera; a API de estoque responde 503 com `Retry-After` | `CONFIRMED` 5 s depois da volta |
| `kill -9` do Inventory e do Payments com 20 pedidos em andamento | Mais 2 pedidos com os dois fora do ar; 22 pedidos para 15 unidades | 15 confirmados, 7 cancelados, estoque `0/0/15`, no máximo um pagamento por pedido |
| Collector, Jaeger, Loki e Prometheus parados | 20 pedidos aceitos em 0,4 s | 20 confirmados; *readiness* `UP` nos três serviços |
| Todos os eventos de um pedido republicados, em ordem e em ordem inversa | A Inbox descarta as cópias | Mesmo estado, mesmo saldo, um pagamento |
| `payments.denied` com `eventId` novo para um pedido `CONFIRMED` | Log `ERROR` "Saga anomaly … state unchanged" e `saga_anomalies_total` nos dois serviços | Pedido e estoque intactos |
| Máquina reiniciada: serviços e contêineres mortos, arquivos de PID velhos, um PID reaproveitado por outro programa | Infraestrutura em 12 s, serviços em 15 s | Pedido pendente concluído; dados preservados; nenhuma migration reaplicada; o outro programa não foi tocado |
| PostgreSQL congelado por mais tempo que as retentativas | Evento na DLT; nada o reprocessa sozinho | 1 replay **manual** e auditado conclui o pedido; o segundo não publica nada |
| Serviço sem a senha do banco | Encerra com código 1: "Database password … is not set (`${PAYMENTS_DB_PASSWORD}` was never resolved) … `scripts/init-env.sh` generates it" | Não sobe com senha vazia nem padrão |

**Encerramento sem `--volumes`:** 11 s; ao subir de novo (7 s), os 3.526 pedidos continuavam lá.

**Carga** (`scripts/benchmark/run-benchmark.py`, uma execução por cenário, na mesma máquina da stack; é medição deste ambiente, não promessa de capacidade):

| Cenário | Pedidos aceitos e concluídos | Saga p50 / p95 | HTTP p99 (cliente) |
|---|---|---|---|
| 20 pedidos/s, produtos distintos | 1.201 de 1.201 | 1,51 s / 2,19 s | 26 ms |
| 20 pedidos/s, mesmo produto | 1.201 de 1.201 | 1,45 s / 2,13 s | 14 ms |
| 10 pedidos/s com o Kafka congelado por 30 s | 901 de 901 | 1,72 s / 29,3 s | 20 ms |

Dentro da variação da [linha de base](performance-baseline.md) de 15/12.

O replay da DLT é manual. O processamento é *at-least-once* com efeito único pela Inbox, não *exactly-once*.

## 6. Dependências e imagens

- **Bibliotecas Java** (`scripts/check-dependency-vulnerabilities.sh`, OSV): 156 dependências, 0 avisos (medido de novo em clone limpo, §9.2).
- **Imagens Docker** (Trivy 0.77.0, base de 2026-12-31, HIGH e CRITICAL):

| Imagem | HIGH + CRITICAL | CRITICAL | Onde está o CRITICAL |
|---|---|---|---|
| `apache/kafka:4.3.2` | 30 | 1 | `brotli-libs` do Alpine |
| `mysql:8.4.13` | 44 | 2 | `gosu` (Go *stdlib*, TLS) e `certifi` do Python |
| `postgres:18.7` | 117 | 2 | `gosu` e `libxml2` |
| `kafbat/kafka-ui:v1.5.1` (perfil `tools`, opcional) | 25 | 4 | Spring Boot 3.5 e WebFlux da própria ferramenta |
| `grafana/grafana:13.4.0` | 111 | 0 | — |
| `jaegertracing/jaeger:2.20.0` | 51 | 0 | — |
| `prom/prometheus:v3.17.0` · `grafana/loki:3.7.11` · `otel/opentelemetry-collector-contrib:0.167.0` | 12 · 5 · 0 | 0 | — |

Os números subiram desde 15/12 porque novos avisos foram publicados; nenhuma imagem mudou. Nenhum está no código do projeto. O Grafana 13.4.1 ([#49](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/49), integrado em 31/12) reduz de 111 para 98. O risco continua aceito **para a demonstração local**, com todas as portas em `127.0.0.1` (PEND-F7-06). Não use este Compose em produção.

## 7. Riscos residuais

- **macOS, Windows/WSL e 4 GB de RAM:** não testados em máquinas reais (PEND-FA-01).
- **`kafkaListeners` na *liveness*:** um registro que sempre provoque um `Error` da JVM causa reinícios em ciclo, porque erro fatal não vai para a DLT. É visível, e antes o consumidor parava sem aviso.
- **503 em comando sem `Idempotency-Key`** (criação de produto): o resultado pode ser desconhecido. A resposta orienta conferir o catálogo.
- **Tópico Kafka apagado à mão:** o evento fica sendo retentado (não vira `PARKED`) até o serviço que cria o tópico ser reiniciado. Está no [runbook de DLT](../../operations/dlt-runbook.md).
- **`start-services.sh` recria os logs em `.run/`** a cada início. O histórico fica no Loki quando o perfil `observability` está ativo.
- **CVEs das imagens de terceiros:** seção 6.

Esta auditoria reduz a chance de defeitos conhecidos. Não prova a ausência de outros.

## 8. Revalidação depois das atualizações de `main` (2027-01-02)

Entre 31/12 e 02/01, `main` recebeu Grafana 13.4.1 ([#49](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/49)), `maven-wrapper` 3.4.0 ([#50](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/50)), `snappy-java` 1.1.10.13 ([#52](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/52)) e springdoc 3.3.1 ([#51](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/51)) e chegou a [`eda1fa7`](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/commit/eda1fa7). O branch da auditoria incorporou `main` e foi validado de novo no commit `22252a8`. As seções 3 a 6 registram a execução de 31/12 e não foram alteradas.

### 8.1 Resultado

| Verificação | Resultado |
|---|---|
| `./mvnw clean verify`, clone limpo, término às 05:33:18Z (16 min 22 s) | **575 testes, 0 falhas**, nenhum ignorado: 346 unitários e de arquitetura, 205 de integração, 24 E2E |
| SpotBugs · Spotless · ArchUnit | 0 achados · sem violações · aprovado |
| `scripts/smoke-test.sh --with-services` | **76/76** |
| `scripts/observability-smoke.sh` (Jaeger 2.20.0, Grafana 13.4.1) | **36/36** |
| `scripts/demo-saga-flows.sh` | os três desfechos conferidos; estoque de `3/0/0` para `2/0/1` |
| `scripts/demo-long-outage.sh` | evento na DLT, 1 replay **manual** e auditado, pedido `CONFIRMED`; a segunda execução publica 0 |
| `scripts/test-local-scripts.sh` | aprovado em bash 5.2 e em bash 3.2 |
| `check-image-versions.sh`, `docker compose config`, `check-alert-rules.sh`, actionlint, ShellCheck | aprovados |
| Trivy nos *jars* empacotados | 146 pacotes, 0 avisos |

A distribuição por módulo é a da seção 4. Nenhum teste foi removido, ignorado ou relaxado.

### 8.2 Defeitos encontrados nesta etapa

| ID | Severidade | Problema | Causa | Correção | Teste |
|---|---|---|---|---|---|
| G-1 | Baixa | `start-services.sh` podia responder "exited during startup" para um serviço saudável. Apareceu no CI ([run 52964820500](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/52964820500), primeira tentativa) | Introduzido pela correção D-5: a prova de vida era a linha de comando do jar, que só existe depois do `exec`. Logo após o `fork`, o processo está vivo e ainda não mostra o jar | O serviço só é dado como morto se o processo não existir; a identidade é conferida depois que a porta responde | `test-local-scripts.sh`, caso com início lento: falha sempre sem a correção |
| G-2 | Baixa | O smoke de observabilidade falhou uma vez em "flow C trace is one connected tree"; relido segundos depois, o mesmo trace tinha 22 spans, 1 raiz e nenhum órfão. `SagaObservabilityIT` tinha a mesma fragilidade | Cada serviço exporta os spans em lotes próprios: o pai pode chegar ao Jaeger depois do filho, e o trace era lido uma vez só | A leitura se repete, com prazo, até o trace estar inteiro. Contexto perdido de verdade continua reprovando | Os próprios testes |
| G-3 | Baixa | O smoke aprovava um Grafana incapaz de buscar traces | Só a saúde do *datasource* era conferida | Duas checagens novas: abrir e buscar traces pelo Grafana | 36 checagens no lugar de 34 |

### 8.3 Jaeger 2.23.0 não foi adotado ([#45](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/45))

Testado na stack real com o Grafana 13.4.1 e o plugin Jaeger que ele traz (13.0.9):

| Configuração | Jaeger | Saúde do *datasource* | Abrir trace por id | Buscar traces |
|---|---|---|---|---|
| 2.20.0 (atual) | ok | ok | ok | ok |
| 2.23.0, só a troca de imagem (como no PR) | **não inicia**, reinicia em ciclo: `'jaegerai.Config' has invalid keys: enable_mcp` | — | — | — |
| 2.23.0, com `mcp: {}` no lugar de `enable_mcp: true` | ok | **erro** | ok | **404** |
| 2.23.0, com `mcp: {}` e o *toggle* `jaegerEnableGrpcEndpoint` do Grafana | ok | ok | ok | **404** |

A 2.21 removeu a API de consulta v1, e a busca do plugin só usa essa API. O *toggle* muda a saúde, a lista de serviços e a abertura por id, mas não a busca. Nenhum painel dos *dashboards* usa o *datasource* Jaeger; a perda é a busca em Grafana → Explore. A interface do próprio Jaeger funciona nas duas versões.

**Decisão:** manter a 2.20.0 (PEND-F6-06). **Custo aceito:** a 2.20.0 tem 51 avisos HIGH e nenhum CRITICAL no Trivy; a 2.23.0 tem 25 e nenhum. As portas ficam em `127.0.0.1`.

### 8.4 springdoc 3.3.1: correção de segurança confirmada ([#51](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/51))

O aviso GHSA-x95v-pjqx-w86x (moderado, CVSS 4.7) descreve que, até a 3.3.0, o cabeçalho `Host` de uma requisição podia aparecer em `servers[0].url` do documento OpenAPI entregue a outro cliente. O projeto não declara `servers`, portanto estava exposto enquanto o perfil `demo` estivesse ligado.

Medição com 16 conexões simultâneas em `/v3/api-docs`, metade com `Host: attacker.example`:

| Versão | Serviço | Respostas às vítimas | Com o endereço do atacante |
|---|---|---|---|
| 3.3.0 | Payments | 28.367 | **382** |
| 3.3.1 | Orders · Inventory · Payments | 16.579 · 10.327 · 16.332 | **0 · 0 · 0** |

A documentação continua desligada fora do perfil `demo` (404, conferido por `*FoundationIT`) e a API só escuta em `127.0.0.1`. Nenhum contrato REST mudou.

## 9. Validação final de `main` e varredura de dependências (2027-01-02)

### 9.1 `main` `acf048a` em clone limpo

O #53 foi integrado (merge `acf048a`, CI de push verde no run [53257280368](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/53257280368)) e `main` foi validada mais uma vez: usuário novo, clone do GitHub, README na ordem e sem passo manual.

| Verificação | Resultado |
|---|---|
| `./mvnw clean verify` | **575 testes, 0 falhas** (346 + 205 + 24 E2E) |
| Smoke funcional · de observabilidade | **76/76** · **36/36** |
| Três desfechos da saga | estados e saldos conferidos por SQL nos três bancos |
| Encerramento | nenhum contêiner, volume, rede ou processo Java restante |

Só em Linux (Ubuntu 24.04). macOS, Windows/WSL2, Docker Desktop e uma máquina de 4 GB continuam sem validação (PEND-FA-01).

### 9.2 `check-dependency-vulnerabilities.sh` falhava em clone limpo

**Sintoma:** saída 1, com `Could not find artifact …:messaging-support:jar:0.1.0-SNAPSHOT`. Só um dos seis módulos chegava a ser listado.

**Causa:** `dependency:list` sozinho não oferece ao *reactor* o módulo irmão. O Maven o procura no repositório local, onde ele só existe se alguém já rodou `mvn install`. As medições anteriores (§6 e revisão final) passaram porque o repositório local daquelas máquinas tinha o módulo; o resultado delas, 156 dependências e 0 avisos, se confirma agora.

**Correção:** `compile` na mesma chamada do Maven. Ao revisar o script, apareceram outros caminhos em que a resposta seria errada. Todos foram reproduzidos antes da correção:

| Situação | Antes | Agora |
|---|---|---|
| Um módulo não é listado (ou só existe a lista de uma execução anterior) | "sem vulnerabilidade", saída 0 | saída 2, com o nome do módulo |
| Linha da lista que não se consegue ler | ignorada, saída 0 | saída 2 |
| Duas versões do mesmo artefato em módulos diferentes | só uma era comparada | as duas são comparadas |
| Nenhum aviso da base cita um pacote afetado | "sem vulnerabilidade", saída 0 | saída 2 |
| Aviso ilegível ou falha do comparador | "há vulnerabilidades", saída 1 | saída 2 |
| Artefato com classificador | o classificador era lido como versão | a versão correta é comparada |

No escopo `runtime` de hoje, nenhuma dessas situações acontece. No escopo `test`, `commons-io` é resolvido em duas versões (2.20.0 e 2.22.0), e a mais antiga não era verificada.

**Códigos de saída:** 0, nenhum aviso; 1, há vulnerabilidade conhecida; 2, a varredura não foi feita e nada se sabe.

**Teste de regressão:** `scripts/test-dependency-scan.sh`, no CI. Usa o Maven e o comparador reais numa cópia só dos arquivos versionados, com uma versão do projeto que nenhum repositório local tem; só a base do OSV é substituída. Cada proteção foi retirada, uma por vez, e o teste reprovou em todas.

**Resultado em clone limpo do GitHub, com `~/.m2` vazio:**

| Execução | Dependências | Avisos na base | Correspondências | Saída |
|---|---|---|---|---|
| `runtime` (padrão) | 156, nos 6 módulos | 7.493 | 0 | 0 |
| `test` | 208 | 7.493 | 0 | 0 |
| Prova positiva: `snappy-java` trocado por 1.1.10.3 numa cópia | 156 | 7.493 | **5** (4 HIGH) | 1 |
| Base do OSV inacessível | — | — | — | 2 |

**Conferência independente:** as bibliotecas dentro dos quatro jars executáveis (138 no Orders, 118 no Inventory, 117 no Payments e 10 no `ops-cli`) foram comparadas com as listas. Todas são verificadas, com uma exceção: `spring-boot-jarmode-tools` 4.2.1, que o plugin do Spring Boot acrescenta ao empacotar e que não é dependência do projeto. Nenhum aviso da base cita esse artefato.

A base do OSV muda todo dia: "0 avisos" vale para a data da medição.

## 10. Validação de `main` `74f335c` (2027-01-02)

O [#54](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/54) foi integrado às 13:17:33Z (merge `74f335c`). A árvore de `main` é idêntica à do head aprovado do PR (`9bf7574b`), que é o conteúdo validado abaixo. Ambiente: Ubuntu 24.04.5, 4 vCPUs, 15 GiB, OpenJDK 21.0.13, Docker 29.9.3 com armazenamento vazio, Compose v5.7.1, usuário novo, clone do GitHub e `~/.m2` vazio.

| Verificação | Resultado |
|---|---|
| CI de push de `main` ([53302723027](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/53302723027)) | 3 jobs verdes; `./mvnw verify` inteiro: **575 testes, 0 falhas, 0 ignorados** |
| `verify` local, em duas metades complementares e simultâneas (módulos; E2E) | 346 unitários e de arquitetura + 205 de integração; 24 E2E. **575, 0 falhas, 0 ignorados** |
| SpotBugs · Spotless · ArchUnit | 0 achados nos 5 módulos · sem violações · 19 regras aprovadas |
| JaCoCo, linhas (informativo) | 77,7 % (`ops-cli`) a 94,8 % (Inventory) |
| README na ordem: passos 1 a 3, 5 e 7 a 9 (o 6 só lista portas; o 4 são as linhas de `verify` acima) | todos com saída 0, sem passo manual |
| Smoke funcional · de observabilidade | **76/76** · **36/36** |
| Três desfechos | estados e saldos conferidos por SQL nos três bancos |
| `scripts/demo-long-outage.sh` | DLT em 130 s; nada reprocessado sozinho; 1 replay **manual** e auditado → `CONFIRMED`; o segundo publica 0 |
| Falhas na stack real | Kafka, MySQL, PostgreSQL e telemetria parados; `kill -9` com 20 pedidos em andamento; reinício da máquina simulado; eventos duplicados e atrasado. Todas as conferências aprovadas |
| Provedor simulado | 4 cenários de `UNKNOWN`, todos resolvidos pela consulta de reconciliação, com 1 transação no provedor em cada |
| Concorrência | 40 pedidos para 3 unidades: 3 confirmados; mesma `Idempotency-Key` 10 vezes ao mesmo tempo: 1 pedido |
| Consistência no fim de tudo | 114 pedidos, todos em estado final; 57 confirmados = 57 pagamentos autorizados = 57 reservas confirmadas; 7 recusas = 7 reservas devolvidas; nenhum pedido com 2 pagamentos; Outbox toda `SENT`; 0 unidades reservadas e 60 vendidas (3 dos 57 pedidos eram de 2 unidades) |
| `check-dependency-vulnerabilities.sh` em clone limpo | saída **0**: 156 dependências, 0 avisos · saída **1** com `snappy-java` 1.1.10.3: 5 avisos · saída **2** com escopo inválido e com a base inacessível |
| Testes de scripts, regras de alerta, actionlint, gitleaks, `docker compose config` | aprovados; gitleaks em 210 commits, sem achados |
| ShellCheck | só o aviso SC2034 de `scripts/lib.sh`, que existe para ser carregado por outros scripts |

**Imagens Docker** (Trivy 0.77.0, base de 2026-12-31, HIGH + CRITICAL): Kafka 30, MySQL 44, PostgreSQL 117, Grafana 13.4.1 98, Jaeger 2.20.0 51, Prometheus 12, Loki 5, Collector 0. São os números da seção 6, com o Grafana já na 13.4.1. Não têm relação com as 156 dependências Java: 33 dos 51 do Jaeger estão em componentes Go do próprio binário, não no sistema operacional.

**Limites:** só Linux. macOS, Windows/WSL2, Docker Desktop e uma máquina de 4 GB continuam sem validação (PEND-FA-01). O resultado vale para os critérios executados e não prova a ausência de outros defeitos.

## 11. Criação dos tópicos do Kafka (2027-01-02)

**Sintoma.** `TopicProvisionerIT.reportsDriftWithoutModifyingAnExistingTopic` falhou no CI do [#55](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/pull/55), que só muda documentação ([run 53305367301](https://github.com/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/actions/runs/53305367301)): `describe topics failed`, causa `UnknownTopicOrPartitionException`. O job do evento de PR, no mesmo commit, passou. O mesmo aviso apareceu uma vez nos testes locais da seção 10, no Payments, que se recuperou sozinho.

**Causa.** O controlador do Kafka confirma a criação antes de o broker que responde à consulta seguinte aplicar a mudança. `TopicProvisioner` cria e logo descreve os tópicos; nesse intervalo recebia "tópico desconhecido" e desistia.

**Efeito nos serviços.** Baixo: um aviso no log e nova tentativa depois de 1 s. Os eventos esperam no Outbox até o tópico existir.

**Correção.** Só essa resposta é consultada de novo, a cada 100 ms, até o tempo limite que já existia. Qualquer outro erro continua sendo informado na primeira resposta, e tópicos existentes continuam sem ser modificados.

| Verificação | Resultado |
|---|---|
| 400 criações em Kafka real, broker limitado a 0,4 CPU, 8 clientes (sonda temporária) | antes: **34 falhas**, todas `UnknownTopicOrPartitionException` · depois: **0** |
| `TopicProvisionerTest` (3 testes) | antes: 2 falham · depois: 3 passam |
| Suíte completa do commit `59388bc`, clones limpos, em duas metades simultâneas (módulos; E2E) | 349 unitários e de arquitetura + 205 de integração; 24 E2E. **578, 0 falhas, 0 ignorados**; SpotBugs 0; Spotless e ArchUnit aprovados |
| Stack real no mesmo commit (Compose `core` e os três serviços) | smoke funcional **76/76**; cada serviço criou seus tópicos na primeira tentativa |

O smoke de observabilidade não foi repetido, porque a mudança não toca essa parte; vale o resultado da seção 10 (36/36).
