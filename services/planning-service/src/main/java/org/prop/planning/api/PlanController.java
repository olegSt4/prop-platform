package org.prop.planning.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.prop.planning.domain.Plan;
import org.prop.planning.persistence.PlanStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static org.prop.planning.domain.PlanningTypes.*;

@RestController
class PlanController {

    private final PlanStore plans;

    PlanController(PlanStore plans) {
        this.plans = plans;
    }

    @GetMapping("/api/v1/plans")
    List<PlanResponse> list(@RequestParam(required = false) UUID correlationId,
                            @RequestParam(required = false) UUID workloadId) {
        return plans.search(correlationId, workloadId).stream().map(PlanResponse::from).toList();
    }

    @GetMapping("/api/v1/plans/{planId}")
    PlanResponse get(@PathVariable UUID planId) {
        return plans.get(planId).map(PlanResponse::from).orElseThrow(PlanNotFound::new);
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record PlanResponse(UUID planId, UUID correlationId, Forecast forecast, Policy policy, ReplicaState expectedState,
                        Integer targetReplicas, Decision decision, Status status, Reason reason, List<Warning> warnings,
                        Instant createdAt, Instant expiresAt, Instant completedAt, PublicationState publicationState) {
        static PlanResponse from(Plan plan) {
            return new PlanResponse(plan.planId(), plan.correlationId(), plan.forecast(), plan.policy(),
                    plan.expectedState(), plan.targetReplicas(), plan.decision(), plan.status(), plan.reason(),
                    plan.warnings(), plan.createdAt(), plan.expiresAt(), plan.completedAt(), plan.publicationState());
        }
    }

    static final class PlanNotFound extends RuntimeException {
    }
}
