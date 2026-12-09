# PROP architecture

PROP is a local academic prototype for Laboratory Work 3. It demonstrates synchronous orchestration and event-driven choreography for forecast-driven replica changes. The workflow, decision logic, persistence, and messaging run in the application. The deployment exercises a Kubernetes simulation and synthetic telemetry with a deterministic demonstration model.

## Services and interfaces

The API Gateway uses Spring Cloud Gateway Server Web MVC. It forwards 15 explicitly declared public operations under `/api/v1` and provides Swagger UI with six service OpenAPI documents. Those documents use a relative server URL so requests go through the Gateway. Fixture and internal stub routes stay on the stub endpoints.

| Domain service | Responsibility | Public operations relative to `/api/v1` | PostgreSQL ownership |
|---|---|---|---|
| Infrastructure | Registers clusters, discovers workloads and topology, and reads live simulated replica state | GET and POST `/clusters`; GET `/workloads`, `/workloads/{id}`, and `/applications/{id}/topology` | `infrastructure_db` |
| Telemetry | Retrieves and validates a metric window | GET `/metrics/{workloadId}/window` | None |
| Forecasting | Accepts a manual forecast request, gathers inputs, computes a forecast, and publishes it | POST `/forecasts/generate` | None |
| Policy | Validates and stores per-workload scaling limits, capacity, cooldown, and enabled state | POST `/policies`; GET, PUT and DELETE `/policies/{workloadId}` | `policy_db` |
| Planning | Consumes forecasts, persists decisions, and updates plan status from Execution events | GET `/plans` and `/plans/{id}` | `planning_db` |
| Execution | Reserves work, revalidates plans, changes the simulated replica target, and verifies readiness | GET `/operations` and `/operations/{id}` | `execution_db` |

Each database owner has a separate non-superuser login. Flyway migrations run in the owning service. The PostgreSQL container hosts the four databases, and services access data from other domains over REST or AMQP. The Kubernetes Stub simulates access, topology, deployment state, and readiness. The Prometheus Stub supplies synthetic metrics. The Model Registry Stub supplies model metadata and regression parameters.

### A. System components

Solid arrows represent synchronous HTTP or database connections. Dotted arrows represent AMQP.

```mermaid
flowchart LR
    U[Operator or demo scripts] --> G[API Gateway]
    G --> I[Infrastructure]
    G --> T[Telemetry]
    G --> F[Forecasting]
    G --> P[Policy]
    G --> L[Planning]
    G --> E[Execution]
    F --> I
    F --> T
    P --> I
    L --> I
    L --> P
    E --> I
    E --> P
    I --> K[Kubernetes Stub]
    E --> K
    T --> M[Prometheus Stub]
    F --> R[Model Registry Stub]
    I --> ID[(infrastructure_db)]
    P --> PD[(policy_db)]
    L --> LD[(planning_db)]
    E --> ED[(execution_db)]
    F -. ForecastCreated .-> Q[RabbitMQ]
    Q -. ForecastCreated and execution events .-> L
    L -. ResourcePlanCreated .-> Q
    Q -. ResourcePlanCreated .-> E
    E -. execution events .-> Q
```

### B. Docker Compose deployment

The `prop` project creates a scoped bridge network. Service names resolve via Docker DNS, and the ten Java applications listen on port 8080 in their containers. The datastore and broker persist in project-scoped named volumes. The PostgreSQL initialization script runs on a fresh volume. The base deployment publishes only the Gateway and RabbitMQ Management locally. The overlay adds direct loopback access for fixture setup.

```mermaid
flowchart TB
    H[Local operator]
    subgraph NET[prop Compose bridge]
        G[Gateway]
        I[Infrastructure]
        T[Telemetry]
        F[Forecasting]
        P[Policy]
        L[Planning]
        E[Execution]
        K[Kubernetes Stub]
        M[Prometheus Stub]
        R[Model Registry Stub]
        D[PostgreSQL]
        Q[RabbitMQ Management]
    end
    H -->|127.0.0.1 port 18080| G
    H -->|127.0.0.1 port 15672| Q
    H -. demo port 18081 .-> K
    H -. demo port 18082 .-> M
    H -. demo port 18083 .-> R
    D --> PV[(postgres-data)]
    Q --> RV[(rabbitmq-data)]
```

### C. Cluster onboarding

```mermaid
sequenceDiagram
    actor U as Operator
    participant G as API Gateway
    participant I as Infrastructure
    participant K as Kubernetes Stub
    participant D as infrastructure_db
    U->>G: POST /api/v1/clusters
    G->>I: Forward registration
    I->>K: Check cluster access
    alt Access and discovery succeed
        I->>K: Read deployments and topology
        I->>D: Persist cluster, applications, workloads and edges
        I-->>G: 201 with cluster identity
    else Validation or dependency failure
        I-->>G: ProblemDetail
    end
    G-->>U: Forward status and response
    U->>G: GET /api/v1/workloads
    G->>I: Query registered identities
    I->>K: Read current deployment counts
    I-->>G: Workload identities and live counts
    G-->>U: 200 with workload list
```

A duplicate cluster reference returns 409. The demo scripts then discover and verify the existing registration. Topology records represent calls between the simulated application's workloads.

## AMQP topology and reliability

The durable topic exchange `prop.events` routes persistent schema-version-1 JSON envelopes. Envelopes carry event and correlation IDs, event type, occurrence time, and payload. Payloads use explicit JSON fields with identities appropriate to the event.

| Publisher | Event | Routing key | Queue and consumer |
|---|---|---|---|
| Forecasting | `ForecastCreated` | `forecast.created` | `planning.forecasts`, Planning |
| Planning | `ResourcePlanCreated` | `plan.created` | `execution.plans`, Execution |
| Execution | `ExecutionStarted` | `execution.started` | `planning.execution`, Planning |
| Execution | `ExecutionCompleted` | `execution.completed` | `planning.execution`, Planning |
| Execution | `ExecutionFailed` | `execution.failed` | `planning.execution`, Planning |

The execution outcome queue binds to `execution.*`. The durable direct exchange `prop.dlx` routes each main queue's dead letters by main queue name to its matching `.dlq`. Each main queue has one consumer with prefetch 1. Publisher success requires a positive confirm and a routed send. Confirmation times out after three seconds. Consumer processing permits up to three attempts per delivery cycle, with 250 ms and 500 ms backoffs and up to one attempt per required publication in each processing attempt. Forecasting supports up to three publication sends per REST request.

Planning deduplicates by forecast ID, persists decisions and event identity, and can replay an uncertain publication with the original envelope after expiry. Execution enforces one operation per plan and a single active reservation per workload. It persists progress before initiating a side effect and retains terminal event identity for replay. Acknowledgement follows confirmed required publication or a valid no-publication disposition. Malformed messages, immutable conflicts, and exhausted required attempts go to the applicable DLQ.

A crash can leave unresolved plans or active reservations. A lost response can leave the simulated replica target changed while the operation reports uncertainty. Execution avoids repeating an ambiguous mutation. The prototype provides no automatic rollback, outbox, exactly-once guarantee, or crash reconciliation. DLQ replay requires operator review.

### D. Manual forecast and proactive scaling

```mermaid
sequenceDiagram
    actor U as Operator
    participant G as API Gateway
    participant F as Forecasting
    participant I as Infrastructure
    participant R as Model Registry Stub
    participant T as Telemetry
    participant M as Prometheus Stub
    participant Q as RabbitMQ
    participant L as Planning
    participant P as Policy
    participant E as Execution
    participant K as Kubernetes Stub
    U->>G: POST /api/v1/forecasts/generate
    G->>F: Generate for workload ID
    F->>I: Read authorized workload and topology
    F->>R: Read active model metadata
    F->>T: Read metric window
    T->>M: Fetch synthetic samples
    T-->>F: Validated samples
    F->>F: Compute forecast and validity
    F->>Q: Publish ForecastCreated
    Q-->>F: Routed confirm
    F-->>G: 202 PUBLISHED and correlation ID
    G-->>U: 202 PUBLISHED
    Q-->>L: Deliver ForecastCreated
    L->>I: Read identity, topology and live counts
    L->>P: Read scaling policy
    L->>L: Persist decision and snapshots
    opt Actionable plan with publication permitted
        L->>Q: Publish ResourcePlanCreated
        Q-->>E: Deliver ResourcePlanCreated
        E->>E: Find existing operation or reserve eligible workload
        E->>I: Revalidate registration and authorization
        E->>P: Revalidate policy and target
        E->>K: Read live replica state
        alt Revalidation and expiry checks pass
            E->>Q: Publish ExecutionStarted once
            Q-->>E: Routed confirm or publication failure
            Q-->>L: Deliver start if routed
            alt Routed start confirmed and plan still valid
                E->>K: PUT absolute desired replica target
                loop Within readiness deadline
                    E->>K: GET desired and ready replicas
                end
            else Start unconfirmed or plan expired
                E->>E: Record failure before mutation
            end
        else Pre-start rejection
            E->>E: Record failure before mutation
        end
        E->>E: Persist terminal result and release reservation
        E->>Q: Publish ExecutionCompleted or ExecutionFailed
        Q-->>L: Deliver outcome
        L->>L: Update matching plan
    end
    U->>G: Poll plans by correlation ID and operations by plan ID
```

The diagram follows a new request with valid telemetry. HTTP 202 follows broker confirmation and can arrive before any plan exists. The default model fits ordinary least squares to actual sample times independently for RPS, CPU, and network throughput. It uses five aligned samples and a 60-second horizon. Forecasts are bounded by generation time plus 60 seconds and by target time. Synthetic fixtures exercise the computation and contract. They supply no evidence about trained AI models or production accuracy.

Planning uses `ceil(predicted RPS / capacity per replica)`, clamped to the policy bounds. Above-capacity predictions retain the `CAPACITY_LIMIT_REACHED` warning. Planning records `REJECTED / POLICY_DISABLED` when the policy is disabled. Invalid inputs can also lead to a rejected plan. Existing readiness gaps, an already met target, and cooldown can result in no action. Actionable plans expire at the earlier of 30 seconds after creation and forecast validity.

Execution checks identity, expiry, conflicts, workload authorization, current policy, target, observed replica counts, and the latest successful completion for cooldown. A policy version change alone can pass when its identity and settings match. Execution requires the confirmed start and a fresh expiry check before the absolute replica update. The default readiness interval is one second, with a 15-second budget including HTTP reads. Both desired and ready counts must match the target. Readiness timeout preserves the last observed state.

### E. Resource Plan state transitions

```mermaid
stateDiagram-v2
    [*] --> REJECTED: Invalid or ineligible request
    [*] --> NO_ACTION: No scaling action needed or permitted
    [*] --> PLANNED: Valid actionable decision
    PLANNED --> EXPIRED: Expired and definitely not published
    PLANNED --> EXECUTING: Matching ExecutionStarted
    PLANNED --> COMPLETED: Matching terminal success arrives first
    PLANNED --> FAILED: Matching terminal failure arrives first
    EXECUTING --> COMPLETED: Matching terminal success
    EXECUTING --> FAILED: Matching terminal failure
```

Publication state is separate from plan status. A late start leaves a matching terminal plan terminal.

### F. Scaling Operation state transitions

```mermaid
stateDiagram-v2
    [*] --> ACTIVE: Reserve workload for new plan
    [*] --> FAILED: New plan expired or conflicts with the active reservation
    ACTIVE --> COMPLETED: Desired and ready counts reach target
    ACTIVE --> FAILED: Revalidation, start publication, expiry, mutation or readiness failure
```

A terminal transition releases the active reservation. Redeliveries reuse the same operation. Terminal replay affects publication status and leaves the outcome intact.
