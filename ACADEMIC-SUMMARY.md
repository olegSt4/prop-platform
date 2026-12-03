# PROP academic delivery summary

PROP implements a six-service prototype with a Gateway, PostgreSQL persistence, and RabbitMQ event delivery. Its synchronous REST paths gather workload, model, metric, and policy data. Its asynchronous paths carry forecasts, actionable plans, and execution outcomes. Three deterministic HTTP stubs represent Kubernetes, Prometheus, and a model registry.

The prototype applies ordinary least squares to synthetic samples and converts predicted load into a bounded replica target. Planning handles eligibility, policy, readiness, and cooldown. Execution enforces an active reservation per workload, revalidates the plan, updates the simulated target, and verifies both desired and ready counts. Database constraints and stable event identities help prevent repeated business side effects.

## Verification approach and results

Unit tests exercised formulas and lifecycle decisions. HTTP contract tests checked API behavior and routing. The accepted M8 integration reactor added tests against isolated pinned PostgreSQL and RabbitMQ containers. Full-system acceptance drove the Gateway and fixtures against the assembled deployment and correlated REST records with live RabbitMQ events.

| Case | M8 observation |
|---|---|
| E01 | 450 RPS scaled 2/2 → 5/5 and completed. |
| E02 | 150 RPS scaled 5/5 → 2/2 and completed. |
| E03 | At 180 RPS the target was already met and counts stayed 2/2. |
| E04 | At 1,500 RPS the policy capped the target at 10 and emitted the capacity warning. Counts reached 10/10. |
| E05 | At zero RPS the minimum target was one and counts reached 1/1. |
| E06 | Desired reached five while ready stayed two. Execution kept that observation and failed with `READINESS_TIMEOUT`. |
| E07 | Planning rejected a disabled policy. Counts stayed 2/2. |
| E08 | A prerequisite scale-down completed and the next plan deferred under the same 60-second policy. Counts stayed 2/2. |
| E09 | Stale metrics returned HTTP 422 `INVALID_METRICS`, with no correlated broker event, plan, or operation. |
| E10 | Planning deferred for an unready workload. Counts stayed 2/1. |

M8 passed 161 default Maven tests and 41 Testcontainers cases, with zero failures, errors, or skips. All ten acceptance scenarios and 28 audited live messages passed on Ubuntu. The first M7 smoke test exposed an extra internal `policy.valid` JSON field. The consumer rejected the event. M7 corrected serialization and passed a fresh E01. M8 retained the regression and observed the corrected contract on the broker.

The evidence supports correct orchestration, event choreography, and simulated scaling for the tested fixtures on the tested deployment. Windows and PowerShell remain unverified. Crash reconciliation, automatic rollback, production security and availability, real Kubernetes behavior, and trained-model accuracy lie outside the demonstrated scope. These laboratory results do not validate future dissertation AI models.
