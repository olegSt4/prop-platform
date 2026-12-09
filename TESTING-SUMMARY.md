# PROP laboratory testing summary

PROP demonstrates real PostgreSQL persistence, RabbitMQ event delivery, HTTP orchestration, and forecasting and planning rules. The Kubernetes, Prometheus, and model registry endpoints provide deterministic simulations.

## Latest verification after Java package reorganization

`./mvnw clean verify` passed on commit `fd1d60c` in approximately 1 min 5 s. All 161 default tests passed with zero failures, errors, or skips. All ten executable Spring Boot JARs were verified. The run included the Kubernetes HTTP 403 regression check and the Planning wire-format regression test.

The final `./mvnw -Pintegration verify` also passed on `fd1d60c` in 2 min 3 s. Surefire ran 161 non-Docker tests and Failsafe ran 41 integration tests with Testcontainers via the local Docker Unix socket. All 202 tests passed with zero failures, errors, or skips, and all ten executable Spring Boot JARs were verified. The E01–E10 results below are from the earlier Ubuntu acceptance run. That suite and the full Compose deployment were outside the scope of this verification.

## Earlier acceptance verification

| Layer | Boundary | Recorded result |
|---|---|---|
| Unit | Decision, forecasting, lifecycle, retry, and formula behavior with controlled inputs | Passed in the default Maven reactor. |
| HTTP contract | Spring MVC and controlled upstream HTTP verify routing, status, request and response bodies, and ProblemDetail | Passed in the default Maven reactor, including the Gateway route tests. |
| Testcontainers | Isolated pinned PostgreSQL and RabbitMQ containers verify persistence, messaging, replay, and concurrency | 41 integration cases passed. |
| Full-system acceptance | The existing 12-container Compose deployment, public Gateway, demo fixtures, and live broker messages | All ten Bash scenarios passed and 28 live AMQP messages passed the wire audit. |

The acceptance test revision `3d952fc` recorded 161 tests in 1 min 8 s with `./mvnw clean verify`. The run of `./mvnw -Pintegration verify` recorded those 161 tests and 41 integration cases in 2 min 14 s. Both builds reported zero failures, errors, and skips. All ten executable Spring Boot JARs were verified. The integration run used the Unix Docker socket and cached ADR-017 image digests. The builds used Maven 3.9.16, Java 21.0.5, and the invocation-local Maven Central mirror and trust store with TLS validation enabled.

## Compose acceptance

The full suite ran from the Compose integration runtime at commit `958155d` on Ubuntu 24.04.4, Docker Engine 29.3.0, and Compose 5.1.0. It reused the existing registration and policy and retained both named volumes. All 12 project containers were healthy after execution. The final workload count was `2/1`, the E10 fixture.

| Case | Observed | Desired/ready before → after | Time |
|---|---|---|---:|
| E01 | 450 RPS, scale up to 5, completed | 2/2 → 5/5 | 4.709 s |
| E02 | 150 RPS, scale down to 2, completed | 5/5 → 2/2 | 4.796 s |
| E03 | 180 RPS, `NO_ACTION / TARGET_ALREADY_MET`, no operation | 2/2 → 2/2 | 1.645 s |
| E04 | 1,500 RPS, target 10, completed with `CAPACITY_LIMIT_REACHED` | 2/2 → 10/10 | 4.742 s |
| E05 | 0 RPS, target 1, completed | 2/2 → 1/1 | 4.762 s |
| E06 | `FAILED / READINESS_TIMEOUT`, operation retained observed state 5/2 | 2/2 → 5/2 | 16.252 s |
| E07 | `REJECTED / POLICY_DISABLED`, no operation | 2/2 → 2/2 | 1.534 s |
| E08 | Completed a 150 RPS scale-down under the 60-second policy, then observed `NO_ACTION / COOLDOWN_ACTIVE` | 2/2 → 2/2 | 45.683 s |
| E09 | HTTP 422 `INVALID_METRICS`, no event, plan, or operation for the request | 2/2 → 2/2 | 2.484 s |
| E10 | `NO_ACTION / WORKLOAD_NOT_READY`, no operation | 2/1 → 2/1 | 1.496 s |

The E08 duration includes waiting for the earlier cooldown and running the prerequisite. The E08 forecast was generated 0.308 seconds after the prerequisite completed. The policy stayed unchanged between the two forecasts. E09's correlation ID was present in the HTTP problem response and absent from the audited messages.

## Integration finding and evidence

The first Compose integration smoke test for E01 exposed a JavaBean-derived `policy.valid` field. Execution rejected the payload and RabbitMQ sent it to the DLQ. The fix excluded the internal property from serialization and added a regression test. A fresh smoke test passed, and the later acceptance audit confirmed the exact policy field set against actual broker messages. The audit also matched forecast, plan, and operation identities to REST responses, checked event schemas and persistent routing metadata, and found no Java type headers. The original plan and DLQ message were preserved throughout the acceptance run.

Generated evidence is stored locally in `docs/evidence/`. The full audited run is under `m8-audit-1gofgacg/`, including its timestamped Bash report, request and response trace, full ID table, captured messages, independent schema recheck, and environment notes. Both Compose smoke-test attempts are archived under `m7-preserved-PCZunx/`. The audit used its own expiring queue and removed it after the run. The original application queues and DLQs were preserved.

The Ubuntu acceptance suite passed. PowerShell 7 was unavailable, so PowerShell parser and execution checks and Windows Docker Desktop verification are `NOT_TESTED`. The scripts assume one operator is using the demo fixtures during a run. The verification covers an academic prototype and simulated replica changes.

## Earlier delivery verification

`./mvnw clean verify` passed from a clean export of accepted tracked source `3d952fc` in 1 min 6 s. The build used Maven 3.9.16, Java 21.0.5, the local artifact cache, and invocation-local public Maven Central settings with TLS validation. All 161 tests passed with zero failures, errors, or skips. All ten executable JARs, Bash syntax, and both Compose configurations were verified. The Testcontainers profile and the full acceptance suite had already passed in the acceptance runs above.

The read-only delivery snapshot showed 12 healthy containers, no active operations, and the prior E10 fixture at desired/ready `2/1`. Both project volumes and the original failed-plan record and DLQ message remain. The deployment was left running. At the time of the snapshot, the containers used about 2.39 GiB of memory in total. PowerShell and Windows remain `NOT_TESTED`.

The local delivery bundle is `docs/evidence/m9-delivery-20261203T001844Z-F90Ffz/` and the sibling ZIP is available for separate transfer. The originals remain in the smoke-test and acceptance directories. The bundle groups the original scenario evidence, sanitized regression and runtime results, final review, and lab summaries.
