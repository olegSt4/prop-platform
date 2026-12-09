# PROP

Proactive Resource Orchestration Platform is an academic proof of concept for Laboratory Work 3 on microservice orchestration and choreography. A manually triggered forecast starts a workflow that predicts load, plans a replica change, and verifies the outcome. The demonstration uses real REST, RabbitMQ, and PostgreSQL with deterministic HTTP simulations of Kubernetes, Prometheus, and a model registry.

## Architecture

The API Gateway routes public REST requests to six services. Infrastructure registers clusters and discovers workloads. Telemetry validates metric windows. Forecasting fits a linear trend to the samples and publishes a forecast. Policy stores scaling rules. Planning bounds the replica target by the current policy and rejects decisions under a disabled policy with `POLICY_DISABLED`. Execution revalidates actionable plans, changes the simulated replica target, and checks desired and ready counts. Services resolve one another by Compose service name.

The four persistent services own separate PostgreSQL databases. RabbitMQ carries forecasts, actionable plans, and execution outcomes. The service inventory, queue topology, and workflow diagrams are in [ARCHITECTURE.md](ARCHITECTURE.md).

## Docker quickstart

Use Docker Engine or Docker Desktop in Linux-container mode with the Docker Compose plugin and BuildKit. The pinned images supply Java and Maven for the build.

Create `.env` from [`.env.example`](.env.example) with `cp .env.example .env` on Ubuntu or `Copy-Item .env.example .env` in PowerShell. Replace all six password placeholders with local demonstration values. `RABBITMQ_USER` and `RABBITMQ_VHOST` default to `prop`. Reuse the same environment file with existing volumes. PostgreSQL initialization runs only on an empty volume. Editing the environment file leaves existing database and broker credentials in place.

```text
docker compose --parallel 1 -p prop build
docker compose -p prop up --no-build -d --wait --wait-timeout 240
docker compose -p prop ps
```

Check that all twelve containers are healthy. Open [Swagger UI](http://127.0.0.1:18080/swagger-ui/index.html) and select a domain service. API calls use the Gateway origin. [RabbitMQ Management](http://127.0.0.1:15672/) uses the demonstration broker login. Both ports bind to loopback.

## Demonstration

Enable the demo overlay in the same Compose project to expose the stub fixture APIs on loopback ports 18081–18083.

```text
docker compose -p prop -f compose.yaml -f compose.demo.yaml up --no-build -d --wait --wait-timeout 240
```

Run one scenario at a time. Ubuntu needs Bash, curl, jq, and GNU date.

```bash
bash scripts/demo.sh E01
bash scripts/demo.sh all
```

On Windows, the equivalent commands use PowerShell 7. PowerShell and Windows Docker Desktop remain `NOT_TESTED`.

```powershell
pwsh -File scripts/demo.ps1 -Scenario E01
pwsh -File scripts/demo.ps1 -Scenario all
```

Both scripts default to the Compose loopback addresses. Override them with `PROP_DEMO_GATEWAY_URL`, `PROP_DEMO_KUBERNETES_URL`, `PROP_DEMO_PROMETHEUS_URL`, and `PROP_DEMO_MODEL_REGISTRY_URL`. Use `bash scripts/demo.sh --help` for Bash options. PowerShell accepts `-Gateway`, `-Kubernetes`, `-Prometheus`, `-ModelRegistry`, and `-EvidenceDir`. Reports are written to a new ignored directory under `docs/evidence/`.

For an optional live AMQP audit on the demo deployment, run `python3 scripts/demo-audit.py --env-file .env all`. The utility reads copies from a dedicated short-lived queue and removes that queue after the run. Application queues and DLQs are preserved.

[DEMO-GUIDE.md](DEMO-GUIDE.md) walks through the scenarios, fixture resets, and inspection of plans and operations. [HANDOVER.md](HANDOVER.md) covers Windows setup and troubleshooting. Use the same Compose files and environment file at shutdown to preserve the named volumes.

```text
docker compose -p prop -f compose.yaml -f compose.demo.yaml down
```

For a base-only deployment, use `docker compose -p prop down`.

## Testing and optional host build

Use a JDK 21 and the included Maven Wrapper for host builds. On first use, the Wrapper needs access to Maven Central to download and verify Maven 3.9.16 and to resolve build dependencies and plugins. It supplies the Maven distribution.

| Task | Ubuntu | Windows PowerShell · NOT_TESTED |
|---|---|---|
| Check the Wrapper | `./mvnw --version` | `.\mvnw.cmd --version` |
| Run unit and HTTP contract tests | `./mvnw test` | `.\mvnw.cmd test` |
| Run tests and package all ten applications | `./mvnw clean verify` | `.\mvnw.cmd clean verify` |
| Run the opt-in Docker-backed suites | `./mvnw -Pintegration verify` | `.\mvnw.cmd -Pintegration verify` |

The default build runs `*Test` suites without Docker, PostgreSQL, RabbitMQ, or external HTTP services. To test only the stubs on Ubuntu, run `./mvnw -pl stubs/kubernetes-stub,stubs/prometheus-stub,stubs/model-registry-stub test`. The opt-in `*IT` suites require Docker and use the pinned PostgreSQL and RabbitMQ images.

See [TESTING-SUMMARY.md](TESTING-SUMMARY.md) for the post-refactoring build, earlier integration and acceptance runs, the AMQP regression, and evidence provenance. [ACADEMIC-SUMMARY.md](ACADEMIC-SUMMARY.md) summarizes the laboratory findings.

## Optional development workflow with individual JARs

Use `clean verify` to build the JARs and start each needed process in its own terminal with JDK 21. To run a module from the repository root, substitute its module directory and artifact ID in the command below. Use the indicated ports to match the dependency URLs.

```text
java -jar <module-directory>/target/<artifact-id>-0.1.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=<port>
```

| Module directory | Port | HTTP dependency variables for that process |
|---|---:|---|
| `stubs/kubernetes-stub` | 18081 | |
| `stubs/prometheus-stub` | 18082 | |
| `stubs/model-registry-stub` | 18083 | |
| `services/infrastructure-service` | 18084 | `PROP_KUBERNETES_BASE_URL` → port 18081 |
| `services/policy-service` | 18085 | `PROP_INFRASTRUCTURE_BASE_URL` → port 18084 |
| `services/telemetry-service` | 18086 | `PROP_PROMETHEUS_BASE_URL` → port 18082 |
| `services/forecasting-service` | 18087 | `PROP_INFRASTRUCTURE_BASE_URL` → port 18084, `PROP_TELEMETRY_BASE_URL` → port 18086, `PROP_MODEL_REGISTRY_BASE_URL` → port 18083 |
| `services/planning-service` | 18088 | `PROP_INFRASTRUCTURE_BASE_URL` → port 18084, `PROP_POLICY_BASE_URL` → port 18085 |
| `services/execution-service` | 18089 | `PROP_INFRASTRUCTURE_BASE_URL` → port 18084, `PROP_POLICY_BASE_URL` → port 18085, `PROP_KUBERNETES_BASE_URL` → port 18081 |

Set each HTTP dependency to a base URL such as `http://127.0.0.1:18081`. Provision `infrastructure_db`, `policy_db`, `planning_db`, and `execution_db` with separate roles. Set `PROP_DATABASE_URL`, `PROP_DATABASE_USERNAME`, and `PROP_DATABASE_PASSWORD` for each corresponding process. Flyway applies the service's migrations and Hibernate validates the resulting schema.

Point Forecasting, Planning, and Execution to the same RabbitMQ virtual host. Set `PROP_RABBITMQ_HOST`, `PROP_RABBITMQ_PORT`, `SPRING_RABBITMQ_USERNAME`, `SPRING_RABBITMQ_PASSWORD`, and, when needed, `SPRING_RABBITMQ_VIRTUAL_HOST`. Give their broker accounts permissions for the service topology. Start all three before triggering a forecast so its downstream queues and bindings exist.

For direct calls, use each service or stub's `/actuator/health`, `/v3/api-docs`, and `/swagger-ui/index.html`. Register `demo-cluster` with `POST /api/v1/clusters` and JSON `{"clusterRef":"demo-cluster","name":"Demo cluster"}`. Find the `order-service` workload UUID with `GET /api/v1/workloads`. Use the following demonstration payload with `POST /api/v1/policies`.

```json
{"workloadId":"<UUID from workload.identity.workloadId>","settings":{"minReplicas":1,"maxReplicas":10,"maxRpsPerReplica":100,"cooldownSeconds":60,"enabled":true}}
```

Run fixture resets only when no scaling operation is active. Kubernetes and Prometheus store fixture changes in memory and restore defaults on restart. A Prometheus fixture with `sampleAgeSeconds: 61` exercises stale telemetry. Execution readiness timing can be configured with `PROP_READINESS_POLL_INTERVAL` and `PROP_READINESS_TIMEOUT`. After a timeout or uncertain forecast POST, use its correlation ID to inspect the plan and operation before starting another forecast.

## Technology baseline

Java 21 LTS, Maven 3.9.16, Spring Boot 3.5.16, Spring Cloud 2025.0.3, Spring Cloud Gateway Server Web MVC 4.3.5, and Springdoc OpenAPI WebMVC UI 2.10.1. The runtime infrastructure uses PostgreSQL 17.12 and RabbitMQ Management 4.4.1. PostgreSQL JDBC 42.7.15 is the explicit security override. The parent and BOMs manage the other supported versions, including Flyway 11.7.2, Testcontainers 1.21.4, JUnit Jupiter 5.12.2, Mockito 5.17.0, and Surefire and Failsafe 3.5.6.

## Prototype limitations

The forecast is a deterministic demonstration using synthetic metrics and topology as context. Execution changes simulated replica state through the Kubernetes Stub. The recorded full-system acceptance results apply to Ubuntu. Windows Docker Desktop and PowerShell syntax and execution remain `NOT_TESTED`. Production availability, trained model accuracy, exactly-once messaging, and automatic crash reconciliation are outside scope. Spring Boot 3.5.x and Spring Cloud 2025.0.x have reached end of open-source support. The selected public releases retain known support and security limitations accepted for this local academic prototype.

## Optional build-only CA trust

Use the default pinned builder and public Maven Central for a fresh checkout. If a local TLS interception policy prevents the builder from validating Maven Central, obtain approval for a CA-only Java trust store appropriate to that machine. Keep certificate validation enabled. Keep the trust store outside the checkout and use the existing optional BuildKit secret named `maven_truststore`.

For example, create a local ignored file named `.env.build-ca` with the Compose override below. Set `PROP_MAVEN_CA_FILE` in your terminal to the location of the approved CA-only file. Use `export PROP_MAVEN_CA_FILE='<local-file>'` in Bash or `$env:PROP_MAVEN_CA_FILE = '<local-file>'` in PowerShell. PowerShell instructions are `NOT_TESTED`.

```yaml
services:
  gateway: &build-ca
    build:
      secrets: [maven_truststore]
  infrastructure-service: *build-ca
  telemetry-service: *build-ca
  forecasting-service: *build-ca
  policy-service: *build-ca
  planning-service: *build-ca
  execution-service: *build-ca
  kubernetes-stub: *build-ca
  prometheus-stub: *build-ca
  model-registry-stub: *build-ca
secrets:
  maven_truststore:
    file: "${PROP_MAVEN_CA_FILE:?Set the approved local CA-only file}"
```

```text
docker compose --parallel 1 -p prop -f compose.yaml -f .env.build-ca build
```

The Dockerfile mounts the trust store only for the Maven build step. Runtime Compose commands use the base file and optional demo overlay. Transfer the source and sanitized evidence separately from any local trust or credential material.
