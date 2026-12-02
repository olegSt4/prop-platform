package org.prop.planning.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.prop.planning.domain.PlanningTypes.*;

public record Plan(UUID planId, UUID correlationId, Forecast forecast, Policy policy, ReplicaState expectedState,
                   Integer targetReplicas, Decision decision, Status status, Reason reason, List<Warning> warnings,
                   Instant createdAt, Instant expiresAt, Instant completedAt, PublicationState publicationState) {
}
