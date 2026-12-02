package org.prop.execution.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.prop.execution.integration.http.ExecutionInputs.DependencyFailure;
import org.prop.execution.integration.http.KubernetesAdapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.prop.execution.ExecutionFixtures.*;
import static org.prop.execution.domain.ExecutionTypes.*;

class ReadinessCheckTest {

    private final Clock clock = mock(Clock.class);
    private final AtomicReference<Instant> now = new AtomicReference<>(NOW);
    private final KubernetesAdapter kube = mock(KubernetesAdapter.class);
    private final ReadinessCheck readiness = new ReadinessCheck(kube, clock,
            duration -> now.updateAndGet(instant -> instant.plus(duration)), Duration.ofSeconds(1), Duration.ofSeconds(15));

    ReadinessCheckTest() {
        when(clock.instant()).thenAnswer(ignored -> now.get());
    }

    @Test
    void continuesAfterPlanExpiryAndRequiresBothReplicaCounts() throws Exception {
        var expiring = plan(NOW.minusSeconds(29), 2, 5);
        when(kube.readWithin(WORKLOAD, Duration.ofSeconds(14))).thenReturn(new ReplicaState(5, 2));
        when(kube.readWithin(WORKLOAD, Duration.ofSeconds(13))).thenReturn(new ReplicaState(5, 5));
        var seen = new ArrayList<ReplicaState>();
        assertThat(readiness.await(expiring, NOW, seen::add)).isNull();
        assertThat(expiring.expired(now.get())).isTrue();
        assertThat(seen).containsExactly(new ReplicaState(5, 2), new ReplicaState(5, 5));
    }

    @Test
    void includesFailedHttpReadsInDeadlineAndKeepsPriorObservation() throws Exception {
        var seen = new ArrayList<ReplicaState>();
        when(kube.readWithin(WORKLOAD, Duration.ofSeconds(14))).thenReturn(new ReplicaState(5, 2));
        when(kube.readWithin(WORKLOAD, Duration.ofSeconds(13))).thenAnswer(ignored -> {
            now.set(NOW.plusSeconds(15));
            throw new DependencyFailure();
        });
        assertThat(readiness.await(plan(NOW, 2, 5), NOW, seen::add)).isEqualTo(Reason.READINESS_TIMEOUT);
        assertThat(seen).containsExactly(new ReplicaState(5, 2));
        verify(kube, times(2)).readWithin(eq(WORKLOAD), any(Duration.class));
    }
}
