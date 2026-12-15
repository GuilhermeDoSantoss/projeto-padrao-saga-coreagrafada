# Proteção de `main` — procedimento para o responsável

> **Estado atual (conferido pela API autenticada em 2026-12-15, início da Fase 6): `main` está protegida.** O responsável importou a regra: ruleset **`main-protection`** (id 29554232), `enforcement: active`, alvo `~DEFAULT_BRANCH`, com `deletion`, `non_fast_forward`, `pull_request` e `required_status_checks` (`strict`) para os 4 checks abaixo. **Diferença em relação à proposta desta página, mais restritiva:** `bypass_actors` está vazio (`current_user_can_bypass: never`), ou seja, nem o admin contorna a regra pela tela do PR. Se quiser o bypass "só por pull request" descrito abaixo, o ajuste é feito no GitHub pelo responsável. O ruleset antigo `prr` continua `disabled`.
>
> Histórico: até o #39 a proteção não estava ativa (proteção de branch 404, `prr` desativado); o proxy da sessão do Claude Code recusa escrita em rulesets (HTTP 403), por isso a aplicação foi feita pelo responsável.

## Por que agora

Os PRs #34, #35, #36 e #37 foram integrados **13 a 19 segundos depois de o CI do PR começar**, antes de qualquer resultado. Todos terminaram verdes depois, mas isso foi sorte, não controle. Com os checks obrigatórios, o botão de merge fica bloqueado até os 4 jobs passarem.

## O que a regra faz

| Regra | Valor | Motivo |
|---|---|---|
| Alvo | Branch padrão (`main`) | — |
| Exigir pull request | 0 aprovações | O projeto tem um único mantenedor; exigir 1 aprovação bloquearia os próprios PRs |
| Exigir checks | `Build, unit and architecture tests`, `Integration tests (Testcontainers)`, `Secret scan (gitleaks)`, `Dependency review`, todos da origem **GitHub Actions** (id 15368), com o branch atualizado em relação a `main` | Nada entra com check vermelho ou ainda rodando |
| Bloquear force push e exclusão | Ativo | Histórico de `main` imutável |
| Bypass | Papel **Repository admin**, **só por pull request** | Manutenção autorizada: um merge urgente continua possível, mas exige marcar explicitamente "bypass rules" na tela do PR. Push direto em `main` fica bloqueado para todos |

Os nomes dos checks foram confirmados pela API nos check-runs de `279e255` (PR #37) e `a1a4bd6` (`main`). Todos são do app `github-actions` (id 15368).

## Não cria bloqueio permanente

- Os 4 jobs rodam em **todo** PR: os workflows não têm filtro de caminho, então PRs só de documentação e PRs do Dependabot também os recebem.
- O `Dependency review` agora fica num workflow próprio (`.github/workflows/dependency-review.yml`), que roda **só** em `pull_request`. Antes, ele ficava dentro do `ci.yml` e aparecia como `skipped` em todo push. Como check pulado conta como aprovado, o run de push do mesmo commit podia satisfazer o check obrigatório sem nenhuma revisão de dependências. **Aplique a regra depois do merge do PR que traz essa mudança**, senão a brecha continua aberta até lá.
- Um run cancelado por concorrência (commit novo no mesmo branch) só deixa o PR esperando o run do commit novo.

## Como aplicar (escolha um)

**A. Importar o arquivo (recomendado):**
1. Settings → Rules → Rulesets → **New ruleset** → **Import a ruleset**.
2. Escolha [`main-protection-ruleset.json`](main-protection-ruleset.json) deste diretório.
3. Confira na tela: Enforcement **Active**, alvo **Default branch**, os 4 checks com a origem **GitHub Actions** e o bypass **Repository admin — For pull requests only**. Clique em **Create**.
4. Opcional: apague o ruleset antigo `prr`, que está desativado e fica redundante.

**B. Pela linha de comando, no seu computador, com as suas credenciais:**

```bash
gh api -X POST repos/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/rulesets --input docs/operations/main-protection-ruleset.json
```

**Conferência depois de aplicar** (deve listar `pull_request`, `required_status_checks`, `non_fast_forward` e `deletion`):

```bash
gh api repos/GuilhermeDoSantoss/projeto-padrao-saga-coreagrafada/rules/branches/main --jq '.[].type'
```

## Consequência no dia a dia

- O botão **Merge** fica cinza até os 4 checks passarem no último commit do PR. É o comportamento desejado.
- Se `main` avançar enquanto um PR está aberto, o GitHub pede **Update branch** antes do merge, e os checks rodam de novo nesse commit.
- Para uma emergência, o admin pode marcar "Merge without waiting for requirements to be met (bypass rules)". Fica registrado no histórico do PR.
