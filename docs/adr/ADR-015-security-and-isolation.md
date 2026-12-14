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
