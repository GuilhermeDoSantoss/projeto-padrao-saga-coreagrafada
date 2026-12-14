# ADR-003 — Banco por serviço, MySQL/PostgreSQL e identificadores UUIDv7

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
Cada serviço precisa ser dono dos seus dados. O prompt define MySQL para Orders e Payments e PostgreSQL para Inventory. O notebook de desenvolvimento tem cerca de 4 GB de RAM.

## Problema
Como isolar os dados, escolher identificadores portáveis e caber no hardware disponível?

## Decisão
1. **Database por serviço**: `orders_db` (MySQL), `payments_db` (MySQL) e `inventory_db` (PostgreSQL). Cada um tem usuário e credencial próprios, com privilégio só sobre o próprio database. Não há FK nem consulta entre bancos.
2. **Local (D3, aprovada):** uma única **instância** MySQL hospeda `orders_db` e `payments_db`, com usuários separados. Um perfil opcional sobe duas instâncias.
3. **Versões:** `mysql:8.4.13` (LTS) e `postgres:18.7`, ambas confirmadas no registry em 2026-12-14.
4. **Isolamento** `READ COMMITTED` nos três.
5. **Migrations** com Liquibase em *formatted SQL*, separadas por banco. Sem `ddl-auto`.
6. **Identificadores** UUIDv7 (RFC 9562), gerados pela aplicação através de uma porta `IdGenerator` com implementação própria e testada. Armazenamento em `BINARY(16)` no MySQL e `uuid` no PostgreSQL. Nos contratos, string canônica.
7. **Dinheiro** em `BIGINT` (centavos) com `currency`.

## Alternativas consideradas
- **Duas instâncias MySQL**: isolamento físico (falha e recursos), mas cerca de 200 a 300 MB a mais (estimativa).
- **ULID**: também ordenável, mas fora do padrão UUID, sem tipo nativo no PostgreSQL e exige biblioteca.
- **UUIDv4**: aleatório, causa fragmentação de índice no InnoDB (irrelevante na escala da demo, mas UUIDv7 não custa mais).
- **`AUTO_INCREMENT` / `SERIAL`**: ids previsíveis, e o id só existe depois do insert, o que atrapalha montar o evento da outbox antes da persistência.
- **`CHAR(36)` no MySQL**: mais fácil de ler no console, mas ocupa 36 bytes em vez de 16 e deixa os índices maiores.
- **Biblioteca `uuid-creator`** (6.1.1, abril de 2025): evita código próprio, mas acrescenta uma dependência para algo que cabe em cerca de 30 linhas.

## Consequências
- (+) Isolamento lógico real, ids gerados antes da persistência e ordenação temporal.
- (−) `BINARY(16)` é ilegível no console sem `BIN_TO_UUID`. Mitigação: views de diagnóstico e documentação.
- (−) Com instância MySQL compartilhada no local, a falha do servidor afeta Orders e Payments ao mesmo tempo.

## Trade-offs
No ambiente local, trocamos isolamento físico por memória, mantendo o isolamento lógico completo.

## Riscos
Alguém usar credenciais de um serviço no outro. Mitigação: usuários com `GRANT` restrito, verificado em teste de integração.

## Reavaliar quando
Houver mais RAM disponível (voltar para instâncias separadas por padrão) ou um requisito de failover independente.

## Referências
fidelissauro.dev/databases (modelos, índices B-Tree e custos de consistência); fidelissauro.dev/monolitos-microservicos (dados por serviço e consistência distribuída).
