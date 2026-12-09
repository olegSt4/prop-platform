# PROP

Proactive Resource Orchestration Platform is an academic proof of concept for Laboratory Work 3 on microservice orchestration and choreography. A manually triggered forecast starts a workflow that predicts workload demand, plans a replica change, and verifies the simulated scaling outcome.

An API Gateway fronts six domain services. The platform uses REST, RabbitMQ, and PostgreSQL for service communication and persistence. Deterministic HTTP stubs simulate Kubernetes, Prometheus, and a model registry. See [ARCHITECTURE.md](ARCHITECTURE.md) for service responsibilities, database ownership, event routing, and workflow diagrams.

## Technology stack

Java 21, Maven Wrapper 3.9.16, Spring Boot 3.5.16, Spring Cloud 2025.0.3 with Gateway Server Web MVC, Springdoc OpenAPI, PostgreSQL 17.12 with Flyway, RabbitMQ 4.4.1 Management, Docker Compose, and Testcontainers.

## Quickstart

Use Docker Engine or Docker Desktop in Linux-container mode, with the Docker Compose plugin and BuildKit. The pinned build image supplies Java and Maven.

Copy [`.env.example`](.env.example) to `.env` with `cp .env.example .env` on Ubuntu or `Copy-Item .env.example .env` in PowerShell. Replace the six example passwords with local demo values. Keep the same `.env` when reusing volumes. PostgreSQL initialization runs on an empty volume.

```sh
docker compose --parallel 1 -p prop build
docker compose -p prop up --no-build -d --wait --wait-timeout 240
docker compose -p prop ps
```

Check that all twelve containers are healthy. Open [Swagger UI](http://127.0.0.1:18080/swagger-ui/index.html) and select a service. Use the demo broker credentials for [RabbitMQ Management](http://127.0.0.1:15672/). Both endpoints bind to localhost.

## Demonstration

Enable the demo overlay to expose the stub fixture APIs on localhost ports 18081–18083.

```sh
docker compose -p prop -f compose.yaml -f compose.demo.yaml up --no-build -d --wait --wait-timeout 240
```

| Run | Ubuntu with Bash, curl, jq, and GNU date | PowerShell 7 · `NOT_TESTED` |
|---|---|---|
| E01 scale-up | `bash scripts/demo.sh E01` | `pwsh -File scripts/demo.ps1 -Scenario E01` |
| All E01–E10 scenarios | `bash scripts/demo.sh all` | `pwsh -File scripts/demo.ps1 -Scenario all` |

Run one demo at a time because the scripts update shared fixtures. E01 expects a scale-up from two to five ready replicas. Use the reported correlation ID to find its plan in Swagger UI at `GET /api/v1/plans?correlationId=<id>`, then query `GET /api/v1/operations?planId=<id>`. Run reports go to the ignored `docs/evidence/` directory.

Stop the demo with the same Compose files and `.env`. The command preserves named volumes.

```sh
docker compose -p prop -f compose.yaml -f compose.demo.yaml down
```

For a base-only deployment, use `docker compose -p prop down`.

## Tests

For a host build, use JDK 21 and allow Maven Wrapper access to Maven Central on first use. The Wrapper supplies the Maven distribution. The integration profile also requires Docker.

```sh
./mvnw clean verify
./mvnw -Pintegration verify
```

On Windows, use `.\mvnw.cmd` with the same arguments.

On Java refactoring commit `fd1d60c`, the integration profile passed **202 tests** in 2 min 3 s — 161 non-Docker tests and 41 Testcontainers integration tests, with zero failures, errors, or skips. The build produced **10 executable Spring Boot JARs**.

## Limitations

- E01–E10 passed on Ubuntu before the final Java refactoring and were not rerun afterward. Windows Docker Desktop and PowerShell syntax and execution remain `NOT_TESTED`.
- Forecasts use synthetic metrics, and scaling changes simulated replica state. The results demonstrate service coordination on the supplied fixtures.
- Exactly-once delivery, automatic crash reconciliation, and production availability are outside the prototype scope. The pinned Spring Boot 3.5.x and Spring Cloud 2025.0.x lines have reached end of open-source support.
