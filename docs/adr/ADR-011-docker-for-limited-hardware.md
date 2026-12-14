# ADR-011 — Docker para hardware limitado

**Status:** Aceito (aprovado em 2026-12-14) · **Data:** 2026-12-14

## Contexto
O ambiente de desenvolvimento é um notebook Ubuntu com cerca de 4 GB de RAM e Intel Celeron N4000 (2 núcleos, **sem AVX**). A referência sobe 14 containers de uma vez, com ZooKeeper e tags `latest`.

## Problema
Como desenvolver e demonstrar o sistema nesse hardware sem sacrificar a reprodutibilidade?

## Decisão
1. Docker Compose com **perfis**: `core` (Kafka KRaft, MySQL, PostgreSQL), `observability` (Collector, Jaeger, Loki, Prometheus, Grafana) e `tools` (Kafka UI). Sem perfil `cache` na v1 (ADR-012).
2. **Versões fixadas** (sem `latest`) e `mem_limit` em todos os containers.
3. **Tuning** de baixa memória: heap do Kafka de 256 a 384 MB; MySQL com `performance_schema=OFF` e `innodb_buffer_pool_size` reduzido; PostgreSQL com `shared_buffers` reduzido; JVMs dos serviços com `-Xmx` de 192 a 256 MB e `SerialGC`.
4. **Serviços rodando no host por padrão** (`mvn spring-boot:run` ou jar), um ou dois por vez durante as fases. Containers dos serviços apenas para a demo completa.
5. **Sem imagens nativas (GraalVM)**, nem para o Kafka (`apache/kafka-native`) nem para os serviços, até validar a compatibilidade com CPU sem AVX (R-15).
6. **E2E completo no CI** (GitHub Actions) ou em máquina com 8 GB ou mais. No notebook, apenas testes unitários e de integração por serviço.
7. Fase 1 entrega uma **tabela de consumo medido** (`docker stats`, RSS das JVMs) que substitui as estimativas.
8. Ports publicados apenas em `127.0.0.1`.

## Alternativas consideradas
- **Stack completa sempre ligada:** inviável em 4 GB com IDE (estimativa no plano de infraestrutura).
- **Kubernetes local (kind ou minikube):** sobrecarga incompatível com o hardware.
- **Ambiente remoto (Codespaces):** é viável como complemento para gravar a demo completa, mas não substitui o desenvolvimento local.

## Consequências
- (+) Desenvolvimento viável e builds reprodutíveis.
- (−) No notebook, a experiência fica fragmentada (nunca tudo ligado ao mesmo tempo), e a demo completa depende de outra máquina ou do CI.

## Trade-offs
Escolhemos viabilidade local em vez de paridade total com a demo completa.

## Riscos
- As estimativas de memória podem estar erradas para mais ou para menos. A medição na Fase 1 resolve.
- Alguma imagem exigir instruções de CPU ausentes, o que será testado imagem por imagem na Fase 1.

## Reavaliar quando
Houver uma máquina de desenvolvimento com 8 GB ou mais.

## Referências
fidelissauro.dev/performance-capacidade-escalabilidade (capacidade, gargalos e saturação de recursos).
