# Saga Commerce — Distributed Order Processing

Distributed order processing with a **choreographed Saga**, **Transactional Outbox/Inbox** and **Apache Kafka**,
built with **Java 21** and **Spring Boot 4.2** across three independent microservices.

> **Status:** Phase 1 (Foundation & Infrastructure). The business flows (orders, stock reservation, payments,
> compensation) are **not implemented yet**. They arrive in Phases 2–4. Nothing below claims otherwise.

## Why this project

An order must only be confirmed when stock is reserved **and** payment is authorized, but stock and payments live
in different services with different databases, so there is no global ACID transaction. Saga Commerce shows how to
keep business consistency with local transactions, events, intermediate states and compensations, and how to
recover from failures without losing events or duplicating effects.

## Architecture at a glance

| Service | Owns | Database | Port | Publishes |
|---|---|---|---|---|
| `orders-service` | Order and customer-facing saga state | MySQL `orders_db` | 8081 | `orders.created`, `orders.confirmed` |
| `inventory-service` | Catalog, prices, stock, reservations | PostgreSQL `inventory_db` | 8082 | `inventory.reserved`, `inventory.insufficient-stock`, `inventory.released` |
| `payments-service` | Payments via a simulated provider | MySQL `payments_db` | 8083 | `payments.authorized`, `payments.denied` |

- Services talk **only through Kafka** (seven topics, keyed by `orderId`); no synchronous HTTP inside the saga.
- Every service uses **hexagonal architecture** (`domain` / `application` / `infrastructure`), enforced by ArchUnit.
- `messaging-support` is a small **domain-free** shared module (topic provisioning, Kafka health checks; outbox and
  inbox from Phase 2), guarded by ArchUnit (decision D4).

Full design: [Phase 0 blueprint](docs/architecture/phase-0-blueprint.md) · [event catalog](docs/events/event-catalog.md) ·
[state machines](docs/architecture/state-machines.md) · [diagrams](docs/architecture/diagrams.md) · [ADRs](docs/adr/README.md).

## Phase status

| Phase | Scope | Status |
|---|---|---|
| 0 | Discovery, product thinking, system design | Done (approved 2026-12-14) |
| 1 | Foundation & infrastructure | **In review** (this branch) |
| 2 | Orders Service | Planned (early Jan 2027) |
| 3 | Inventory Service | Planned (Jan 2027) |
| 4 | Payments & saga completion | Planned (late Jan 2027) |
| 5 | Reliability engineering | Planned (early Feb 2027) |
| 6 | Observability (OpenTelemetry, Jaeger, Loki, Grafana) | Planned (Feb 2027) |
| 7 | Final review & portfolio | Planned (by 2027-02-28) |

## What Phase 1 delivers

- Maven multi-module build (parent POM, Maven Wrapper, enforcer rules, unit/integration split).
- Three bootable Spring Boot services with health, liveness and readiness probes.
- Liquibase migrations (database-specific SQL) for the technical tables: `outbox_events` and `processed_messages`.
- One MySQL instance with two isolated databases/users (D3) and PostgreSQL with a non-superuser owner role.
- Kafka 4.3 in KRaft mode; each service provisions the topics it owns, **retrying until the broker is reachable**,
  and never modifies an existing topic (only reports drift).
- Readiness ignores Kafka on purpose: services keep accepting writes while the broker is down (outbox, ADR-005).
- Docker Compose with profiles, health checks, memory limits and ports bound to `127.0.0.1`.
- Tests: unit, architecture (ArchUnit), integration (Testcontainers with real MySQL, PostgreSQL and Kafka).
- GitHub Actions: build, unit/architecture tests, integration tests, secret scan (gitleaks), dependency review.

## Quick start

Requirements: Docker with Compose v2, Java 21. Maven is optional (`./mvnw` downloads it).

```bash
scripts/init-env.sh
```

```bash
scripts/infra-up.sh core
```

```bash
./mvnw -DskipTests package
```

```bash
scripts/start-services.sh
```

```bash
scripts/smoke-test.sh --with-services
```

```bash
scripts/stop-services.sh && scripts/infra-down.sh
```

`init-env.sh` creates a git-ignored `.env` with random local passwords. See the
[Phase 1 runbook](docs/operations/phase-1-runbook.md) for every command, the Kafka topology and troubleshooting.

## Quality gates

| Gate | Command |
|---|---|
| Unit + architecture tests (no Docker) | `./mvnw -DskipITs verify` |
| Full build with integration tests (Docker) | `./mvnw verify` |
| Image tags consistent (Compose vs tests) | `scripts/check-image-versions.sh` |
| Secret scan | `scripts/check-secrets.sh` |
| Running stack | `scripts/smoke-test.sh --with-services` |

Evidence of the last real execution: [docs/testing/evidence/phase-1.md](docs/testing/evidence/phase-1.md).

## Technology

Java 21 · Spring Boot 4.2.0 · Spring Kafka 4.2 · Apache Kafka 4.3 (KRaft) · MySQL 8.4 · PostgreSQL 18 ·
Liquibase 5.0 · JUnit 6 · Mockito · Testcontainers 2.0 · ArchUnit · Docker Compose · GitHub Actions.
Planned: OpenTelemetry, Jaeger, Loki, Prometheus, Grafana (Phase 6).

## Repository layout

```text
messaging-support/        shared, domain-free messaging infrastructure
orders-service/           MySQL orders_db       (port 8081)
inventory-service/        PostgreSQL inventory_db (port 8082)
payments-service/         MySQL payments_db     (port 8083)
infrastructure/docker/    compose.yaml + database init scripts
scripts/                  init-env, infra-up/down, start/stop-services, smoke-test, checks
docs/                     architecture, ADRs, events, testing, operations
.github/                  CI workflow and Dependabot
```

## Known limitations

- No authentication: local demonstration only. Do not expose it publicly (ADR-015).
- Single Kafka broker with replication factor 1: **not** highly available.
- Business flows, observability stack and containerized services are not implemented yet (see phase status).
- Liquibase 5 is licensed under FSL-1.1-ALv2; see [ADR-016](docs/adr/ADR-016-liquibase-license.md).

## Credits

Functional and architectural inspiration: [vsouzx/choreography-saga-pattern](https://github.com/vsouzx/choreography-saga-pattern)
(Go/Kotlin). Saga Commerce is an independent Java implementation. No code was copied, and the design changes are
documented in the [reference analysis](docs/architecture/reference-analysis.md). System design concepts from the
[System Design Workbook](https://fidelissauro.dev/) by Matheus Fidelis.
