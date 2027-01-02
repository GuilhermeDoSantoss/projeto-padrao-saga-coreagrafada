# Documentação — Saga Commerce

> Visão geral do sistema: [README principal](../README.md). Andamento, pendências e decisões, com evidências: [PROJECT_CHECKLIST.md](PROJECT_CHECKLIST.md).

## Arquitetura e decisões

| Documento | Conteúdo |
|---|---|
| [architecture/phase-0-blueprint.md](architecture/phase-0-blueprint.md) | Blueprint de System Design: produto, requisitos, arquitetura, domínio, consistência, dados, APIs, riscos e revisões |
| [architecture/diagrams.md](architecture/diagrams.md) | Fontes Mermaid: C4, topologia do Compose, arquitetura interna, sequências, recuperação e observabilidade |
| [architecture/state-machines.md](architecture/state-machines.md) | Máquinas de estado de Order, StockReservation, Payment, Outbox e Inbox |
| [architecture/orders-service.md](architecture/orders-service.md) · [inventory-service.md](architecture/inventory-service.md) · [payments-service.md](architecture/payments-service.md) | Cada serviço como implementado: camadas, sequências, garantias e mapa de classes |
| [architecture/reference-analysis.md](architecture/reference-analysis.md) | Análise da referência funcional: o que foi preservado, adaptado e melhorado |
| [adr/](adr/README.md) | ADR-001 a ADR-017 |
| [events/event-catalog.md](events/event-catalog.md) | Envelope, headers, os sete eventos, consumer groups, DLTs e evolução de contrato |
| [assets/](assets/generate_assets.py) | Banner, diagrama de arquitetura e roadmap do README, gerados como código |

## Operação

| Documento | Conteúdo |
|---|---|
| [operations/phase-1-runbook.md](operations/phase-1-runbook.md) | Execução local, portas, topologia do Kafka, bancos e solução de problemas |
| [operations/dlt-runbook.md](operations/dlt-runbook.md) | Política de retry, as 8 DLTs, replay auditado, eventos `PARKED`, sinais da reconciliação e retenção |
| [operations/observability.md](operations/observability.md) | Pipelines de traces, logs e métricas, propagação pelo outbox, catálogo de métricas, dashboards e investigação de um pedido |
| [operations/slos.md](operations/slos.md) | SLIs, SLOs candidatos e cada alerta, com validação |
| [operations/observability-demo-script.md](operations/observability-demo-script.md) | Sequência de telas para demonstrar a observabilidade |
| [operations/infrastructure-and-capacity.md](operations/infrastructure-and-capacity.md) | Perfis Docker, memória medida, CI e scripts |
| [operations/main-protection.md](operations/main-protection.md) | Proteção de `main` com os 4 checks obrigatórios |

## Qualidade e evidências

| Documento | Conteúdo |
|---|---|
| [testing/test-strategy.md](testing/test-strategy.md) | Pirâmide de testes, injeção de falhas e evidências |
| [testing/E2E_SCENARIOS.md](testing/E2E_SCENARIOS.md) | Os 20 cenários de ponta a ponta, com estado, teste e evidência |
| [testing/evidence/performance-baseline.md](testing/evidence/performance-baseline.md) | Benchmark reproduzível: método, ambiente, resultados e defeitos encontrados pela medição |
| [testing/evidence/final-audit.md](testing/evidence/final-audit.md) | Auditoria final: instalação do zero, defeitos corrigidos, falhas na stack real, carga e riscos residuais |
| [testing/evidence/final-review-pr2.md](testing/evidence/final-review-pr2.md) · [final-review-pr1.md](testing/evidence/final-review-pr1.md) | Revisões finais: segurança, arquitetura, dependências, performance, correções e gates |
| [testing/evidence/audit-2026-12-15.md](testing/evidence/audit-2026-12-15.md) | Auditoria geral do repositório contra o System Design |
| [testing/evidence/phase-1.md](testing/evidence/phase-1.md) a [phase-6.md](testing/evidence/phase-6.md) | Registros históricos de cada entrega: testes, execuções reais, exemplos e defeitos corrigidos |

## Apresentação e acompanhamento

| Documento | Conteúdo |
|---|---|
| [presentation/roteiros-video.md](presentation/roteiros-video.md) | Roteiros de apresentação (curto e técnico) com a sequência de demonstração |
| [PROJECT_CHECKLIST.md](PROJECT_CHECKLIST.md) | Checklist mestre: estado de cada atividade, pendências, quality gates, PRs e riscos |
| [references.md](references.md) | Fontes consultadas e versões verificadas |
