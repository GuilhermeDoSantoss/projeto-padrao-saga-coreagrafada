# ADR-016 — Liquibase 5 e a licença FSL-1.1-ALv2

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

> Esta é uma análise técnica de compatibilidade de licença para um projeto de portfólio. **Não é parecer jurídico.**

## Contexto
A preferência é usar Liquibase para migrations. Desde a linha 5.x, a Liquibase Inc. distribui o `liquibase-core` sob a **Functional Source License 1.1 com licença futura Apache 2.0 (FSL-1.1-ALv2)**. A linha 4.x (última versão: 4.33.0) era distribuída sob Apache License 2.0. O BOM do Spring Boot 4.2.0 gerencia o Liquibase 5.0.4.

## Fontes verificadas (2026-12-14)
- POM `org.liquibase:liquibase-core:5.0.5` no Maven Central declara `FSL-1.1-ALv2`.
- Texto oficial: `https://raw.githubusercontent.com/liquibase/liquibase/v5.0.5/LICENSE.txt` (lido na íntegra).
- POM `org.liquibase:liquibase-core:4.33.0` declara `Apache License, Version 2.0`.
- Metadados do `spring-boot-liquibase:4.2.0` expõem `spring.liquibase.analytics-enabled` e `spring.liquibase.license-key`.
- Classe `liquibase.analytics.configuration.AnalyticsArgs` (JAR 5.0.5): existe envio de dados de uso ao fabricante, com configuração buscada em `https://config.liquibase.com/analytics.yaml`.

## Problema
A licença FSL é compatível com um projeto público de portfólio? Quais obrigações se aplicam? Vale fixar a 4.x (Apache-2.0)?

## Análise dos termos
| Cláusula da FSL-1.1-ALv2 | Efeito para o Saga Commerce |
|---|---|
| **Concessão:** usar, copiar, modificar, criar derivados, exibir e redistribuir para qualquer *Permitted Purpose* | Atende ao uso como biblioteca de migrations. |
| **Permitted Purpose:** qualquer finalidade, exceto *Competing Use*, definido como disponibilizar o software a terceiros num produto ou serviço **comercial** que substitua o Liquibase, outro produto do fabricante, ou ofereça funcionalidade igual ou similar | O projeto é não comercial e não oferece ferramenta de migrations a terceiros. A licença cita como permitidos o uso interno e a educação não comercial. **Não é uso concorrente.** |
| **Redistribuição:** quem redistribuir cópias ou derivados precisa incluir cópia ou link dos termos e manter os avisos de copyright | O repositório **não** contém binários do Liquibase (o Maven baixa a dependência). Se publicarmos JARs executáveis ou imagens Docker com o Liquibase dentro, precisamos incluir o link dos termos: `THIRD-PARTY-NOTICES.md`, a criar quando houver artefato publicado (Fase 4/7). |
| **Marcas:** sem direito de uso de marcas, além de identificar a origem | Citamos o nome apenas para identificar a ferramenta. |
| **Licença futura:** cada versão vira Apache-2.0 dois anos depois do lançamento | Sem efeito prático no horizonte do projeto. |
| **Patentes:** a licença de patentes termina se movermos ação de patente contra qualquer parte | Sem efeito para o projeto. |

## Comparação com a linha 4.x (Apache-2.0)
| Critério | 5.0.x (FSL) | 4.33.0 (Apache-2.0) |
|---|---|---|
| Licença | Source-available com restrição de uso concorrente | OSI open source, sem restrição de uso |
| Compatibilidade com Spring Boot 4.2 | **Gerenciada e testada pelo BOM** (5.0.4) | Fora do BOM. Exigiria sobrescrever a versão e assumir risco de incompatibilidade com a autoconfiguração do Boot 4.2 (não testado) |
| Correções futuras | Linha ativa | Linha encerrada, sem garantia de correções de segurança |
| Obrigação extra | Aviso de terceiros se redistribuirmos binários | Aviso de terceiros (Apache-2.0 também pede NOTICE) |

## Decisão
**Manter o Liquibase na versão gerenciada pelo BOM do Spring Boot 4.2.0 (5.0.4; com o Boot 4.2.1, 5.0.5, sob a mesma licença).** Não há incompatibilidade relevante de licença para um portfólio público e não comercial. Fixar a 4.x trocaria um risco de licença inexistente para o nosso uso por um risco técnico real (versão fora do BOM e sem manutenção).

Medidas obrigatórias:
1. `spring.liquibase.analytics-enabled=false` em todos os serviços, por privacidade, para não haver chamada externa em CI ou testes e para manter os builds reprodutíveis.
2. Criar `THIRD-PARTY-NOTICES.md` com o link dos termos da FSL antes de publicar qualquer JAR ou imagem com o Liquibase dentro.
3. Changesets em *formatted SQL*, para manter a portabilidade para Flyway ou outra ferramenta caso a licença mude de forma desfavorável.

## Alternativas consideradas
- **Liquibase 4.33.0 (Apache-2.0):** licença mais permissiva, mas fora do BOM e sem manutenção ativa.
- **Flyway (Apache-2.0 na edição Community, gerenciado pelo BOM):** tecnicamente adequado, mas troca a ferramenta escolhida sem necessidade. Fica como plano B.

## Consequências
- (+) Combinação testada pelo Spring, com correções futuras e sem chamadas externas.
- (−) O projeto depende de uma licença *source-available*. Um uso comercial concorrente, que não é o caso, exigiria reavaliação.

## Riscos
Mudança futura de licença ou de política do fabricante. Mitigação: SQL puro nos changesets, o que torna a migração barata.

## Reavaliar quando
O projeto passar a ter finalidade comercial, for incorporado a um produto que ofereça gestão de schema, ou o BOM do Spring mudar de ferramenta.
