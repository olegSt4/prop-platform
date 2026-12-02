package org.prop.planning.persistence;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.prop.planning.domain.Plan;

import static org.prop.planning.domain.PlanningTypes.*;

@Entity
@Table(name = "resource_plan")
class PlanEntity {

    @Id UUID planId;
    @Column(nullable = false) UUID forecastId;
    @Column(nullable = false) UUID correlationId;
    @Column(nullable = false) UUID workloadId;
    @Column(nullable = false, columnDefinition = "text") String snapshot;
    @Column(columnDefinition = "text") String publicationEvent;
    @Column(columnDefinition = "text") String startedOutcome;
    @Column(columnDefinition = "text") String terminalOutcome;
    UUID operationId;
    @Enumerated(EnumType.STRING) @Column(nullable = false) Status status;
    @Enumerated(EnumType.STRING) @Column(nullable = false) PublicationState publicationState;
    @Enumerated(EnumType.STRING) Reason reason;
    @Convert(converter = ExactInstantConverter.class)
    @Column(nullable = false, precision = 30, scale = 9) Instant createdAt;
    @Convert(converter = ExactInstantConverter.class)
    @Column(precision = 30, scale = 9) Instant expiresAt;
    @Convert(converter = ExactInstantConverter.class)
    @Column(precision = 30, scale = 9) Instant completedAt;

    protected PlanEntity() {
    }

    PlanEntity(Plan plan, String snapshot, String publicationEvent) {
        this.planId = plan.planId();
        this.forecastId = plan.forecast().forecastId();
        this.correlationId = plan.correlationId();
        this.workloadId = plan.forecast().workload().workloadId();
        this.snapshot = snapshot;
        this.publicationEvent = publicationEvent;
        this.status = plan.status();
        this.publicationState = plan.publicationState();
        this.reason = plan.reason();
        this.createdAt = plan.createdAt();
        this.expiresAt = plan.expiresAt();
        this.completedAt = plan.completedAt();
    }

    Plan toPlan(Snapshot data) {
        return new Plan(planId, correlationId, data.forecast(), data.policy(), data.expectedState(),
                data.targetReplicas(), data.decision(), status, reason, data.warnings(), createdAt, expiresAt,
                completedAt, publicationState);
    }

    record Snapshot(Forecast forecast, Policy policy, ReplicaState expectedState, Integer targetReplicas,
                    Decision decision, List<Warning> warnings) {
        Snapshot(Plan plan) {
            this(plan.forecast(), plan.policy(), plan.expectedState(), plan.targetReplicas(), plan.decision(),
                    plan.warnings());
        }
    }
}
