package org.prop.execution.integration.messaging;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

import static org.prop.execution.domain.ExecutionTypes.*;

public final class ExecutionEvents {

    private ExecutionEvents() {
    }

    public record Envelope<T>(UUID eventId, UUID correlationId, int schemaVersion, String eventType, Instant occurredAt,
                              T payload) {
    }

    public record Started(UUID operationId, UUID planId, Identity workload, Instant startedAt) {
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Terminal(UUID operationId, UUID planId, Identity workload, int targetReplicas,
                           ReplicaState observedState, Instant completedAt, Reason reason) {
    }

    public record Outgoing(String routingKey, String json) {
    }
}
