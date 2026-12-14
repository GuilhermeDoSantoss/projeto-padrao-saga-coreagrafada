# ADR-008 — Máquinas de estado e compensações

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
`payments.denied` vai para dois consumer groups (Inventory e Orders). Não existe ordem entre tópicos, então o Orders pode ver `inventory.released` antes de `payments.denied`. Na referência, o Orders não consome `payments.denied`, e a liberação e a confirmação não verificam o status da reserva (achados I2 e I3).

## Problema
Como representar o cancelamento em andamento e tratar com segurança eventos fora de ordem, repetidos ou contraditórios?

## Decisão
1. **Orders consome `payments.denied`** (diferença em relação à referência) e passa para `CANCELLATION_PENDING`.
2. **O cancelamento definitivo exige evidência da compensação**: `inventory.released`, que carrega `paymentId` e `releaseReason`.
3. **`PENDING + inventory.released → CANCELLED`** é permitido (chegada fora de ordem). Um `payments.denied` posterior é no-op.
4. Cada transição devolve `APPLIED`, `NO_OP` (repetição ou chegada tardia compatível) ou `ANOMALY` (contradiz um estado terminal: sem efeito, com log ERROR e métrica).
5. A reserva tem os estados `RESERVED`, `CONFIRMED`, `RELEASED` e `REJECTED`. Liberação e confirmação só a partir de `RESERVED`.
6. Não existe estado `FAILED`. Saga parada recebe a marcação `stalled_since` (ADR-014).
7. CHECKs no banco reforçam INV-06 e INV-07.

Detalhes em [state-machines.md](../architecture/state-machines.md).

## Alternativas consideradas
- **Manter a referência** (Orders sem `payments.denied`): o pedido fica `PENDING` até a liberação, e o cliente não vê que o cancelamento já está em curso.
- **Orders cancelar ao receber `payments.denied`**: cancela antes de o estoque voltar, violando INV-07.
- **Tópico intermediário de "saga state"**: seria um orquestrador disfarçado.
- **Estado `FAILED` ou `REQUIRES_ATTENTION`**: exigiria transições de saída para cada evento tardio e confundiria a semântica de negócio.

## Consequências
- (+) Estado intermediário honesto, robustez a qualquer intercalação, anomalias detectáveis.
- (−) Mais um tópico consumido pelo Orders, o que significa acoplamento ao contrato do Payments.
- (−) A matriz de transições precisa de testes exaustivos (estado × evento).

## Trade-offs
Aceitamos um pouco mais de acoplamento de contrato em troca de visibilidade de estado e de segurança.

## Riscos
Um evento novo no futuro sem linha correspondente na matriz. Mitigação: teste parametrizado que percorre todos os pares estado × evento.

## Reavaliar quando
Surgirem novos passos (frete, antifraude) que multipliquem as combinações. Nesse caso, considerar orquestração (ADR-001).

## Referências
fidelissauro.dev/saga-pattern ("Máquinas de Estado", "Modelos de Ação e Compensação").
