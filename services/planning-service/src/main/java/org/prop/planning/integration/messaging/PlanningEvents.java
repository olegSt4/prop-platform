package org.prop.planning.integration.messaging;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.prop.planning.domain.Plan;

import static org.prop.planning.domain.PlanningTypes.*;

public final class PlanningEvents {

    private PlanningEvents() {
    }

    public record Envelope<T>(UUID eventId, UUID correlationId, int schemaVersion, String eventType,
                              Instant occurredAt, T payload) {
        public <P> Envelope<P> withPayload(P body) {
            return new Envelope<>(eventId, correlationId, schemaVersion, eventType, occurredAt, body);
        }
    }

    public sealed interface ExecutionEvent permits Started, Terminal {
        UUID planId();
        UUID operationId();
        WorkloadIdentity workload();
    }

    public record Started(@NotNull UUID operationId, @NotNull UUID planId,
                          @NotNull @Valid WorkloadIdentity workload, @NotNull Instant startedAt) implements ExecutionEvent {
    }

    public record Terminal(@NotNull UUID operationId, @NotNull UUID planId, @NotNull @Valid WorkloadIdentity workload,
                           @NotNull @Positive Integer targetReplicas,
                           @JsonProperty(required = true) @Valid ReplicaState observedState,
                           @NotNull Instant completedAt,
                           @JsonProperty(required = true) Reason reason) implements ExecutionEvent {
    }

    public record ResourcePlanCreated(UUID planId, UUID correlationId, Forecast forecast, Policy policy,
                                      ReplicaState expectedState, int targetReplicas, Decision decision,
                                      List<Warning> warnings, Instant createdAt, Instant expiresAt) {

        public static Envelope<ResourcePlanCreated> event(Plan plan) {
            return new Envelope<>(UUID.randomUUID(), plan.correlationId(), 1, "ResourcePlanCreated", plan.createdAt(),
                    new ResourcePlanCreated(plan.planId(), plan.correlationId(), plan.forecast(), plan.policy(),
                            plan.expectedState(), plan.targetReplicas(), plan.decision(), plan.warnings(),
                            plan.createdAt(), plan.expiresAt()));
        }
    }
}
