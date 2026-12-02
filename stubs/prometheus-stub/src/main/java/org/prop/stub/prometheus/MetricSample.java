package org.prop.stub.prometheus;

import java.time.Instant;

record MetricSample(Instant timestamp, double rps, double cpuPercent, double networkBytesPerSecond) {
}
