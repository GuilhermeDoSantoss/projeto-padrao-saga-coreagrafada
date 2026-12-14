# ADR-009 — Provedor de pagamento simulado

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
Não haverá movimentação real de dinheiro. Mesmo assim, o projeto precisa demonstrar timeout, resposta perdida, indisponibilidade, reentrega e reconciliação de forma determinística.

## Problema
Como simular um provedor externo de modo realista e testável, sem manter transação aberta durante a chamada?

## Decisão
1. **Porta `PaymentProviderPort`** com `authorize(req{idempotencyKey,...})` e `status(idempotencyKey)`.
2. **Adapter `SimulatedPaymentProvider`** in-process, com **estado próprio e durável** (`sim_provider_transactions`) gravado em transação separada. Ele representa o "lado do provedor" e sobrevive a reinícios.
3. **Idempotência no provedor:** a mesma chave devolve o mesmo resultado e não cria nova cobrança. `provider_idempotency_key = paymentId`.
4. **Processamento em duas etapas:**
   - o consumer de `inventory.reserved` grava apenas Inbox e `Payment(PENDING)`;
   - um **worker** (polling a cada 1s, D12) faz claim com lease, chama o provedor **sem transação aberta**, grava `payment_attempts` e finaliza com resultado e outbox em transação curta e condicional.
5. **Resultados:** aprovado → `AUTHORIZED`; recusa definitiva → `DENIED`; timeout, erro técnico ou lease expirado → `UNKNOWN`, depois reconciliação (consulta status; `NOT_FOUND` → reenvio com a mesma chave). Revisão manual após 30 min.
6. **Regras de negócio da demo** (configuráveis): `CREDIT_CARD` acima do limite (por exemplo, R$ 1.000,00) → `DENIED (AMOUNT_LIMIT_EXCEEDED)`; `PIX` → aprovado.
7. **Injeção de falhas** (D11), apenas nos perfis `demo` e `test`, selecionada pelo prefixo do `customerId`:
   - `sim-decline-*` → `DENIED (CARD_DECLINED)`;
   - `sim-timeout-*` → o provedor **registra a aprovação** e lança timeout (resposta perdida);
   - `sim-unavailable-*` → as N primeiras chamadas falham **sem registro**, depois aprova.
8. Nenhum resultado aleatório nos testes automatizados.

## Alternativas consideradas
- **Simulador em container separado** (WireMock ou stub HTTP): mais realista na rede, mas é mais um container em 4 GB.
- **Simulador em memória**: perde o estado ao reiniciar, e o teste de resposta perdida deixa de fazer sentido.
- **Decisão síncrona dentro do consumer** (como na referência): não modela incerteza.
- **Valores mágicos (como cartões de teste)**: possível, mas o `customerId` deixa a demo mais legível.

## Consequências
- (+) Demonstra incerteza real (INV-09), sem cobrança duplicada e com recuperação automática.
- (−) Mais estados e um worker a mais.
- (−) A latência inclui o intervalo de polling do worker.
- (−) A tabela do simulador mora no mesmo banco, o que é aceitável só porque está claramente identificada como "sistema externo simulado".

## Trade-offs
Mais complexidade no Payments em troca de semântica correta de incerteza.

## Riscos
Provedores reais diferem na semântica de idempotência e de consulta de status. Esta é uma limitação documentada: um adapter real precisaria de contrato específico.

## Reavaliar quando
Houver integração com um provedor real (sandbox).
