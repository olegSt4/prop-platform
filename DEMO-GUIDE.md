# PROP laboratory demonstration

The recorded E01–E10 suite passed on Ubuntu Docker Engine before the Java package reorganization. See [TESTING-SUMMARY.md](TESTING-SUMMARY.md#compose-acceptance) for the results. Windows Docker Desktop and PowerShell syntax and execution remain **NOT_TESTED**.

## 1. Prepare a fresh checkout

1. Clone the approved source repository and enter the checkout. The [handover guide](HANDOVER.md) lists the files supplied separately.
2. Start Docker Engine on Ubuntu or Docker Desktop in Linux-container mode on Windows. Use the Docker Compose plugin and BuildKit. The pinned containers provide Java and Maven. Bash needs curl, jq, and GNU date. Windows uses PowerShell 7 with its built-in HTTP and JSON commands.
3. Check that ports 18080–18083 and 15672 are available. Use a dedicated local demonstration session so that another operator does not change the fixtures concurrently.
4. Create a local environment file and replace the six example passwords with fresh demonstration values.

| Ubuntu Bash | Windows PowerShell · NOT_TESTED |
|---|---|
| `cp .env.example .env` | `Copy-Item .env.example .env` |

Build the images and bring up the base deployment. These Compose commands apply to both terminals.

```text
docker compose --parallel 1 -p prop build
docker compose -p prop up --no-build -d --wait --wait-timeout 240
docker compose -p prop ps
```

Check for twelve healthy containers. Enable the demo overlay for direct fixture access without creating a second project.

```text
docker compose -p prop -f compose.yaml -f compose.demo.yaml up --no-build -d --wait --wait-timeout 240
docker compose -p prop -f compose.yaml -f compose.demo.yaml ps
```

Open [Swagger UI](http://127.0.0.1:18080/swagger-ui/index.html) and select a domain service. Open [RabbitMQ Management](http://127.0.0.1:15672/) and use the demonstration login from your local environment file. Select the configured virtual host, `prop` by default, to inspect the exchanges, three main queues and their DLQs. Fetch Gateway health at [Actuator health](http://127.0.0.1:18080/actuator/health).

## 2. Demonstrate the four key outcomes

Choose the cases below one at a time, or run the entire E01–E10 suite.

| Demonstration | Ubuntu Bash | Windows PowerShell · NOT_TESTED | Expected observation |
|---|---|---|---|
| Successful scale-up | `bash scripts/demo.sh E01` | `pwsh -File scripts/demo.ps1 -Scenario E01` | 450 RPS, target 5, plan and operation completed, `2/2 → 5/5` |
| Readiness failure | `bash scripts/demo.sh E06` | `pwsh -File scripts/demo.ps1 -Scenario E06` | `READINESS_TIMEOUT`, terminal failure and observed `5/2` |
| Policy rejection | `bash scripts/demo.sh E07` | `pwsh -File scripts/demo.ps1 -Scenario E07` | `POLICY_DISABLED`, with no operation and unchanged `2/2` |
| Cooldown | `bash scripts/demo.sh E08` | `pwsh -File scripts/demo.ps1 -Scenario E08` | Successful prerequisite scale-down, then `COOLDOWN_ACTIVE` with `2/2` unchanged |
| Full suite | `bash scripts/demo.sh all` | `pwsh -File scripts/demo.ps1 -Scenario all` | Ten scenario results with a per-case duration and overall result |

The scripts discover UUIDs, reuse matching registration and policy history, and replace the demonstration workload fixtures after checking for in-flight work. E08 can wait for a previous cooldown to elapse. It then uses one unchanged 60-second policy for the scale-down prerequisite and the cooldown assertion.

Capture the forecast ID and correlation ID printed after the manual trigger. The forecast response is `202 PUBLISHED` when publication is confirmed. Find the associated plan with `GET /api/v1/plans?correlationId=<id>` and the operation with `GET /api/v1/operations?planId=<id>` in Swagger UI. Compare the target with live counts from `GET /api/v1/workloads/{id}`. A diagnostic metric window is available under `GET /api/v1/metrics/{workloadId}/window`. The scripts record the observed state and expected-versus-actual checks in a new `docs/evidence/` run directory excluded from Git.

Point out the separate synchronous and asynchronous paths. REST retrieves inputs and state, RabbitMQ delivers events, and PostgreSQL preserves service-owned decisions and results. The Kubernetes, Prometheus, and Model Registry APIs simulate external systems. Swagger UI is the API explorer for this prototype.

## 3. Stop this project

Use the same environment file and Compose files used to start the deployment. For the demo deployment:

```text
docker compose -p prop -f compose.yaml -f compose.demo.yaml down
```

For the base deployment use `docker compose -p prop down`. These commands preserve the named volumes. On failure leave the records available, inspect the project logs and correlated IDs, and wait until operations are terminal before preparing another fixture.
