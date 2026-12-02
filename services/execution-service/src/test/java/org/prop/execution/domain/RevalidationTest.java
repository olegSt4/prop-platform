package org.prop.execution.domain;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.prop.execution.ExecutionFixtures.*;
import static org.prop.execution.domain.ExecutionTypes.*;

class RevalidationTest {

    private final ResourcePlan plan = plan(NOW, 2, 5);

    @Test
    void expiryUsesAnExclusiveBoundary() {
        assertThat(plan.expired(plan.expiresAt().minusNanos(1))).isFalse();
        assertThat(plan.expired(plan.expiresAt())).isTrue();
    }

    @Test
    void verifiesFullWorkloadIdentityAndAuthorization() {
        assertThat(Revalidation.workload(plan, new Workload(WORKLOAD, false, READY))).isEqualTo(Reason.ACCESS_DENIED);
        Identity other = new Identity(WORKLOAD.workloadId(), UUID.randomUUID(), WORKLOAD.applicationId(),
                WORKLOAD.namespace(), WORKLOAD.deploymentName(), "other");
        assertThat(Revalidation.workload(plan, new Workload(other, true, READY)))
                .isEqualTo(Reason.WORKLOAD_NOT_REGISTERED);
    }

    @Test
    void versionOnlyDoesNotInvalidateThePolicyAndIdentityOrSettingsChangesDo() {
        assertThat(Revalidation.policy(plan, policy(WORKLOAD, 2, true, 60))).isNull();
        assertThat(Revalidation.policy(plan, policy(WORKLOAD, 2, false, 60))).isEqualTo(Reason.POLICY_DISABLED);
        assertThat(Revalidation.policy(plan, policy(WORKLOAD, 2, true, 0))).isEqualTo(Reason.POLICY_CHANGED);
        assertThat(Revalidation.policy(plan, new Policy(WORKLOAD.workloadId(), UUID.randomUUID(), 1L,
                plan.policy().settings()))).isEqualTo(Reason.POLICY_CHANGED);
    }

    @Test
    void rejectsInvalidPolicyBoundsAndIncorrectTargets() {
        assertThat(Revalidation.policy(plan, new Policy(WORKLOAD.workloadId(), POLICY_ID, 2L,
                new PolicySettings(10, 1, 100.0, 0, true)))).isEqualTo(Reason.INVALID_POLICY);
        assertThat(Revalidation.policy(plan(NOW, 2, 11), plan.policy())).isEqualTo(Reason.INVALID_FORECAST);
        ResourcePlan wrongFormula = new ResourcePlan(plan.planId(), plan.correlationId(), plan.forecast(), plan.policy(),
                READY, 4, Decision.SCALE_UP, List.of(), plan.createdAt(), plan.expiresAt());
        assertThat(Revalidation.policy(wrongFormula, plan.policy())).isEqualTo(Reason.INVALID_FORECAST);
    }

    @Test
    void prioritizesReadinessAndUsesInclusiveCooldownBoundary() {
        assertThat(Revalidation.state(plan, new ReplicaState(2, 1), plan.policy(), null, NOW))
                .isEqualTo(Reason.WORKLOAD_NOT_READY);
        assertThat(Revalidation.state(plan, new ReplicaState(3, 3), plan.policy(), null, NOW))
                .isEqualTo(Reason.STATE_CHANGED);
        assertThat(Revalidation.state(plan, READY, plan.policy(), NOW.minusSeconds(60).plusNanos(1), NOW))
                .isEqualTo(Reason.COOLDOWN_ACTIVE);
        assertThat(Revalidation.state(plan, READY, plan.policy(), NOW.minusSeconds(60), NOW)).isNull();
    }
}
