# ADR-015 — Segurança e isolamento de serviços

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
A v1 é uma demonstração local, sem frontend e sem usuários reais. A referência usa senhas `root`, Grafana anônimo como Admin, todas as portas em `0.0.0.0` e credenciais em arquivo versionado.

## Problema
Qual nível de segurança é proporcional ao ambiente, e o que precisa mudar antes de uma exposição pública?

## Decisão
1. **Sem autenticação na v1**, como limitação **explícita**. Nada de JWT "decorativo".
2. **Segredos:** nenhum versionado; `.env.example` com valores fictícios; `.gitignore` cobre `.env`; varredura de segredos no CI.
3. **Rede:** portas publicadas apenas em `127.0.0.1`; Kafka e bancos na rede interna do Compose.
4. **Bancos:** um usuário por serviço, com `GRANT` só no próprio database.
5. **Grafana:** sem Admin anônimo; senha via `.env`.
6. **Actuator:** expõe apenas `health`, `info` e `prometheus`; `show-details=never`.
7. **Desserialização:** sem *type headers* e sem pacotes confiáveis curinga.
8. **Erros:** Problem Details sanitizados (sem stack trace, SQL ou detalhes internos).
9. **Dados:** nenhum dado de cartão; logs sem payload completo.
10. **Checklist para exposição pública** (documentado e não implementado): Spring Security com OAuth2 Resource Server; chave de idempotência por *principal*; TLS; SASL ou mTLS no Kafka com ACLs; usuário de migração separado; *secret manager*; rate limiting na borda.

## Alternativas consideradas
- **JWT com usuário fixo:** dá aparência de segurança sem modelo real de identidade.
- **API key estática:** baixo custo, mas sem valor real de segurança num ambiente local. Pode ser útil se a demo for exposta temporariamente.
- **Cookies HttpOnly/SameSite:** só fazem sentido com cliente navegador, que não existe na v1.

## Consequências
- (+) Superfície mínima e honesta, sem segredos no repositório.
- (−) Não está pronto para exposição pública sem o checklist.

## Trade-offs
Segurança proporcional ao ambiente, com o caminho de endurecimento documentado.

## Riscos
Alguém expor a demo publicamente como está. Mitigação: aviso destacado no README e bind em `127.0.0.1` por padrão.

## Reavaliar quando
Houver frontend, usuários reais ou exposição fora do `localhost`.

## Nota da revisão final, PR 2 (2026-12-15)

Auditoria de segurança (revisor A). Os itens 3, 4 e 6 da decisão foram reforçados; nenhum item foi relaxado.

- **Porta de gerenciamento (PEND-F6-03, achado F7):** o Actuator saiu da porta da API. Cada serviço tem `management.server.port` próprio (Orders 9081, Inventory 9082, Payments 9083). A porta da API devolve 404 em `/actuator/**` (teste nos três `*FoundationIT`, no E2E e no smoke).
- **API em loopback (achado F1):** `server.address` padrão `127.0.0.1`. A porta de gerenciamento escuta onde o Prometheus a alcança: no Linux com Docker Engine, o *gateway* da bridge do Docker (`scripts/start-services.sh`); onde esse endereço não é da própria máquina (Docker Desktop, WSL, *rootless*), `127.0.0.1`. O smoke prova por comportamento que a API recusa conexão nesse endereço.
- **Filtro do Actuator (achado F7):** decide pelo caminho despachado (`servletPath`), não pela URI crua, que aceitava variações como `//actuator`.
- **Limite do corpo (achado F6):** `saga.http.max-request-body` (padrão 16 KB) nos serviços com corpo (Orders e Inventory), com `Content-Length` declarado e com *chunked*. Resposta 413 RFC 9457 `PAYLOAD_TOO_LARGE`. Antes, um corpo válido de 20 KiB era aceito.
- **Grants do MySQL (achado F8, item 4):** `GRANT ALL ON orders_db.*` tratava `_` como curinga, e o usuário podia criar `orders1db`. Agora o nome é escapado e os privilégios são listados (sem `ALL` e sem `GRANT OPTION`). Ver `SharedMySqlIsolationIT`.
- **Erros do provedor (achado F2, item 8):** a API de pagamentos não expõe mais nome de exceção nem mensagem; só os códigos `UNCLASSIFIED_PROVIDER_FAILURE` e `PROVIDER_AMOUNT_MISMATCH`.
- **Replay (achado F5):** o `ops-cli` só reenvia para o tópico que dá nome à DLT. Ver ADR-017.
- **Cadeia de suprimentos (achado F9):** *actions* fixadas por commit, `persist-credentials: false`, imagem do gitleaks por *digest* e verificação SHA-256 da distribuição do Maven.
- **Dependências:** `snappy-java` 1.1.10.9 e `lz4-java` 1.11.4 fixados na época (em 2026-12-31: 1.1.10.12 e 1.16.0, pelo Dependabot) (6 avisos, 3 deles HIGH, nas versões trazidas pelo `kafka-clients`). O scanner OSV `scripts/check-dependency-vulnerabilities.sh` termina com 0 avisos.
- **Imagens Docker:** o Trivy aponta CVEs de pacotes do sistema e de binários auxiliares em imagens que já estão no *patch* mais recente da linha. A remediação depende dos fornecedores. O risco é aceito para a demo local, porque todas as portas ficam em `127.0.0.1` (`docs/testing/evidence/final-review-pr2.md`).
- **Aceito sem mudança (achado F10):** ausência de autenticação na v1, item 1.
