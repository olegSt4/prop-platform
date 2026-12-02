package org.prop.telemetry.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.prop.telemetry.domain.MetricSample;
import org.prop.telemetry.domain.WorkloadRef;
import org.prop.telemetry.integration.http.PrometheusAdapter;
import org.springframework.stereotype.Service;

@Service
public class MetricWindowService {

    private final PrometheusAdapter prometheus;
    private final Clock clock;

    public MetricWindowService(PrometheusAdapter prometheus, Clock clock) {
        this.prometheus = prometheus;
        this.clock = clock;
    }

    public List<MetricSample> window(WorkloadRef workload, int count) {
        List<MetricSample> samples = prometheus.samples(workload, count);
        Instant now = clock.instant();
        if (samples.size() != count) {
            throw TelemetryProblem.invalidMetrics("Metric sample count does not match the requested window.");
        }
        // Each row carries all three metrics for its timestamp. Spacing need not be uniform.
        Instant previous = null;
        for (MetricSample sample : samples) {
            Instant time = sample.timestamp();
            if (time.isAfter(now) || (previous != null && !time.isAfter(previous)) || !sample.hasValidValues()) {
                throw TelemetryProblem.invalidMetrics("Metric samples must be ordered, aligned and within their allowed ranges.");
            }
            previous = time;
        }
        if (Duration.between(previous, now).compareTo(Duration.ofSeconds(60)) > 0) {
            throw TelemetryProblem.invalidMetrics("The latest metric sample is older than 60 seconds.");
        }
        return samples;
    }
}
