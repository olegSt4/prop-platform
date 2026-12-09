package org.prop.planning.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.prop.planning.application.DecisionEngine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.prop.planning.PlanningFixtures.*;
import static org.prop.planning.domain.PlanningTypes.*;

class DecisionEngineTest {

    private final DecisionEngine engine = new DecisionEngine();

    @ParameterizedTest
    @CsvSource({"450,2,5,SCALE_UP", "150,5,2,SCALE_DOWN", "180,2,2,NONE", "0,2,1,SCALE_DOWN",
            "1500,2,10,SCALE_UP", "1500,10,10,NONE"})
    void computesReplicaTargetsWithinBounds(double rps, int replicas, int target, Decision decision) {
        Plan plan = engine.decide(forecast(rps, NOW), policy(100, 0, true),
                new ReplicaState(replicas, replicas), null, NOW);
        assertThat(plan.targetReplicas()).isEqualTo(target);
        assertThat(plan.decision()).isEqualTo(decision);
        if (rps > 1000) {
            assertThat(plan.warnings()).containsExactly(Warning.CAPACITY_LIMIT_REACHED);
        } else {
            assertThat(plan.warnings()).isEmpty();
        }
        if (decision == Decision.NONE) {
            assertThat(plan.status()).isEqualTo(Status.NO_ACTION);
            assertThat(plan.reason()).isEqualTo(Reason.TARGET_ALREADY_MET);
        }
    }

    @Test
    void clampsInfiniteRatioBeforeIntegerConversion() {
        Plan plan = engine.decide(forecast(Double.MAX_VALUE, NOW), policy(Double.MIN_VALUE, 0, true), READY, null, NOW);
        assertThat(plan.targetReplicas()).isEqualTo(10);
        assertThat(plan.warnings()).containsExactly(Warning.CAPACITY_LIMIT_REACHED);
    }

    @Test
    void validatesExpiryAndCapsPlanLifetimeAtForecastLimit() {
        var forecast = forecast(450, NOW);
        assertThat(engine.forecastRejection(forecast, NOW.plusSeconds(60).minusNanos(1))).isNull();
        assertThat(engine.forecastRejection(forecast, NOW.plusSeconds(60))).isEqualTo(Reason.STALE_FORECAST);
        assertThat(engine.forecastRejection(forecast(-1, NOW), NOW)).isEqualTo(Reason.INVALID_FORECAST);
        assertThat(engine.decide(forecast, policy(100, 0, true), READY, null, NOW).expiresAt())
                .isEqualTo(NOW.plusSeconds(30));
        assertThat(engine.decide(forecast, policy(100, 0, true), READY, null, NOW.plusSeconds(50)).expiresAt())
                .isEqualTo(NOW.plusSeconds(60));
    }

    @Test
    void prioritizesUnstableStateAndUsesInclusiveCooldownBoundary() {
        var forecast = forecast(450, NOW);
        var policy = policy(100, 60, true);
        assertThat(engine.decide(forecast, policy, new ReplicaState(2, 1), NOW, NOW).reason())
                .isEqualTo(Reason.WORKLOAD_NOT_READY);
        assertThat(engine.decide(forecast, policy, READY, NOW.minusSeconds(60).plusNanos(1), NOW).reason())
                .isEqualTo(Reason.COOLDOWN_ACTIVE);
        assertThat(engine.decide(forecast, policy, READY, NOW.minusSeconds(60), NOW).decision())
                .isEqualTo(Decision.SCALE_UP);
    }

    @Test
    void validatesPolicyNumbers() {
        assertThat(policy(0, 0, true).isValid()).isFalse();
        assertThat(policy(Double.POSITIVE_INFINITY, 0, true).isValid()).isFalse();
        assertThat(policy(100, -1, true).isValid()).isFalse();
        assertThat(policy(100, 60, false).isValid()).isTrue();
    }
}
