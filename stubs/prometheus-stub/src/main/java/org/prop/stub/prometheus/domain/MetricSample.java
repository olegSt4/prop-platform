package org.prop.stub.prometheus.domain;

import java.time.Instant;

public record MetricSample(Instant timestamp, double rps, double cpuPercent, double networkBytesPerSecond) {
}
