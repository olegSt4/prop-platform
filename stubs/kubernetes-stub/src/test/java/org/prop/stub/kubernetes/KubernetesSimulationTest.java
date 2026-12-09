package org.prop.stub.kubernetes;

import java.time.Clock;
import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.prop.stub.kubernetes.application.KubernetesSimulation;
import org.prop.stub.kubernetes.domain.DeploymentIdentity;
import org.prop.stub.kubernetes.domain.ExternalDeployment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class KubernetesSimulationTest {

    private static final Instant START = Instant.parse("2026-06-01T12:00:00Z");
    private static final DeploymentIdentity ORDER = new DeploymentIdentity("demo-cluster", "shop", "order-service");
    private static final DeploymentIdentity PAYMENT = new DeploymentIdentity("demo-cluster", "shop", "payment-service");

    private final Clock clock = mock(Clock.class);
    private KubernetesSimulation simulation;

    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(START);
        simulation = new KubernetesSimulation(clock);
    }

    @Test
    void updatesDesiredImmediatelyAndPreservesOriginalDeadlineForSameTarget() {
        assertThat(simulation.scale(ORDER, 5)).isEqualTo(state(5, 2));
        when(clock.instant()).thenReturn(START.plusSeconds(2));
        assertThat(simulation.scale(ORDER, 5)).isEqualTo(state(5, 2));
        when(clock.instant()).thenReturn(START.plusSeconds(3));
        assertThat(simulation.deployment(ORDER)).isEqualTo(state(5, 5));
    }

    @Test
    void replacementTargetUsesObservedReadinessAndNewDeadline() {
        simulation.scale(ORDER, 5);
        when(clock.instant()).thenReturn(START.plusSeconds(3));
        assertThat(simulation.scale(ORDER, 1)).isEqualTo(state(1, 5));
        when(clock.instant()).thenReturn(START.plusSeconds(6));
        assertThat(simulation.deployment(ORDER)).isEqualTo(state(1, 1));
    }

    @Test
    void failedReadinessKeepsPriorReadyCountUntilReset() {
        simulation.configure(ORDER, 2, 1, 1, true);
        assertThat(simulation.scale(ORDER, 5)).isEqualTo(state(5, 1));
        when(clock.instant()).thenReturn(START.plusSeconds(60));
        assertThat(simulation.deployment(ORDER)).isEqualTo(state(5, 1));
        simulation.reset();
        assertThat(simulation.deployment(ORDER)).isEqualTo(state(2, 2));
    }

    @Test
    void observesCustomDelayFromFixture() {
        simulation.configure(ORDER, 2, 2, 8, false);
        simulation.scale(ORDER, 4);
        when(clock.instant()).thenReturn(START.plusSeconds(7));
        assertThat(simulation.deployment(ORDER)).isEqualTo(state(4, 2));
        when(clock.instant()).thenReturn(START.plusSeconds(8));
        assertThat(simulation.deployment(ORDER)).isEqualTo(state(4, 4));
    }

    @Test
    void isolatesDeploymentAndChecksClusterAndNamespace() {
        simulation.scale(ORDER, 6);
        assertThat(simulation.deployment(PAYMENT).desiredReplicas()).isEqualTo(1);
        assertThatThrownBy(() -> simulation.scale(new DeploymentIdentity("demo-cluster", "other", "order-service"), 9))
                .isInstanceOf(java.util.NoSuchElementException.class);
        assertThatThrownBy(() -> simulation.scale(new DeploymentIdentity("other-cluster", "shop", "order-service"), 9))
                .isInstanceOf(java.util.NoSuchElementException.class);
        assertThat(simulation.deployment(ORDER)).isEqualTo(state(6, 2));
    }

    private static ExternalDeployment state(int desired, int ready) {
        return new ExternalDeployment("shop", "order-service", "online-store", desired, ready);
    }
}
