package org.prop.execution.domain;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;

import static org.prop.execution.domain.ExecutionTypes.*;

public final class Revalidation {

    private Revalidation() {
    }

    public static Reason workload(ResourcePlan plan, Workload current) {
        if (!plan.workload().equals(current.identity())) {
            return Reason.WORKLOAD_NOT_REGISTERED;
        }
        return current.authorized() ? null : Reason.ACCESS_DENIED;
    }

    public static Reason policy(ResourcePlan plan, Policy current) {
        if (!plan.workload().workloadId().equals(current.workloadId()) || !current.settings().valid()
                || !plan.policy().settings().valid()) {
            return Reason.INVALID_POLICY;
        }
        if (!current.settings().enabled()) {
            return Reason.POLICY_DISABLED;
        }
        if (!current.policyId().equals(plan.policy().policyId()) || !current.settings().equals(plan.policy().settings())) {
            return Reason.POLICY_CHANGED;
        }
        return validTarget(plan, current.settings()) ? null : Reason.INVALID_FORECAST;
    }

    public static Reason state(ResourcePlan plan, ReplicaState actual, Policy policy, Instant lastSuccess, Instant now) {
        if (!actual.ready()) {
            return Reason.WORKLOAD_NOT_READY;
        }
        if (!actual.equals(plan.expectedState())) {
            return Reason.STATE_CHANGED;
        }
        if (lastSuccess != null && Duration.between(lastSuccess, now).compareTo(
                Duration.ofSeconds(policy.settings().cooldownSeconds())) < 0) {
            return Reason.COOLDOWN_ACTIVE;
        }
        return null;
    }

    private static boolean validTarget(ResourcePlan plan, PolicySettings settings) {
        Forecast forecast = plan.forecast();
        Prediction prediction = forecast.predicted();
        Parameters parameters = forecast.model().parameters();
        int horizon = parameters.forecastHorizonSeconds();
        if (!prediction.finite() || prediction.rps() < 0 || prediction.cpuPercent() < 0 || prediction.cpuPercent() > 100
                || prediction.networkBytesPerSecond() < 0 || horizon < 1 || horizon > 3600
                || parameters.windowSize() < 2 || parameters.windowSize() > 60 || !"LINEAR_TREND".equals(forecast.model().type())
                || !forecast.windowStart().isBefore(forecast.windowEnd()) || forecast.windowEnd().isAfter(forecast.generatedAt())
                || plan.createdAt().isBefore(forecast.generatedAt()) || !plan.createdAt().isBefore(plan.expiresAt())) {
            return false;
        }
        try {
            if (!forecast.targetAt().equals(forecast.windowEnd().plusSeconds(horizon))
                    || !forecast.validUntil().equals(earlier(forecast.targetAt(), forecast.generatedAt().plusSeconds(60)))
                    || !plan.expiresAt().equals(earlier(forecast.validUntil(), plan.createdAt().plusSeconds(30)))) {
                return false;
            }
        } catch (DateTimeException error) {
            return false;
        }
        double required = Math.ceil(prediction.rps() / settings.maxRpsPerReplica());
        int target = (int) Math.clamp(required, settings.minReplicas(), settings.maxReplicas());
        int desired = plan.expectedState().desiredReplicas();
        boolean direction = plan.decision() == Decision.SCALE_UP ? target > desired : target < desired;
        return direction && target == plan.targetReplicas();
    }

    private static Instant earlier(Instant first, Instant second) {
        return first.isBefore(second) ? first : second;
    }
}
