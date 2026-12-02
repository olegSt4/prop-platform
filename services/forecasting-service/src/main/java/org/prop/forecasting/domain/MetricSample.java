package org.prop.forecasting.domain;

import java.time.Instant;

public record MetricSample(Instant timestamp, double rps, double cpuPercent, double networkBytesPerSecond) {

    public boolean hasValidValues() {
        return Double.isFinite(rps) && rps >= 0
                && Double.isFinite(cpuPercent) && cpuPercent >= 0 && cpuPercent <= 100
                && Double.isFinite(networkBytesPerSecond) && networkBytesPerSecond >= 0;
    }
}
