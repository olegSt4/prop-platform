# PROP

Proactive Resource Orchestration Platform is an academic proof of concept for Laboratory Work 3. It is designed to demonstrate microservice orchestration and event-driven choreography through forecast-based replica decisions. The planned demo uses real REST, RabbitMQ, and PostgreSQL with deterministic HTTP simulations of Kubernetes, Prometheus, and a model registry.

## Current status

M2 implements the Kubernetes, Prometheus, and Model Registry HTTP stubs. The Maven reactor still builds ten Spring Boot applications. The six domain services and Gateway remain skeletons. Domain workflows, gateway routes, and container deployment are later milestones.

## Technology baseline

Java 21 LTS, Maven 3.9.16, Spring Boot 3.5.16, Spring Cloud 2025.0.3, Spring Cloud Gateway Server Web MVC 4.3.5, and Springdoc OpenAPI WebMVC UI 2.10.1. PostgreSQL 17.12 and RabbitMQ Management 4.4.1 are planned runtime dependencies. PostgreSQL JDBC 42.7.15 is the explicit security override. The parent and BOMs manage the other supported versions, including Flyway 11.7.2, Testcontainers 1.21.4, JUnit Jupiter 5.12.2, Mockito 5.17.0, and Surefire and Failsafe 3.5.6.

## Modules

| Module | Planned responsibility |
|---|---|
| `gateway` | External REST routing |
| `services/infrastructure-service` | Cluster registration, workload discovery, and topology |
| `services/telemetry-service` | Metric validation and windows |
| `services/forecasting-service` | Deterministic demonstration forecasts |
| `services/policy-service` | Scaling policies |
| `services/planning-service` | Replica decisions and plan lifecycle |
| `services/execution-service` | Simulated scaling and readiness verification |
| `stubs/kubernetes-stub` | Simulated workloads and replica state |
| `stubs/prometheus-stub` | Synthetic metric series |
| `stubs/model-registry-stub` | Demo model metadata and parameters |

## Build and test

Use a Java 21 JDK. The Maven Wrapper verifies the pinned Maven distribution when it downloads it. First use may need access to Maven Central for Maven, dependencies, and plugins.

Ubuntu:

```bash
./mvnw --version
./mvnw test
./mvnw clean verify
```

Windows PowerShell:

```powershell
.\mvnw.cmd --version
.\mvnw.cmd test
.\mvnw.cmd clean verify
```

The default build runs `*Test` unit, smoke, and stub HTTP contract tests and packages one executable Boot JAR per module. These tests require no Docker, database, broker, or external HTTP service. The opt-in `integration` profile is reserved for `*IT` tests requiring integration infrastructure. To test just the stubs, run `./mvnw -pl stubs/kubernetes-stub,stubs/prometheus-stub,stubs/model-registry-stub test` on Ubuntu or use `.\mvnw.cmd` in place of `./mvnw` on Windows.

## Run the stubs locally

After `clean verify`, run each JAR in a separate terminal on Java 21. All stubs default to port 8080. The arguments below provide separate loopback ports for running them together.

```text
java -jar stubs/kubernetes-stub/target/kubernetes-stub-0.1.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=18081
java -jar stubs/prometheus-stub/target/prometheus-stub-0.1.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=18082
java -jar stubs/model-registry-stub/target/model-registry-stub-0.1.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=18083
```

Each stub exposes `/actuator/health`, `/v3/api-docs`, and `/swagger-ui/index.html`. Fixture controls are for local tests and demonstrations. Reset fixtures only when no scaling operation is active.

| Stub | Method and path | Behavior |
|---|---|---|
| Kubernetes | GET `/stub/v1/clusters/{clusterRef}/access` | `demo-cluster` returns `{"authorized":true}`. The synthetic `demo-denied-cluster` returns 403. |
| Kubernetes | GET `/stub/v1/clusters/{clusterRef}/deployments` | Lists the cluster's deployments and their current desired and ready counts. |
| Kubernetes | GET `/stub/v1/clusters/{clusterRef}/topology` | Returns application `online-store` and edges from order-service to payment-service and inventory-service. |
| Kubernetes | GET `/stub/v1/clusters/{clusterRef}/deployments/{namespace}/{name}` | Returns one deployment and its current state. |
| Kubernetes | PUT `/stub/v1/clusters/{clusterRef}/deployments/{namespace}/{name}/replicas` | Accepts `{"desiredReplicas":5}` and returns the deployment after setting the absolute target. |
| Kubernetes | PUT `/stub/v1/fixtures` | Sets desired and ready counts, readiness delay, and failure mode for a known deployment. Returns 204. |
| Prometheus | GET `/stub/v1/metrics` | Takes `clusterRef`, `namespace`, `deploymentName`, and optional `sampleCount` (default 5). Returns an object containing the latest N aligned samples in ascending timestamp order. |
| Prometheus | PUT `/stub/v1/fixtures` | Replaces the three aligned series, sample age, and spacing for a known deployment. Returns 204. |
| Kubernetes and Prometheus | POST `/stub/v1/fixtures/reset` | Restores that stub's defaults. Returns 204. |
| Model Registry | GET `/stub/v1/models/active` | Returns `linear-trend-model` version `1.0.0`, type `LINEAR_TREND`, and parameters `windowSize=5` and `forecastHorizonSeconds=60`. |

In namespace `shop`, the initial desired and ready counts are 2/2 for order-service, 1/1 for payment-service, and 2/2 for inventory-service. A changed desired count takes effect immediately. Ready replicas catch up after three seconds by default, without blocking the request. Repeating a target preserves the original deadline. A readiness failure retains the prior ready count. Kubernetes fixture requests include `clusterRef`, `namespace`, `deploymentName`, `desiredReplicas`, `readyReplicas`, `readinessDelaySeconds`, and `failReadiness`.

Prometheus seeds each demo workload with RPS 200, 250, 300, 350, and 400, CPU 30%, 40%, 50%, 60%, and 70%, and network throughput from 10,000 to 18,000 bytes/s in steps of 2,000. The newest default sample uses the current UTC time and earlier samples are 60 seconds apart. Fixture requests include `clusterRef`, `namespace`, `deploymentName`, the arrays `rps`, `cpuPercent`, and `networkBytesPerSecond`, and the integers `sampleAgeSeconds` and `spacingSeconds`. For example, a sample age of 61 seconds produces stale data for Telemetry validation in a later milestone. Query counts must be from 2 to 60 and fit the stored fixture.

Invalid requests, denied access, and unknown resources use `application/problem+json` with codes `INVALID_REQUEST`, `ACCESS_DENIED`, and `NOT_FOUND`, respectively. Kubernetes and Prometheus fixture changes are in memory and reset at restart.

## Prototype limitations

The planned forecast is a deterministic demonstration, and scaling changes simulated replica state. Production availability, trained model accuracy, exactly-once messaging, and automatic crash reconciliation are outside scope. Spring Boot 3.5.x and Spring Cloud 2025.0.x have reached end of open-source support. The selected public releases retain known support and security limitations accepted for this local academic prototype.
