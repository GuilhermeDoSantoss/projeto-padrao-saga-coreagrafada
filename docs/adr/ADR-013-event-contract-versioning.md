# ADR-013 — Versionamento de contratos de eventos

**Status:** Aceito (aprovado em 2026-12-14) · Primeiro contrato implementado (Fase 2) · **Data:** 2026-12-14

## Contexto
Os três serviços evoluem de forma independente. A referência publica payloads sem envelope, sem versão e sem `eventId`.

## Problema
Como evoluir os contratos sem quebrar consumidores e sem acoplamento binário entre os serviços?

## Decisão
1. **Envelope** comum (`eventId`, `eventType`, `schemaVersion`, `producer`, `aggregateType`, `aggregateId`, `correlationId`, `causationId`, `occurredAt`, `payload`). Ver o [catálogo](../events/event-catalog.md).
2. `correlationId = orderId` na v1 (uma saga por pedido). O campo continua separado para permitir divergência no futuro. `traceId` fica apenas no header `traceparent`.
3. **JSON**, sem Schema Registry na v1. Contratos em `contracts/events/<tópico>/v<N>.schema.json` (JSON Schema) no monorepo.
4. **Sem classes de evento compartilhadas**: cada serviço tem os próprios DTOs.
5. **Tolerant reader:** campos desconhecidos são ignorados e campos obrigatórios são validados. Valor de enum desconhecido em campo que decide transição é tratado como violação de contrato e vai para a DLT.
6. **`schemaVersion` = versão major.** Mudança breaking segue *expand/contract*: consumidores aceitam N e N+1, o produtor migra e N é removido. Versão não suportada vai para a DLT sem efeito colateral.
7. **Testes de contrato:** o produtor valida o JSON gerado contra o schema. O consumidor valida *fixtures*, incluindo campos extras e versão futura.

## Implementação (Fase 2, 2026-12-14)

- `contracts/events/orders.created/v1.schema.json` (JSON Schema 2020-12) descreve o envelope e o payload, e permite campos extras.
- **Produtor:** `OrdersCreatedContractTest` valida o envelope gerado e as regras de identidade (`aggregateId = correlationId = payload.orderId = chave Kafka`). O `OrderApiIT` valida o registro **efetivamente consumido** do Kafka.
- O envelope genérico (`EventEnvelope<T>`) fica no `messaging-support`, porque é infraestrutura comum. O payload (`OrdersCreatedPayload`) é um record **privado do Orders**, o que respeita o item 4.
- Fixtures de consumidor (campos extras, versão futura): na Fase 3, com o primeiro consumer.

## Alternativas consideradas
- **Avro/Protobuf com Schema Registry:** checagem de compatibilidade automática e payload menor, mas acrescenta Registry (memória) e complexidade de build. Fica como evolução.
- **Biblioteca compartilhada de DTOs:** acoplamento binário e deploys em conjunto.
- **Consumer-driven contracts (Pact/Spring Cloud Contract):** robusto, mas pesado para três serviços num monorepo.

## Consequências
- (+) Contratos legíveis e revisáveis em PR, e independência binária entre serviços.
- (−) Sem garantia de compatibilidade no broker: depende de testes e disciplina.
- (−) JSON é mais verboso que formatos binários (irrelevante na escala da demo).

## Trade-offs
Escolhemos simplicidade operacional em vez de garantia automática de compatibilidade.

## Riscos
Schema e DTO divergirem sem que os testes peguem. Mitigação: o teste de contrato roda no CI rápido.

## Reavaliar quando
Houver mais times ou serviços, ou repositórios separados: aí adotar Schema Registry.
