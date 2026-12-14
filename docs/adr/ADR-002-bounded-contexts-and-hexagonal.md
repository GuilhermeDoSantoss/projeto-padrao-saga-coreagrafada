# ADR-002 — Três bounded contexts e arquitetura hexagonal

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
A referência implementa hexagonal apenas no Inventory. O projeto exige consistência arquitetural, testabilidade do domínio e independência de frameworks.

## Problema
Quais são as fronteiras de serviço e como organizar cada serviço internamente sem abstrações artificiais?

## Decisão
1. **Três bounded contexts**: Orders (pedido e estado da saga do ponto de vista do cliente), Inventory (catálogo, preço, saldos e reservas) e Payments (pagamento, tentativas e provedor). Não haverá serviço de catálogo ou pricing separado.
2. **Hexagonal** nos três, com pacotes `domain`, `application` (`usecase`, `port/out`) e `infrastructure` (`adapter/in`, `adapter/out`, `scheduling`, `config`).
3. **Ports de saída** são interfaces. **Ports de entrada** são as próprias classes de caso de uso, sem interface, porque uma interface ali não inverteria nenhuma dependência real.
4. O domínio é Java puro. A aplicação pode usar apenas `@Transactional` do Spring.
5. As regras de dependência são verificadas por ArchUnit.
6. Entidades JPA ficam separadas dos aggregates.
7. **Não** há módulo compartilhado com domínio, entidades ou repositories de negócio.

## Alternativas consideradas
- **Interface para cada caso de uso**: aumenta o boilerplate sem ganho de inversão.
- **Camadas tradicionais (controller/service/repository)**: mais simples, mas o domínio acaba acoplado a JPA e Spring.
- **Transação em decorators de infraestrutura** (`TransactionTemplate`), com aplicação 100% livre de Spring: mais puro, mas exige mais código. Fica como opção se o `@Transactional` causar problemas.
- **Catálogo e pricing como quarto serviço**: o prompt proíbe na v1, e não haveria ganho para a demonstração.

## Consequências
- (+) Domínio testável sem Spring, com regras de negócio concentradas.
- (+) Os adapters podem ser trocados (por exemplo, simulador por provedor real).
- (−) Mapeamento entre entidade JPA e aggregate e entre DTO e comando, ou seja, mais classes.
- (−) A concessão do `@Transactional` mistura um pouco de framework na aplicação.

## Trade-offs
Prioriza a clareza das fronteiras sobre o mínimo de código. O número de classes é maior que em uma arquitetura em camadas.

## Riscos
Mapeamentos redundantes sem valor. Mitigação: mapear só nas fronteiras e usar records.

## Reavaliar quando
O custo de mapeamento superar o benefício, por exemplo em serviços que viram CRUD puro.
