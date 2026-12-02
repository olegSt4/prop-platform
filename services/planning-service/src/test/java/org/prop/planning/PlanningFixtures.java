package org.prop.planning;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.prop.planning.domain.PlanningTypes.*;
import static org.prop.planning.integration.messaging.PlanningEvents.*;

public final class PlanningFixtures {
    public static final Instant NOW = Instant.parse("2026-01-01T12:00:00Z");
    public static final WorkloadIdentity WORKLOAD = new WorkloadIdentity(UUID.randomUUID(), UUID.randomUUID(),
            UUID.randomUUID(), "shop", "order-service", "demo-cluster");
    public static final Topology TOPOLOGY = new Topology(WORKLOAD.applicationId(), List.of(WORKLOAD), List.of());
    public static final ReplicaState READY = new ReplicaState(2, 2);

    private PlanningFixtures() {
    }

    public static Forecast forecast(double rps, Instant generatedAt) {
        return new Forecast(UUID.randomUUID(), UUID.randomUUID(), WORKLOAD,
                new ModelConfig("linear-trend-model", "1.0.0", "LINEAR_TREND", new ModelParameters(5, 60)),
                TOPOLOGY, generatedAt.minusSeconds(240), generatedAt, new Prediction(rps, 50.0, 1000.0),
                generatedAt, generatedAt.plusSeconds(60), generatedAt.plusSeconds(60));
    }

    public static Envelope<Forecast> forecastEvent(Forecast forecast) {
        return new Envelope<>(UUID.randomUUID(), forecast.correlationId(), 1, "ForecastCreated", forecast.generatedAt(),
                forecast);
    }

    public static Policy policy(double capacity, int cooldown, boolean enabled) {
        return new Policy(WORKLOAD.workloadId(), UUID.randomUUID(), 1L, new PolicySettings(1, 10, capacity, cooldown, enabled));
    }
}
