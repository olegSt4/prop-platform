package org.prop.execution.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import static org.prop.execution.domain.ExecutionTypes.*;

public record ResourcePlan(@NotNull UUID planId, @NotNull UUID correlationId, @NotNull @Valid Forecast forecast,
                           @NotNull @Valid Policy policy, @NotNull @Valid ReplicaState expectedState,
                           @NotNull @Positive Integer targetReplicas, @NotNull Decision decision,
                           @NotNull List<@NotNull Warning> warnings, @NotNull Instant createdAt,
                           @NotNull Instant expiresAt) {

    public boolean expired(Instant now) {
        return !now.isBefore(expiresAt);
    }

    public Identity workload() {
        return forecast.workload();
    }
}
