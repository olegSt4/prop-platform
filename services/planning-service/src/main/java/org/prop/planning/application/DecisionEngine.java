package org.prop.planning.application;

import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.prop.planning.domain.Plan;
import org.springframework.stereotype.Component;

import static org.prop.planning.domain.PlanningTypes.*;

@Component
public class DecisionEngine {

    public Reason forecastRejection(Forecast forecast, Instant now) {
        Prediction metrics = forecast.predicted();
        ModelConfig model = forecast.model();
        int horizon = model.parameters().forecastHorizonSeconds();
        int count = model.parameters().windowSize();
        if (!nonnegative(metrics.rps()) || !nonnegative(metrics.cpuPercent()) || metrics.cpuPercent() > 100
                || !nonnegative(metrics.networkBytesPerSecond())
                || model.modelId().isBlank() || model.version().isBlank() || !"LINEAR_TREND".equals(model.type())
                || horizon < 1 || horizon > 3600 || count < 2 || count > 60
                || !forecast.windowStart().isBefore(forecast.windowEnd())
                || forecast.windowEnd().isAfter(forecast.generatedAt()) || forecast.generatedAt().isAfter(now)) {
            return Reason.INVALID_FORECAST;
        }
        try {
            if (!forecast.targetAt().equals(forecast.windowEnd().plusSeconds(horizon))
                    || !forecast.validUntil().equals(earlier(forecast.targetAt(), forecast.generatedAt().plusSeconds(60)))) {
                return Reason.INVALID_FORECAST;
            }
        } catch (DateTimeException error) {
            return Reason.INVALID_FORECAST;
        }
        return now.isBefore(forecast.validUntil()) ? null : Reason.STALE_FORECAST;
    }

    public Plan reject(Forecast forecast, Policy policy, ReplicaState state, Reason reason, Instant now) {
        return new Plan(UUID.randomUUID(), forecast.correlationId(), forecast, policy, state, null, Decision.NONE,
                Status.REJECTED, reason, List.of(), now, null, now, PublicationState.NOT_SENT);
    }

    public Plan decide(Forecast forecast, Policy policy, ReplicaState state, Instant lastSuccess, Instant now) {
        PolicySettings settings = policy.settings();
        double required = Math.ceil(forecast.predicted().rps() / settings.maxRpsPerReplica());
        int target = (int) Math.clamp(required, settings.minReplicas(), settings.maxReplicas());
        List<Warning> warnings = required > settings.maxReplicas() ? List.of(Warning.CAPACITY_LIMIT_REACHED) : List.of();
        Reason noAction = noAction(state, target, lastSuccess, settings.cooldownSeconds(), now);
        if (noAction != null) {
            return new Plan(UUID.randomUUID(), forecast.correlationId(), forecast, policy, state, target, Decision.NONE,
                    Status.NO_ACTION, noAction, warnings, now, null, now, PublicationState.NOT_SENT);
        }
        Decision decision = target > state.desiredReplicas() ? Decision.SCALE_UP : Decision.SCALE_DOWN;
        return new Plan(UUID.randomUUID(), forecast.correlationId(), forecast, policy, state, target, decision,
                Status.PLANNED, null, warnings, now, earlier(now.plusSeconds(30), forecast.validUntil()), null,
                PublicationState.NOT_SENT);
    }

    private static Reason noAction(ReplicaState state, int target, Instant lastSuccess, int cooldown, Instant now) {
        if (!state.desiredReplicas().equals(state.readyReplicas())) {
            return Reason.WORKLOAD_NOT_READY;
        }
        if (target == state.desiredReplicas()) {
            return Reason.TARGET_ALREADY_MET;
        }
        if (lastSuccess != null && Duration.between(lastSuccess, now).compareTo(Duration.ofSeconds(cooldown)) < 0) {
            return Reason.COOLDOWN_ACTIVE;
        }
        return null;
    }

    private static Instant earlier(Instant one, Instant other) {
        return one.isBefore(other) ? one : other;
    }

    private static boolean nonnegative(double value) {
        return Double.isFinite(value) && value >= 0;
    }
}
