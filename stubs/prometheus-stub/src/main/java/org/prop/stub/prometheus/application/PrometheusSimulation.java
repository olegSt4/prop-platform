package org.prop.stub.prometheus.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

import org.prop.stub.prometheus.domain.WorkloadIdentity;
import org.prop.stub.prometheus.domain.MetricFixture;
import org.prop.stub.prometheus.domain.MetricSample;
import org.springframework.stereotype.Service;

@Service
public class PrometheusSimulation {

    private static final MetricFixture DEFAULT_FIXTURE = new MetricFixture(
            List.of(200.0, 250.0, 300.0, 350.0, 400.0), List.of(30.0, 40.0, 50.0, 60.0, 70.0),
            List.of(10000.0, 12000.0, 14000.0, 16000.0, 18000.0), 0, 60);

    private final Clock clock;
    private final Map<WorkloadIdentity, MetricFixture> fixtures = new HashMap<>();

    public PrometheusSimulation(Clock clock) {
        this.clock = clock;
        reset();
    }

    public List<MetricSample> samples(WorkloadIdentity identity, int sampleCount) {
        MetricFixture fixture = fixture(identity);
        if (sampleCount > fixture.size()) {
            throw new IllegalArgumentException("Requested sample count exceeds the available fixture values.");
        }
        Instant latest = clock.instant().minusSeconds(fixture.sampleAgeSeconds());
        List<MetricSample> samples = new ArrayList<>(sampleCount);
        for (int index = fixture.size() - sampleCount; index < fixture.size(); index++) {
            long secondsBeforeLatest = (fixture.size() - 1L - index) * fixture.spacingSeconds();
            samples.add(new MetricSample(latest.minusSeconds(secondsBeforeLatest),
                    fixture.rps().get(index), fixture.cpuPercent().get(index), fixture.networkBytesPerSecond().get(index)));
        }
        return samples;
    }

    public synchronized void configure(WorkloadIdentity identity, MetricFixture fixture) {
        fixture(identity);
        fixtures.put(identity, fixture);
    }

    public synchronized void reset() {
        fixtures.clear();
        for (String deployment : List.of("order-service", "payment-service", "inventory-service")) {
            fixtures.put(new WorkloadIdentity("demo-cluster", "shop", deployment), DEFAULT_FIXTURE);
        }
    }

    private synchronized MetricFixture fixture(WorkloadIdentity identity) {
        MetricFixture fixture = fixtures.get(identity);
        if (fixture == null) {
            throw new NoSuchElementException("Unknown simulated workload.");
        }
        return fixture;
    }
}
