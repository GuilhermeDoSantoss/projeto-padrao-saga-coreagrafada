# Documentação — Saga Commerce

> Fase 0 — Discovery, Product Thinking & System Design: **aprovada em 2026-12-14**, com ajustes (ver seção 28 do blueprint).
> Fase 1 — Foundation & Infrastructure: **integrada em `main`**; implementação validada, gates de CI pendentes.
>
> **Andamento real e evidências: [PROJECT_CHECKLIST.md](PROJECT_CHECKLIST.md).**

| Documento | Conteúdo |
|---|---|
| [PROJECT_CHECKLIST.md](PROJECT_CHECKLIST.md) | **Checklist mestre**: estado de cada fase e atividade, quality gates, PRs, riscos, decisões pendentes e preparação do vídeo |
| [testing/E2E_SCENARIOS.md](testing/E2E_SCENARIOS.md) | Registro dos 20 cenários E2E (estado, classe de teste, evidência) |
| [architecture/phase-0-blueprint.md](architecture/phase-0-blueprint.md) | Blueprint completo: produto, requisitos, arquitetura, domínio, consistência, dados, APIs, observabilidade, segurança, roadmap, riscos, revisões e decisões aprovadas |
| [architecture/reference-analysis.md](architecture/reference-analysis.md) | O que a referência faz, o que preservamos, o que adaptamos e os problemas encontrados no código dela |
| [architecture/state-machines.md](architecture/state-machines.md) | Máquinas de estado de Order, StockReservation, Payment, Outbox e Inbox |
| [architecture/diagrams.md](architecture/diagrams.md) | C4 de contexto e de containers, arquitetura interna e sequências |
| [events/event-catalog.md](events/event-catalog.md) | Envelope, headers, os sete eventos, consumer groups, DLTs e evolução de contrato |
| [adr/](adr/README.md) | ADR-001 a ADR-016 |
| [testing/test-strategy.md](testing/test-strategy.md) | Pirâmide, mapa E2E-01 a E2E-20, injeção de falhas, evidências |
| [operations/infrastructure-and-capacity.md](operations/infrastructure-and-capacity.md) | Perfis Docker, memória (estimada e medida), CI, scripts, plano de desempenho |
| [operations/phase-1-runbook.md](operations/phase-1-runbook.md) | Guia de execução da fundação, topologia do Kafka, bancos, perfil leve e troubleshooting |
| [testing/evidence/phase-1.md](testing/evidence/phase-1.md) | Evidências reais da Fase 1: build, testes, Compose, smoke, recuperação, memória e defeitos corrigidos |
| [references.md](references.md) | Fontes consultadas, status de leitura e versões verificadas |
