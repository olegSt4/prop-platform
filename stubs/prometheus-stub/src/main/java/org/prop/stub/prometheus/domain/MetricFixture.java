package org.prop.stub.prometheus.domain;

import java.util.List;

public record MetricFixture(List<Double> rps, List<Double> cpuPercent, List<Double> networkBytesPerSecond,
                     int sampleAgeSeconds, int spacingSeconds) {

    public MetricFixture {
        if (rps.size() != cpuPercent.size() || rps.size() != networkBytesPerSecond.size()) {
            throw new IllegalArgumentException("Metric series must have the same number of values.");
        }
        rps = List.copyOf(rps);
        cpuPercent = List.copyOf(cpuPercent);
        networkBytesPerSecond = List.copyOf(networkBytesPerSecond);
    }

    public int size() {
        return rps.size();
    }
}
