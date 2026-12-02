package org.prop.forecasting.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Forecast(UUID forecastId, UUID correlationId, WorkloadIdentity workload, ModelConfig model,
                       Topology topology, Instant windowStart, Instant windowEnd, Prediction predicted,
                       Instant generatedAt, Instant targetAt, Instant validUntil) {

    public record WorkloadIdentity(UUID workloadId, UUID clusterId, UUID applicationId, String namespace,
                                   String deploymentName, String clusterRef) {
    }

    public record Topology(UUID applicationId, List<WorkloadIdentity> workloads, List<Edge> edges) {
        public Topology {
            workloads = List.copyOf(workloads);
            edges = List.copyOf(edges);
        }
    }

    public record Edge(UUID sourceWorkloadId, UUID targetWorkloadId) {
    }

    public record ModelConfig(String modelId, String version, String type, Parameters parameters) {
    }

    public record Parameters(int windowSize, int forecastHorizonSeconds) {
    }

    public record Prediction(double rps, double cpuPercent, double networkBytesPerSecond) {
    }
}
