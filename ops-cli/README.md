# ops-cli — operação das dead-letter topics

Ferramenta de linha de comando (Java 21, sem Spring) para **inspecionar e reprocessar com segurança** as mensagens estacionadas nas 8 DLTs da saga. Decisão em [ADR-017](../docs/adr/ADR-017-dlt-replay-operations.md); procedimento operacional em [dlt-runbook.md](../docs/operations/dlt-runbook.md).

> Não é um mecanismo automático. O consumidor tenta por ~91 s e então estaciona a mensagem; ela fica na DLT até uma pessoa corrigir a causa e pedir o replay. A ferramenta não tem endpoint HTTP: quem a executa precisa de acesso de rede ao Kafka, o mesmo controle de acesso do broker.

## Comandos

| Comando | O que faz |
|---|---|
| `inventory` | Lista as DLTs existentes e quantos registros cada uma retém |
| `list <dlt>` | Mostra cada registro: evento, `eventId`, origem (`tópico:partição:offset`), grupo, categoria, exceção, replays e a **decisão** (`ELIGIBLE`, `ALREADY_REPLAYED`, `MANUAL`) com o motivo |
| `replay <dlt> --operator NOME --reason TEXTO (--ready-url URL \| --skip-ready-check) [--record dlt:p:o]... [--dry-run]` | Republica no tópico original os registros elegíveis. `--ready-url` exige `200` do serviço antes de publicar. Sem ele, o replay só roda com `--skip-ready-check` explícito, que imprime um aviso. `--dry-run` só simula |
| `resolve <dlt> --operator NOME --reason TEXTO` | Resolve replays em dúvida (`STARTED` sem desfecho): procura o registro republicado no tópico original e grava `REPLAYED` ou `FAILED` |
| `status <dlt>` | Resultado de cada replay: `CONSUMED`, `WAITING`, `PARKED_AGAIN`, `IN_DOUBT`, `FAILED` |
| `audit` | Trilha completa do tópico `saga.ops.dlt-replays` |

Saída: `0` sucesso, `1` uso incorreto, `2` erro operacional, `3` pelo menos um replay falhou ou ficou em dúvida.

```bash
./mvnw -pl ops-cli -am -DskipTests package
```

```bash
scripts/ops-cli.sh inventory
```

## Regras de segurança (e onde estão no código)

| Regra | Classe |
|---|---|
| Só `TECHNICAL` é elegível; `CONTRACT` e `SEMANTIC` ficam para investigação (`MANUAL`) | `ReplayPolicy` |
| No máximo 3 replays do mesmo evento (`x-replay-count`), sem loop | `ReplayPolicy`, `DltRecord` |
| Um registro já reprocessado (ou com replay em dúvida) não é republicado | `ReplayAuditLog.handled`, `DltReplayer.replay` |
| Operador e motivo obrigatórios; `STARTED` gravado **antes** de publicar e `REPLAYED` depois do ack | `DltReplayer`, `ReplayAuditLog` |
| `FAILED` só quando o broker recusou de forma definitiva; *timeout*, erro retriável ou falha ao gravar o `REPLAYED` deixam o registro **em dúvida**, nunca reprocessável às cegas | `DltReplayer.replayOne`, `resolveInDoubt` |
| A auditoria é relida antes de cada `STARTED` (dois operadores ao mesmo tempo) | `DltReplayer.replayOne` |
| Mesma key (`orderId`), mesmo value (mesmo `eventId`, `correlationId`, `causationId`, `schemaVersion`) e headers de negócio; os `kafka_dlt-*` são retirados e os `x-replay-*` acrescentados | `DltReplayer` |
| Produtor idempotente com `acks=all` e `delivery.timeout.ms` (20 s) menor que a espera (30 s) | `DltReplayer` |
| O destino é o tópico que dá nome à DLT (`<origem>.<serviço>.dlt`); um cabeçalho `kafka_dlt-original-topic` que não bate vira `MANUAL` (revisão final, achado F5) | `ReplayPolicy` |
| A ferramenta só fala com o Kafka: ArchUnit proíbe `java.sql` e dependência dos serviços, então todo replay passa pela Inbox e pelo caso de uso | `OpsCliArchitectureTest` |
| Portão de prontidão **obrigatório** antes de publicar, a menos que o operador escreva `--skip-ready-check` (auditoria D6) | `ReadinessCheck`, `OpsCli.replay` |

Um replay repetido seria descartado de qualquer forma pela Inbox do consumidor (mesmo `eventId`, [ADR-006](../docs/adr/ADR-006-transactional-inbox-idempotency.md)).

## Testes

- `ReplayPolicyTest` (unitário): as decisões de elegibilidade, inclusive contador de replay ilegível (vai para `MANUAL`).
- `DltReplayerIT` (Kafka real, Testcontainers): identidade e headers preservados, segundo replay ignorado, auditoria, limite de replays, `dry-run`, portão de prontidão, `status`, replay em dúvida resolvido nos dois sentidos e a CLI.
- De ponta a ponta com os três serviços: `e2e-tests/.../ReliabilityIT` (falha prolongada → DLT → replay que recupera uma única vez).
