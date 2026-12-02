package org.prop.telemetry.integration.http;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;

import org.prop.telemetry.application.TelemetryProblem;
import org.prop.telemetry.domain.MetricSample;
import org.prop.telemetry.domain.WorkloadRef;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class PrometheusAdapter {

    private final RestClient prometheusClient;

    public PrometheusAdapter(RestClient prometheusClient) {
        this.prometheusClient = prometheusClient;
    }

    public List<MetricSample> samples(WorkloadRef workload, int count) {
        MetricsResponse response;
        try {
            response = prometheusClient.get().uri(uri -> uri.path("/stub/v1/metrics")
                    .queryParam("clusterRef", "{clusterRef}").queryParam("namespace", "{namespace}")
                    .queryParam("deploymentName", "{deploymentName}").queryParam("sampleCount", count)
                    .build(workload.clusterRef(), workload.namespace(), workload.deploymentName()))
                    .retrieve().body(MetricsResponse.class);
        } catch (RestClientResponseException error) {
            throw switch (error.getStatusCode().value()) {
                // The local request already passed validation. This stub response means insufficient fixture samples.
                case 400 -> TelemetryProblem.invalidMetrics("The source cannot supply the requested metric window.");
                case 404 -> new TelemetryProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "Unknown metric workload.");
                case 500, 503 -> unavailable();
                case 504 -> timeout();
                default -> malformed();
            };
        } catch (ResourceAccessException error) {
            if (error.contains(SocketTimeoutException.class) || error.contains(HttpTimeoutException.class)) {
                throw timeout();
            }
            throw unavailable();
        } catch (RestClientException error) {
            throw malformed();
        }
        if (response == null) {
            throw malformed();
        }
        if (response.samples() == null) {
            throw TelemetryProblem.invalidMetrics("The source returned no metric samples.");
        }
        return response.samples().stream().map(PrometheusAdapter::toSample).toList();
    }

    private static MetricSample toSample(Sample sample) {
        if (sample == null || sample.timestamp() == null || sample.rps() == null || sample.cpuPercent() == null
                || sample.networkBytesPerSecond() == null) {
            throw TelemetryProblem.invalidMetrics("Each timestamp must contain all three metric values.");
        }
        try {
            return new MetricSample(Instant.parse(sample.timestamp()), sample.rps(), sample.cpuPercent(),
                    sample.networkBytesPerSecond());
        } catch (DateTimeParseException error) {
            throw TelemetryProblem.invalidMetrics("A metric timestamp is invalid.");
        }
    }

    private static TelemetryProblem malformed() {
        return new TelemetryProblem(HttpStatus.BAD_GATEWAY, "DEPENDENCY_ERROR", "Invalid Prometheus stub response.");
    }

    private static TelemetryProblem unavailable() {
        return new TelemetryProblem(HttpStatus.SERVICE_UNAVAILABLE, "DEPENDENCY_UNAVAILABLE",
                "Prometheus stub is unavailable.");
    }

    private static TelemetryProblem timeout() {
        return new TelemetryProblem(HttpStatus.GATEWAY_TIMEOUT, "DEPENDENCY_TIMEOUT", "Prometheus stub timed out.");
    }

    private record MetricsResponse(List<Sample> samples) {
    }

    private record Sample(String timestamp, Double rps, Double cpuPercent, Double networkBytesPerSecond) {
    }
}
