# Estratégia de Testes — Saga Commerce

> Status: **Aceito (Fase 0, aprovado em 2026-12-14)**. Nenhum teste foi escrito ou executado nesta fase.

## 1. Pirâmide

| Nível | Ferramentas | Foco | Onde roda |
|---|---|---|---|
| **Unitário** (base) | JUnit 5, AssertJ; Mockito só quando o isolamento fizer sentido | Aggregates, VOs, máquinas de estado (matriz estado × evento completa), `Money`, políticas, casos de uso com *fakes* de porta, classificação de erros, backoff, fingerprint | Local e CI rápido |
| **Arquitetura** | ArchUnit | `domain` sem dependência de Spring, JPA, Jackson ou Kafka; `application` sem dependência de `infrastructure`; `messaging-support` sem tipos de domínio | Local e CI rápido |
| **Contrato** | JSON Schema (validador em escopo de teste) | Produtor contra schema; consumidor contra *fixtures* (campos extras, versão futura, enum desconhecido, valor monetário inconsistente) | Local e CI rápido |
| **Integração** | Testcontainers (MySQL, PostgreSQL, Kafka), Spring Boot Test, Awaitility | Liquibase, constraints e CHECKs, outbox (claim, fencing, retry, `PARKED`), Inbox (duplicata e concorrência), lock de estoque, listeners com offset e reentrega, DLT, Problem Details | CI (job com Docker). Local: **um serviço por vez** |
| **E2E** (topo) | Módulo `e2e-tests`, caixa-preta: os três serviços como **processos separados** (`java -jar` do jar executável, perfil `demo`) mais MySQL, PostgreSQL e Kafka em containers, com chamadas HTTP e asserts por polling | Fluxos completos e falhas entre processos | CI ou máquina com 8 GB ou mais |

**Regras:**
- Sem `Thread.sleep` como sincronização. Usar Awaitility com timeout explícito.
- Relógio (`Clock`) e `IdGenerator` injetáveis, para testes determinísticos de backoff, lease e reconciliação.
- Simulador de pagamento determinístico (ADR-009). Nenhum teste depende de aleatoriedade.
- Testes não fazem chamadas externas: verificar que nenhum endpoint fora do Testcontainers é acessado.
- Teste falho nunca é marcado como `@Disabled` para deixar o CI verde.

## 2. Injeção de falhas (sem alterar o comportamento normal)

| Técnica | Uso |
|---|---|
| Pausar ou parar containers do Testcontainers (`docker pause`, `stop`) | Kafka fora (E2E-05), banco fora (E2E-12) |
| Toxiproxy (container) entre o serviço e o Kafka ou o banco | Latência, conexão cortada no meio da publicação (E2E-15). Avaliar na Fase 5 o custo de memória. |
| Encerrar o processo do serviço (`docker kill`) em ponto controlado | Reinício (E2E-07), crash depois do commit e antes do offset (E2E-06) |
| Cenários do simulador por `customerId` (perfil `test`) | Timeout, indisponibilidade, recusa (E2E-10) |
| Publicação direta de mensagens de teste no Kafka | Duplicata (E2E-04), evento atrasado (E2E-08), contrato inválido (E2E-16) |
| Bean de teste que envolve uma porta e falha na N-ésima chamada | Falha na publicação de compensação (E2E-18) e falha controlada no relay, **apenas em testes de integração** |

## 3. Mapa E2E-01…E2E-20

| ID | Cenário | Nível onde é provado | Fase | Assert principal |
|---|---|---|---|---|
| E2E-01 | Pedido bem-sucedido | E2E | 4 | Order `CONFIRMED`; Payment `AUTHORIZED`; Reservation `CONFIRMED`; `sold += q` |
| E2E-02 | Estoque insuficiente | E2E | 4 | Order `CANCELLED (INSUFFICIENT_STOCK)`; nenhum payment; Reservation `REJECTED`; saldos inalterados |
| E2E-03 | Pagamento recusado | E2E | 4 | Reservation `RELEASED`; `available` restaurado; Order `CANCELLED (PAYMENT_DENIED)` |
| E2E-04 | Evento duplicado | Integração (por consumer) + E2E | 3–5 | `inbox_duplicates_total` incrementa; nenhum efeito extra |
| E2E-05 | Kafka indisponível depois do commit | Integração (Orders) + E2E | 2, 5 | API responde `201`; outbox `PENDING`; publica sozinha quando o Kafka volta |
| E2E-06 | Consumer falha depois do commit | Integração | 3, 5 | Reentrega descartada pela Inbox |
| E2E-07 | Serviço reiniciado | E2E | 5 | A saga conclui depois do reinício |
| E2E-08 | Evento atrasado ou fora de ordem | Unitário (matriz) + integração (Orders) | 4 | `released` antes de `denied` resulta em `CANCELLED`; `denied` depois é no-op |
| E2E-09 | Concorrência pelo último item | Integração (Inventory, N threads) | 3 | Exatamente 1 `RESERVED`, demais `REJECTED`; `available = 0`, nunca negativo |
| E2E-10 | Timeout de pagamento | Integração (Payments) + E2E | 4–5 | `UNKNOWN`, depois `AUTHORIZED` via consulta de status; **nenhum** `payments.denied` |
| E2E-11 | Compensação temporariamente indisponível | E2E | 5 | Order permanece `CANCELLATION_PENDING` e conclui quando o Inventory volta |
| E2E-12 | Banco temporariamente indisponível | Integração | 5 | Retry bloqueante; readiness `DOWN`; recupera sem perda |
| E2E-13 | `Idempotency-Key` repetida | Integração (Orders) | 2 | Mesmo `orderId` e mesmo corpo; 1 linha em `orders`; 1 linha na outbox |
| E2E-14 | Mesma chave com payload diferente | Integração (Orders) | 2 | `409 IDEMPOTENCY_KEY_REUSED` (D6); nenhum efeito |
| E2E-15 | Relay falha depois da publicação | Integração (`messaging-support`) | 2, 5 | Republicação com o mesmo `eventId`; consumer descarta |
| E2E-16 | Evento incompatível | Integração (consumer) | 3–5 | Vai para a DLT sem retry; estado inalterado |
| E2E-17 | Confirmação depois do cancelamento | Unitário + integração (Orders) | 4 | `ANOMALY`; estado `CANCELLED` mantido; métrica incrementada |
| E2E-18 | Falha na publicação da compensação | Integração (Inventory) | 5 | `inventory.released` permanece na outbox e é publicado depois |
| E2E-19 | Dois consumidores concorrentes | Integração (2 containers de listener / 2 instâncias) | 5 | Invariantes preservadas; nenhuma reserva duplicada (regressão do achado I1) |
| E2E-20 | Redis indisponível | **Não aplicável na v1** (ADR-012) | — | Reativado se o Redis for adotado |

**Testes de invariante dedicados:** cada INV-01 a INV-13 do blueprint tem pelo menos um teste nomeado `invariant_INVxx_*`, o que dá rastreabilidade direta.

## 4. Testes por fase

| Fase | Testes mínimos para o gate |
|---|---|
| 1 | Build multi-módulo; contexto Spring sobe com Testcontainers; Liquibase aplica nos três bancos; ArchUnit vazio passando |
| 2 | Unitários do `Order`; IT de idempotência HTTP (E2E-13, E2E-14, concorrência com a mesma chave); IT de atomicidade da outbox (rollback não gera evento); IT do relay (claim, fencing, retry, Kafka fora) |
| 3 | Unitários de `StockLevel` e `StockReservation`; E2E-09; duplicata concorrente; contrato de `orders.created` (consumidor) e de `inventory.*` (produtor) |
| 4 | Payments com simulador; matriz de transições do Orders; E2E-01, 02, 03, 08, 10 e 17 |
| 5 | Os demais E2E e os testes de falha; replay de DLT; reconciliações |
| 6 | Teste automatizado que verifica métricas registradas (nomes e tags); verificação manual com evidência visual no Jaeger, Loki e Grafana |

## 5. Registro de evidências

Cada teste relevante terá uma linha em `docs/testing/evidence/<fase>.md`:

| Campo | Exemplo |
|---|---|
| Nome | `ReserveStockConcurrencyIT.lastItemIsReservedOnce` |
| Cenário | E2E-09 |
| Pré-condição | produto com `available = 1` |
| Ação | 10 threads consomem `orders.created` distintos |
| Resultado esperado | 1 `RESERVED`, 9 `REJECTED`, `available = 0` |
| Resultado observado | (preenchido a partir da saída real) |
| Comando | `./mvnw -pl inventory-service verify -Dit.test=...` |
| Status | Aprovado / Falhou / Não executado (com motivo) |

**Nunca registrar "Aprovado" sem a execução correspondente.**

## 6. Execução com 4 GB

- Rodar `./mvnw -pl <serviço> test` (unitários, sem Docker) com frequência.
- Rodar `./mvnw -pl <serviço> verify` (integração) **um serviço por vez**, com Testcontainers reutilizáveis (`testcontainers.reuse.enable=true` apenas local) e limites de memória nos containers.
- Rodar `e2e-tests` no GitHub Actions. O runner padrão `ubuntu-latest` tem mais memória que o notebook; o valor exato será confirmado na Fase 1.
- Separar os jobs de CI em **rápido** (unit, arquitetura e contrato, sem Docker) e **integração** (com Docker) e **E2E** (manual ou noturno).

## Nota de implementação (Fase 4, 2026-12-14)

O módulo `e2e-tests` roda os serviços como **processos** (`java -jar`), e não como containers, como dizia o desenho inicial. Motivos: o projeto ainda não tem imagens dos serviços (a distribuição local é por jar, igual ao `scripts/start-services.sh`), e um processo sobe mais rápido e permite parar e retomar um serviço no meio do teste (E2E-07) sem orquestração extra. O que importa para o cenário não muda: três JVMs independentes, três bancos reais criados pelos mesmos scripts do Compose e Kafka sem auto-criação de tópicos. Quando houver imagens (Fase 7), o mesmo teste pode trocar o processo por um container sem mudar as asserções.

