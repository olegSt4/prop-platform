package org.prop.execution;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.prop.execution.domain.ResourcePlan;

import static org.prop.execution.domain.ExecutionTypes.*;
import static org.prop.execution.integration.messaging.ExecutionEvents.Envelope;

public final class ExecutionFixtures {

    public static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    public static final Identity WORKLOAD = new Identity(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
            "shop", "order-service", "demo-cluster");
    public static final UUID POLICY_ID = UUID.randomUUID();
    public static final ReplicaState READY = new ReplicaState(2, 2);

    private ExecutionFixtures() {
    }

    public static Envelope<ResourcePlan> event(ResourcePlan plan) {
        return new Envelope<>(UUID.randomUUID(), plan.correlationId(), 1, "ResourcePlanCreated", plan.createdAt(), plan);
    }

    public static ResourcePlan plan(Instant created, int initial, int target) {
        return plan(WORKLOAD, created, initial, target, policy(WORKLOAD, 1, true, 60));
    }

    public static ResourcePlan plan(Identity workload, Instant created, int initial, int target, Policy policy) {
        UUID correlation = UUID.randomUUID();
        Forecast forecast = new Forecast(UUID.randomUUID(), correlation, workload,
                new Model("linear-trend-model", "1.0.0", "LINEAR_TREND", new Parameters(5, 60)),
                new Topology(workload.applicationId(), List.of(workload), List.of()), created.minusSeconds(240), created,
                new Prediction(target * 100.0 - 50.0, 50.0, 1000.0), created, created.plusSeconds(60), created.plusSeconds(60));
        return new ResourcePlan(UUID.randomUUID(), correlation, forecast, policy, new ReplicaState(initial, initial),
                target, target > initial ? Decision.SCALE_UP : Decision.SCALE_DOWN, List.of(), created, created.plusSeconds(30));
    }

    public static Policy policy(Identity workload, long version, boolean enabled, int cooldown) {
        return new Policy(workload.workloadId(), POLICY_ID, version, new PolicySettings(1, 10, 100.0, cooldown, enabled));
    }
}
