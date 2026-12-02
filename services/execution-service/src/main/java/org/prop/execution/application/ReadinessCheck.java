package org.prop.execution.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Consumer;

import org.prop.execution.domain.ResourcePlan;
import org.prop.execution.integration.http.ExecutionInputs.DependencyFailure;
import org.prop.execution.integration.http.ExecutionInputs.RejectedInput;
import org.prop.execution.integration.http.KubernetesAdapter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import static org.prop.execution.domain.ExecutionTypes.*;

@Component
public class ReadinessCheck {

    private final KubernetesAdapter kubernetes;
    private final Clock clock;
    private final Sleeper sleeper;
    private final Duration interval;
    private final Duration timeout;

    ReadinessCheck(KubernetesAdapter kubernetes, Clock clock, Sleeper sleeper,
                   @Value("${prop.readiness.poll-interval:1s}") Duration interval,
                   @Value("${prop.readiness.timeout:15s}") Duration timeout) {
        if (interval.isNegative() || interval.isZero() || timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("Readiness timings must be positive.");
        }
        this.kubernetes = kubernetes;
        this.clock = clock;
        this.sleeper = sleeper;
        this.interval = interval;
        this.timeout = timeout;
    }

    Reason await(ResourcePlan plan, Instant mutationStarted, Consumer<ReplicaState> observe) {
        Instant deadline = mutationStarted.plus(timeout);
        try {
            while (clock.instant().isBefore(deadline)) {
                Duration remaining = Duration.between(clock.instant(), deadline);
                if (remaining.isNegative() || remaining.isZero()) {
                    break;
                }
                sleeper.pause(interval.compareTo(remaining) < 0 ? interval : remaining);
                remaining = Duration.between(clock.instant(), deadline);
                if (remaining.isNegative() || remaining.isZero()) {
                    break;
                }
                try {
                    ReplicaState actual = kubernetes.readWithin(plan.workload(), remaining);
                    Instant observedAt = clock.instant();
                    observe.accept(actual);
                    if (actual.atTarget(plan.targetReplicas()) && observedAt.isBefore(deadline)) {
                        return null;
                    }
                } catch (DependencyFailure | RejectedInput ignored) {
                    // A failed observation leaves the last known counts intact and consumes time in the budget.
                }
            }
            return Reason.READINESS_TIMEOUT;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return Reason.SCALING_RESULT_UNKNOWN;
        }
    }

    @FunctionalInterface
    public interface Sleeper {
        void pause(Duration duration) throws InterruptedException;
    }
}
