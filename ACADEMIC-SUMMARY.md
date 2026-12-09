# PROP academic delivery summary

PROP implements a six-service prototype with a Gateway, PostgreSQL persistence, and RabbitMQ event delivery. Its synchronous REST paths gather workload, model, metric, and policy data. Its asynchronous paths carry forecasts, actionable plans, and execution outcomes. Three deterministic HTTP stubs represent Kubernetes, Prometheus, and a model registry.

The prototype applies ordinary least squares to synthetic samples and converts predicted load into a bounded replica target. Planning handles eligibility, policy, readiness, and cooldown. Execution enforces an active reservation per workload, revalidates the plan, updates the simulated target, and verifies both desired and ready counts. Database constraints and stable event identities help prevent repeated business side effects.

## Verification approach and results

Unit tests exercise forecasting formulas and lifecycle decisions. HTTP contract tests check API behavior and routing. Earlier Testcontainers tests exercised persistence and messaging with pinned PostgreSQL and RabbitMQ images. The Ubuntu acceptance suite used the assembled deployment and correlated REST records with live RabbitMQ events.

The Ubuntu run demonstrated both scale-up and scale-down, readiness failure, policy rejection, and cooldown. The initial integration smoke test caught a wire-format defect in the policy payload. The subsequent acceptance run verified the corrected payload against live broker messages. [TESTING-SUMMARY.md](TESTING-SUMMARY.md) records the individual scenarios, test counts, commits, and evidence.

The results support orchestration, event choreography, and simulated scaling for the tested fixtures. Windows Docker Desktop and PowerShell remain `NOT_TESTED`. Crash reconciliation, automatic rollback, production security and availability, real Kubernetes behavior, and trained-model accuracy lie outside the demonstrated scope. The synthetic fixtures evaluate the workflow and provide no evidence of forecast accuracy on real workloads.
