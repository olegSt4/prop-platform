# PROP

Proactive Resource Orchestration Platform is an academic proof of concept for Laboratory Work 3. It is designed to demonstrate microservice orchestration and event-driven choreography through forecast-based replica decisions. The planned demo uses real REST, RabbitMQ, and PostgreSQL with deterministic HTTP simulations of Kubernetes, Prometheus, and a model registry.

## Current status

The six domain services, three external-system stubs, and API Gateway run with PostgreSQL and RabbitMQ in Docker Compose. The workflow computes forecasts, plans replica changes, and applies and verifies them through the simulated Kubernetes API. M8 verified all ten Bash acceptance cases and the live AMQP contracts on Ubuntu. M9 adds the final delivery documentation and separates the earlier runtime evidence from the final source verification.

| Delivery material | Contents |
|---|---|
| [Architecture](ARCHITECTURE.md) | Service ownership, communication, and six Mermaid diagrams |
| [Demonstration guide](DEMO-GUIDE.md) | Startup, scenario walkthrough, and shutdown |
| [Windows handover](HANDOVER.md) | Source transfer, personal laptop setup, and troubleshooting |
| [Testing summary](TESTING-SUMMARY.md) | Verification results and local evidence locations |
| [Academic summary](ACADEMIC-SUMMARY.md) | Prototype approach, observed results, and limitations |

## Docker Compose

Use Docker Engine or Docker Desktop in Linux-container mode with the Docker Compose plugin and BuildKit. The build uses the pinned Maven/Java 21 builder and Temurin runtime. Host Java and Maven are needed only for the optional host build below.

Copy `.env.example` to `.env` and replace all six placeholder passwords with local demonstration values. Keep that file local. `RABBITMQ_USER` and `RABBITMQ_VHOST` default to `prop`. The same environment file must be used when restarting an existing deployment.

```bash
docker compose --parallel 1 -p prop build
docker compose -p prop up --no-build -d --wait --wait-timeout 240
docker compose -p prop ps
```

To enable direct fixture access, use the same project with the demo overlay after the base build.

```bash
docker compose -p prop -f compose.yaml -f compose.demo.yaml up --no-build -d --wait --wait-timeout 240
```

| Endpoint | Host address |
|---|---|
| Gateway | `http://127.0.0.1:18080` |
| Swagger UI | `http://127.0.0.1:18080/swagger-ui/index.html` |
| RabbitMQ Management | `http://127.0.0.1:15672` |
| Kubernetes Stub, demo overlay | `http://127.0.0.1:18081` |
| Prometheus Stub, demo overlay | `http://127.0.0.1:18082` |
| Model Registry Stub, demo overlay | `http://127.0.0.1:18083` |

All published ports bind to loopback. Inside the project bridge network, services resolve one another by Compose service name. The Gateway forwards the public operations and aggregates the six OpenAPI documents. Swagger sends requests to the Gateway origin.

Ten Java health checks call Actuator on the container loopback interface. PostgreSQL checks the live TCP listener, and RabbitMQ checks its running node and listeners. Compose uses these health checks to gate dependencies during startup. Java containers have a 512 MiB memory limit and a 256 MiB JVM heap ceiling. PostgreSQL has a 512 MiB limit and RabbitMQ has a 768 MiB limit.

PostgreSQL initializes `infrastructure_db`, `policy_db`, `planning_db`, and `execution_db` on a fresh volume. Each service owns its database through its own non-superuser login. Flyway runs in the owning service. Initialization scripts run only on an empty PostgreSQL volume. Updating the environment file alone leaves the credentials in existing volumes unchanged. RabbitMQ and PostgreSQL each use a project-scoped named volume.

RabbitMQ uses `prop.events` (topic) and `prop.dlx` (direct). `planning.forecasts` receives `forecast.created`, `execution.plans` receives `plan.created`, and `planning.execution` receives `execution.*`. Each main queue dead-letters to its corresponding `.dlq` and has one consumer with prefetch 1.

### Run the acceptance demonstration

Use a healthy deployment with the demo overlay. Reserve it for one demonstration at a time and wait for active operations to finish before running. Bash requires Bash, curl, jq, and GNU date on Ubuntu. The Windows version uses PowerShell 7 and its built-in HTTP and JSON commands.

```bash
bash scripts/demo.sh all
bash scripts/demo.sh E08 --timeout 60 --http-timeout 8 --poll 1
```

```powershell
pwsh -File scripts/demo.ps1 -Scenario all
pwsh -File scripts/demo.ps1 -Scenario E08 -Timeout 60 -HttpTimeout 8 -Poll 1
```

Both scripts use the approved Gateway and stub loopback ports by default. Override them with `PROP_DEMO_GATEWAY_URL`, `PROP_DEMO_KUBERNETES_URL`, `PROP_DEMO_PROMETHEUS_URL`, and `PROP_DEMO_MODEL_REGISTRY_URL` or the corresponding command options. Bash `--help` lists its options. The PowerShell options are `-Gateway`, `-Kubernetes`, `-Prometheus`, `-ModelRegistry`, and `-EvidenceDir`, in addition to the scenario and timing options above.

The scripts reuse matching registration, discover UUIDs, create or update the workload policy, and replace the specific order-service fixtures after checking for in-flight work. They preserve the database history and broker queues and DLQs. E08 waits for any earlier cooldown to elapse, executes the approved 5/5 → 2/2 prerequisite under the 60-second policy, and uses that same policy for the cooldown assertion.

Console output includes fixtures, policy, forecast and correlation IDs, observed decisions and operation outcomes, final replica counts, and a timed PASS or FAIL for each case. Reports go to a unique directory under `docs/evidence/` with `results.json`, `summary.md`, and `http.jsonl`. On failure, later cases are marked `NOT RUN`. Inspect the Gateway and project-scoped logs, then use the recorded correlation ID to check the plan and operation. A timeout or uncertain forecast POST requires inspection before attempting a new forecast.

For live AMQP evidence on an authorized local demo deployment, `python3 scripts/demo-audit.py --env-file .env all` runs the Bash suite while auditing copies routed to a dedicated short-lived queue. It removes only that audit queue. The local broker login remains in memory. No application queue or DLQ is consumed by this utility.

M8 verification on Ubuntu 24.04 passed E01–E10, validated 28 live AMQP messages, and passed 161 non-Docker tests and 41 Testcontainers cases. All ten executable JARs were verified. PowerShell 7 was unavailable on the verification host. PowerShell syntax and runtime and Windows Docker Desktop remain `NOT_TESTED`. See [the laboratory testing summary](TESTING-SUMMARY.md) for the test boundaries, evidence, and the M7 wire-format finding.

Shut down the project using the same Compose files and environment file used to start it. This command preserves the named volumes.

```bash
docker compose -p prop -f compose.yaml -f compose.demo.yaml down
```

The deployment is an academic prototype. PostgreSQL, RabbitMQ, the inter-service calls, and domain decisions are real. The Kubernetes, Prometheus, and model registry APIs use synthetic data and simulated state. Startup ordering is for local demonstration. The M7 health gate and E01 smoke test passed on Ubuntu 24.04 with Docker Engine 29.3.0 and Compose 5.1.0. Windows Docker Desktop runtime verification is `NOT_TESTED`.

### Optional build-only CA trust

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

## Technology baseline

Java 21 LTS, Maven 3.9.16, Spring Boot 3.5.16, Spring Cloud 2025.0.3, Spring Cloud Gateway Server Web MVC 4.3.5, and Springdoc OpenAPI WebMVC UI 2.10.1. The runtime infrastructure uses PostgreSQL 17.12 and RabbitMQ Management 4.4.1. PostgreSQL JDBC 42.7.15 is the explicit security override. The parent and BOMs manage the other supported versions, including Flyway 11.7.2, Testcontainers 1.21.4, JUnit Jupiter 5.12.2, Mockito 5.17.0, and Surefire and Failsafe 3.5.6.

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

The default build runs `*Test` unit, smoke, and HTTP contract tests and packages one executable Boot JAR per module. These tests require no Docker, database, broker, or external HTTP service. To test just the stubs, run `./mvnw -pl stubs/kubernetes-stub,stubs/prometheus-stub,stubs/model-registry-stub test` on Ubuntu or use `.\mvnw.cmd` in place of `./mvnw` on Windows.

With Docker execution and image pulls authorized, run `./mvnw -Pintegration verify` on Ubuntu or `.\mvnw.cmd -Pintegration verify` on Windows. The integration profile runs the PostgreSQL 17.12 and RabbitMQ Management 4.4.1 `*IT` suites using pinned image digests. The tests use local HTTP doubles for upstream calls. Execution tests cover concurrent reservations, confirmed start and outcome events, readiness, mutation uncertainty, and broker redelivery.

## Run Telemetry and Forecasting locally

Start the Prometheus and Model Registry stubs and Infrastructure Service on the loopback ports shown below. For Telemetry, set `PROP_PROMETHEUS_BASE_URL=http://127.0.0.1:18082`. For Forecasting, set `PROP_INFRASTRUCTURE_BASE_URL=http://127.0.0.1:18084`, `PROP_TELEMETRY_BASE_URL=http://127.0.0.1:18086`, and `PROP_MODEL_REGISTRY_BASE_URL=http://127.0.0.1:18083`. Both services use two-second connect and five-second read timeouts for HTTP dependencies.

Provide an accessible RabbitMQ 4.4.1 broker. Set `PROP_RABBITMQ_HOST` and `PROP_RABBITMQ_PORT` for the broker address, and supply its username, password, and optional virtual host using `SPRING_RABBITMQ_USERNAME`, `SPRING_RABBITMQ_PASSWORD`, and `SPRING_RABBITMQ_VIRTUAL_HOST`. Give the account permission to declare the forecast topology and publish to `prop.events`. Start both services after `clean verify`.

```text
java -jar services/telemetry-service/target/telemetry-service-0.1.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=18086
java -jar services/forecasting-service/target/forecasting-service-0.1.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=18087
```

Register the demo cluster through Infrastructure and get the `order-service` workload UUID. Both services expose `/actuator/health`, `/v3/api-docs`, and `/swagger-ui/index.html`.

| Service | Method and path | Usage |
|---|---|---|
| Telemetry | GET `/api/v1/metrics/{workloadId}/window` | Send `clusterRef=demo-cluster`, `namespace=shop`, and `deploymentName=order-service` as query parameters. Optional `sampleCount` defaults to 5 and accepts 2–60. Returns the workload UUID and validated timestamped samples. |
| Forecasting | POST `/api/v1/forecasts/generate` | Send `{"workloadId":"<registered workload UUID>"}` as JSON. A routed, confirmed forecast returns 202 with `status: "PUBLISHED"`, correlation and forecast IDs, the workload UUID, and predicted RPS. |

Telemetry preserves sample times and values and rejects windows with missing, future, or unordered samples, out-of-range metrics, or a newest sample more than 60 seconds old. Forecasting checks registration and current authorization, reads topology and model settings, and runs ordinary least squares independently on RPS, CPU and network throughput using the sample timestamps. The default model predicts 60 seconds after the newest sample. It clamps negative predictions to zero and CPU to 100% at the upper bound. Forecast validity ends at the earlier of the target time and 60 seconds after generation. The default order-service fixture forecasts 450 RPS.

Forecasting declares `prop.events`, `prop.dlx`, `planning.forecasts`, and `planning.forecasts.dlq` when it connects to RabbitMQ. It publishes persistent JSON to `forecast.created`, with up to three attempts using the same event ID and JSON, 250 ms and 500 ms backoffs, and a three-second confirm timeout per attempt. A timeout or disconnect can leave publication uncertain. The API returns 503 in that case, and a client should avoid an automatic POST retry because each POST creates a separate forecast.

## Run Planning locally

Provision a separate PostgreSQL database named `planning_db` and a role restricted to that database. For the Planning process, set `PROP_DATABASE_URL`, `PROP_DATABASE_USERNAME`, and `PROP_DATABASE_PASSWORD`. Flyway creates the Planning tables at startup and Hibernate validates them. Set `PROP_INFRASTRUCTURE_BASE_URL=http://127.0.0.1:18084` and `PROP_POLICY_BASE_URL=http://127.0.0.1:18085`. Use the RabbitMQ host, port, credentials, and optional virtual host described above. Planning and Forecasting must use the same broker virtual host.

```text
java -jar services/planning-service/target/planning-service-0.1.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=18088
```

| Method and path | Usage |
|---|---|
| GET `/api/v1/plans` | List plans. Optional `correlationId` and `workloadId` UUID filters combine with AND. Use the correlation ID returned by Forecasting to find a decision. An empty list is possible while the event is being processed. |
| GET `/api/v1/plans/{planId}` | Read the plan, forecast, policy and expected-state snapshots, warnings, timestamps and publication state. |

Planning verifies forecast freshness, current workload identity and authorization, topology membership, and an enabled policy. It divides predicted RPS by the policy capacity per replica, rounds up, and clamps to the replica bounds. A requirement above the ceiling produces `CAPACITY_LIMIT_REACHED` even when no action is needed. Planning defers if desired and ready replicas differ, if the target is already met, or while cooldown from the latest successful execution is active.

Each forecast ID has one saved decision. `REJECTED` and `NO_ACTION` require no publication. A `PLANNED` action expires at the earlier of 30 seconds after planning and the forecast validity limit. Only definitely unpublished plans can become `EXPIRED` locally. A matching execution start sets `EXECUTING`; a matching outcome can set `COMPLETED` or `FAILED` with or without a prior start. Terminal results are immutable.

Planning consumes `forecast.created` from `planning.forecasts` and `execution.*` from `planning.execution` with one consumer and prefetch 1 per queue. It publishes persistent `ResourcePlanCreated` JSON to `prop.events` on `plan.created`. The Execution service declares the durable destination for actionable plans. Start both services against the same RabbitMQ virtual host before triggering an actionable forecast.

On retry, Planning checks the persisted decision first, records publication intent, and sends the same immutable event at most once per processing attempt. Each delivery cycle permits three attempts with 250 ms and 500 ms backoffs and a three-second confirm timeout per send. An uncertain event can be replayed after expiry. Invalid events, conflicts, and exhausted required publication go to the source queue's DLQ. A process crash between persistence, publication and confirmation can leave an unresolved plan. DLQ replay and crash reconciliation require explicit intervention.

## Run Execution locally

Provision `execution_db` and a role restricted to that database. Set `PROP_DATABASE_URL`, `PROP_DATABASE_USERNAME`, and `PROP_DATABASE_PASSWORD` for the Execution process. Use the same RabbitMQ virtual host as Planning. Set `PROP_INFRASTRUCTURE_BASE_URL=http://127.0.0.1:18084`, `PROP_POLICY_BASE_URL=http://127.0.0.1:18085`, and `PROP_KUBERNETES_BASE_URL=http://127.0.0.1:18081` for the loopback ports in this README.

```text
java -jar services/execution-service/target/execution-service-0.1.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=18089
```

| Method and path | Usage |
|---|---|
| GET `/api/v1/operations` | List operations. Optional `planId` and `workloadId` UUID filters combine with AND. |
| GET `/api/v1/operations/{operationId}` | Read an operation's workload, target, status, reason, last observed replica state, and timestamps. |

Execution reuses an existing operation before evaluating a new plan. PostgreSQL enforces one operation per plan and one `ACTIVE` operation per workload. A competing plan records its own `FAILED / CONFLICT` result. Execution rechecks expiry, registration, authorization, the current policy and target formula, live Kubernetes Stub state, and cooldown. A policy version change alone is allowed when the policy ID and settings match.

Execution consumes `plan.created` from `execution.plans` with prefetch 1, and routes rejected or exhausted deliveries to `execution.plans.dlq` through `prop.dlx`. It publishes `execution.started`, `execution.completed`, and `execution.failed` to `prop.events`. Planning receives those events through its `execution.*` binding. Execution attempts the start event once. A confirmed, routed start and a final expiry check are required before setting the absolute replica target.

Execution polls the Kubernetes Stub every second by default and requires desired and ready counts to match the target within 15 seconds. The readiness budget includes HTTP calls. Configure these timings with `PROP_READINESS_POLL_INTERVAL` and `PROP_READINESS_TIMEOUT`. The operation becomes `COMPLETED` or `FAILED` and releases its reservation before terminal publication. Terminal retries reuse the saved event ID and payload without another mutation.

A lost scaling response can leave the Kubernetes Stub changed while the operation reports `SCALING_RESULT_UNKNOWN`. Execution preserves the last observed counts and requires manual investigation for an uncertain change. A crash can leave an active reservation or a terminal event awaiting confirmation. There is no automatic crash reconciliation or rollback.

## Run Infrastructure and Policy locally

Provision separate PostgreSQL databases named `infrastructure_db` and `policy_db`, with a role for each service restricted to its own database. For each Java process set `PROP_DATABASE_URL` to that service's JDBC URL, `PROP_DATABASE_USERNAME` to its database role, and `PROP_DATABASE_PASSWORD` to the credential supplied outside the repository. Flyway applies each service's migration at startup, and Hibernate validates the schema. Neither service provisions the database or role.

Start the Kubernetes stub as shown below. For the Infrastructure process set `PROP_KUBERNETES_BASE_URL=http://127.0.0.1:18081`. For the Policy process set `PROP_INFRASTRUCTURE_BASE_URL=http://127.0.0.1:18084`. Each dependency uses a two-second connect timeout and a five-second read timeout. Set environment variables separately for each process. Then start the services on different loopback ports.

```text
java -jar services/infrastructure-service/target/infrastructure-service-0.1.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=18084
java -jar services/policy-service/target/policy-service-0.1.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=18085
```

Both services expose Actuator health, OpenAPI at `/v3/api-docs`, and Swagger UI at `/swagger-ui/index.html`. Call the services directly for this milestone.

| Service | Method and path | Usage |
|---|---|---|
| Infrastructure | POST `/api/v1/clusters` | Register with `{"clusterRef":"demo-cluster","name":"Demo cluster"}`. Returns 201 after successful discovery. |
| Infrastructure | GET `/api/v1/clusters` | List registered clusters. |
| Infrastructure | GET `/api/v1/workloads` | List workloads with live counts. Optional `clusterId` and `applicationId` UUID filters combine with AND. |
| Infrastructure | GET `/api/v1/workloads/{id}` | Read a registered workload and live desired and ready counts. |
| Infrastructure | GET `/api/v1/applications/{id}/topology` | Read application identities and saved dependency edges. |
| Policy | POST `/api/v1/policies` | Create with `workloadId` from Infrastructure and the settings object below. Returns 201. |
| Policy | GET `/api/v1/policies/{workloadId}` | Read the policy and its version. |
| Policy | PUT `/api/v1/policies/{workloadId}` | Replace settings using only the settings object. The policy ID stays stable and the version increments. |
| Policy | DELETE `/api/v1/policies/{workloadId}` | Delete the policy, returning 204. Recreating it assigns a new policy ID. |

```json
{"workloadId":"<UUID from workload.identity.workloadId>","settings":{"minReplicas":1,"maxReplicas":10,"maxRpsPerReplica":100,"cooldownSeconds":60,"enabled":true}}
```

Registration stores cluster, application, workload, and topology data in one transaction after access and discovery checks. Workload reads depend on current Kubernetes stub state. Policy creation verifies the workload through Infrastructure and stores the workload UUID locally. Duplicate cluster registrations or policies return `409 ALREADY_EXISTS`. Invalid policy settings return `422 INVALID_POLICY`. Disabled policies can be stored, read, and updated. M3 has no scaling workflow that acts on them.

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

Prometheus seeds each demo workload with RPS 200, 250, 300, 350, and 400, CPU 30%, 40%, 50%, 60%, and 70%, and network throughput from 10,000 to 18,000 bytes/s in steps of 2,000. The newest default sample uses the current UTC time and earlier samples are 60 seconds apart. Fixture requests include `clusterRef`, `namespace`, `deploymentName`, the arrays `rps`, `cpuPercent`, and `networkBytesPerSecond`, and the integers `sampleAgeSeconds` and `spacingSeconds`. A sample age of 61 seconds makes Telemetry return `422 INVALID_METRICS`. Query counts must be from 2 to 60 and fit the stored fixture.

Invalid requests, denied access, and unknown resources use `application/problem+json` with codes `INVALID_REQUEST`, `ACCESS_DENIED`, and `NOT_FOUND`, respectively. Kubernetes and Prometheus fixture changes are in memory and reset at restart.

## Prototype limitations

The forecast is a deterministic demonstration using synthetic metrics and topology as context. Execution changes simulated replica state through the Kubernetes Stub. The M8 full-system acceptance results apply to Ubuntu. Windows Docker Desktop and PowerShell verification remain open. Production availability, trained model accuracy, exactly-once messaging, and automatic crash reconciliation are outside scope. Spring Boot 3.5.x and Spring Cloud 2025.0.x have reached end of open-source support. The selected public releases retain known support and security limitations accepted for this local academic prototype.
