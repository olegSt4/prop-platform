package org.prop.execution.persistence;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.prop.execution.domain.ResourcePlan;

import static org.prop.execution.domain.ExecutionTypes.*;

@Entity
@Table(name = "scaling_operation")
class ScalingOperation {

    @Id UUID operationId;
    @Column(nullable = false, updatable = false) UUID planId;
    @Column(nullable = false, updatable = false) UUID workloadId;
    @Column(name = "delivery_owner", nullable = false, updatable = false) UUID owner;
    @Column(nullable = false, updatable = false, columnDefinition = "text") String planSnapshot;
    @Column(nullable = false, updatable = false) int targetReplicas;
    @Enumerated(EnumType.STRING) @Column(nullable = false) Status status;
    @Enumerated(EnumType.STRING) @Column(nullable = false) Stage stage;
    @Enumerated(EnumType.STRING) Reason reason;
    Integer observedDesired;
    Integer observedReady;
    @Convert(converter = ExactInstantConverter.class)
    @Column(nullable = false, updatable = false, precision = 30, scale = 9) Instant createdAt;
    @Convert(converter = ExactInstantConverter.class)
    @Column(precision = 30, scale = 9) Instant completedAt;
    @Column(columnDefinition = "text") String startEvent;
    @Column(columnDefinition = "text") String terminalEvent;
    @Enumerated(EnumType.STRING) @Column(nullable = false) Publication publication;

    protected ScalingOperation() {
    }

    ScalingOperation(ResourcePlan plan, String snapshot, UUID owner, Instant created) {
        this.operationId = UUID.randomUUID();
        this.planId = plan.planId();
        this.workloadId = plan.workload().workloadId();
        this.owner = owner;
        this.planSnapshot = snapshot;
        this.targetReplicas = plan.targetReplicas();
        this.status = Status.ACTIVE;
        this.stage = Stage.RESERVED;
        this.publication = Publication.NOT_SENT;
        this.createdAt = created;
    }

    void observe(ReplicaState observed) {
        if (observed != null) {
            observedDesired = observed.desiredReplicas();
            observedReady = observed.readyReplicas();
        }
    }

    ReplicaState observed() {
        return observedDesired == null ? null : new ReplicaState(observedDesired, observedReady);
    }

    Operation toOperation(ResourcePlan plan) {
        return new Operation(operationId, planId, plan.correlationId(), plan.workload(), targetReplicas, status, reason,
                observed(), createdAt, completedAt);
    }

    enum Stage { RESERVED, START_ATTEMPTED, MUTATION_INTENT }

    enum Publication { NOT_SENT, UNCERTAIN, CONFIRMED }
}
