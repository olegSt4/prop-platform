# PROP

Proactive Resource Orchestration Platform is an academic proof of concept for Laboratory Work 3. It is designed to demonstrate microservice orchestration and event-driven choreography through forecast-based replica decisions. The planned demo uses real REST, RabbitMQ, and PostgreSQL with deterministic HTTP simulations of Kubernetes, Prometheus, and a model registry.

## Current status

M1 provides the Maven reactor, ten Spring Boot entry points, Actuator health support, and application-context smoke tests. Each application is configured for port 8080 inside its own runtime. The smoke tests run without PostgreSQL, RabbitMQ, Docker, or HTTP dependencies. Domain workflows, gateway routes, external stub behavior, and container deployment are later milestones.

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

The default build runs `*Test` unit and smoke tests and packages one executable Boot JAR per module. The opt-in `integration` profile is reserved for `*IT` tests requiring integration infrastructure.

## Prototype limitations

The planned forecast is a deterministic demonstration, and scaling changes simulated replica state. Production availability, trained model accuracy, exactly-once messaging, and automatic crash reconciliation are outside scope. Spring Boot 3.5.x and Spring Cloud 2025.0.x have reached end of open-source support. The selected public releases retain known support and security limitations accepted for this local academic prototype.
