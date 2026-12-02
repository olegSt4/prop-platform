package org.prop.stub.prometheus;

import java.util.List;

record MetricFixture(List<Double> rps, List<Double> cpuPercent, List<Double> networkBytesPerSecond,
                     int sampleAgeSeconds, int spacingSeconds) {

    MetricFixture {
        if (rps.size() != cpuPercent.size() || rps.size() != networkBytesPerSecond.size()) {
            throw new IllegalArgumentException("Metric series must have the same number of values.");
        }
        rps = List.copyOf(rps);
        cpuPercent = List.copyOf(cpuPercent);
        networkBytesPerSecond = List.copyOf(networkBytesPerSecond);
    }

    int size() {
        return rps.size();
    }
}
