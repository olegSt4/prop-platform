package org.prop.stub.prometheus;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.prop.stub.prometheus.application.PrometheusSimulation;
import org.prop.stub.prometheus.domain.MetricFixture;
import org.prop.stub.prometheus.domain.MetricSample;
import org.prop.stub.prometheus.domain.WorkloadIdentity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PrometheusSimulationTest {

    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");
    private static final WorkloadIdentity ORDER = new WorkloadIdentity("demo-cluster", "shop", "order-service");
    private final PrometheusSimulation simulation = new PrometheusSimulation(Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void usesLatestRequestedValuesAndAlignsAllMetrics() {
        assertThat(simulation.samples(ORDER, 2)).containsExactly(
                new MetricSample(NOW.minusSeconds(60), 350, 60, 16000),
                new MetricSample(NOW, 400, 70, 18000));
    }

    @ParameterizedTest
    @ValueSource(doubles = {190.0, 180.0, 0.0})
    void servesConfiguredDecliningConstantAndZeroSeries(double lastRps) {
        List<Double> rps = lastRps == 190.0 ? List.of(270.0, 230.0, 190.0) : List.of(lastRps, lastRps, lastRps);
        simulation.configure(ORDER, new MetricFixture(rps, List.of(10.0, 20.0, 30.0),
                List.of(1.0, 2.0, 3.0), 61, 10));

        assertThat(simulation.samples(ORDER, 3)).extracting(MetricSample::rps).containsExactlyElementsOf(rps);
        assertThat(simulation.samples(ORDER, 3)).extracting(MetricSample::timestamp)
                .containsExactly(NOW.minusSeconds(81), NOW.minusSeconds(71), NOW.minusSeconds(61));
    }

    @Test
    void rejectsInsufficientSamplesAndUknownWorkloadWithoutChangingOtherFixtures() {
        assertThatThrownBy(() -> simulation.samples(ORDER, 6)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> simulation.samples(new WorkloadIdentity("demo-cluster", "other", "order-service"), 5))
                .isInstanceOf(java.util.NoSuchElementException.class);
        simulation.configure(ORDER, new MetricFixture(List.of(0.0, 0.0), List.of(0.0, 0.0),
                List.of(0.0, 0.0), 0, 60));
        assertThat(simulation.samples(new WorkloadIdentity("demo-cluster", "shop", "payment-service"), 5))
                .hasSize(5).last().extracting(MetricSample::rps).isEqualTo(400.0);
    }
}
