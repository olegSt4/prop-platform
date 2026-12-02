package org.prop.planning.domain;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

public final class PlanningTypes {

    private PlanningTypes() {
    }

    public record WorkloadIdentity(@NotNull UUID workloadId, @NotNull UUID clusterId, @NotNull UUID applicationId,
                                   @NotBlank String namespace, @NotBlank String deploymentName,
                                   @NotBlank String clusterRef) {
    }

    public record ReplicaState(@NotNull @PositiveOrZero Integer desiredReplicas,
                               @NotNull @PositiveOrZero Integer readyReplicas) {
    }

    public record Workload(@NotNull @Valid WorkloadIdentity identity, @NotNull Boolean authorized,
                           @NotNull @Valid ReplicaState state) {
    }

    public record Edge(@NotNull UUID sourceWorkloadId, @NotNull UUID targetWorkloadId) {
    }

    public record Topology(@NotNull UUID applicationId, @NotNull List<@NotNull @Valid WorkloadIdentity> workloads,
                           @NotNull List<@NotNull @Valid Edge> edges) {

        public boolean contains(WorkloadIdentity identity) {
            return applicationId.equals(identity.applicationId()) && workloads.contains(identity);
        }

        public boolean identitiesAreConsistent() {
            var ids = new java.util.HashSet<UUID>();
            for (WorkloadIdentity workload : workloads) {
                if (!applicationId.equals(workload.applicationId()) || !ids.add(workload.workloadId())) {
                    return false;
                }
            }
            return edges.stream().allMatch(edge -> ids.contains(edge.sourceWorkloadId())
                    && ids.contains(edge.targetWorkloadId()));
        }
    }

    public record ModelConfig(@NotNull String modelId, @NotNull String version, @NotNull String type,
                              @NotNull @Valid ModelParameters parameters) {
    }

    public record ModelParameters(@NotNull Integer windowSize, @NotNull Integer forecastHorizonSeconds) {
    }

    public record Prediction(@NotNull Double rps, @NotNull Double cpuPercent, @NotNull Double networkBytesPerSecond) {
    }

    public record Forecast(@NotNull UUID forecastId, @NotNull UUID correlationId,
                           @NotNull @Valid WorkloadIdentity workload, @NotNull @Valid ModelConfig model,
                           @NotNull @Valid Topology topology, @NotNull Instant windowStart, @NotNull Instant windowEnd,
                           @NotNull @Valid Prediction predicted, @NotNull Instant generatedAt,
                           @NotNull Instant targetAt, @NotNull Instant validUntil) {
    }

    public record Policy(@NotNull UUID workloadId, @NotNull UUID policyId, @NotNull Long version,
                         @NotNull @Valid PolicySettings settings) {
        @JsonIgnore
        public boolean isValid() {
            return version > 0 && settings.minReplicas() >= 1 && settings.maxReplicas() >= settings.minReplicas()
                    && Double.isFinite(settings.maxRpsPerReplica()) && settings.maxRpsPerReplica() > 0
                    && settings.cooldownSeconds() >= 0;
        }
    }

    public record PolicySettings(@NotNull Integer minReplicas, @NotNull Integer maxReplicas,
                                 @NotNull Double maxRpsPerReplica, @NotNull Integer cooldownSeconds,
                                 @NotNull Boolean enabled) {
    }

    public enum Decision { SCALE_UP, SCALE_DOWN, NONE }

    public enum Status { REJECTED, NO_ACTION, PLANNED, EXPIRED, EXECUTING, COMPLETED, FAILED }

    public enum PublicationState { NOT_SENT, UNCERTAIN, CONFIRMED }

    public enum Warning { CAPACITY_LIMIT_REACHED }

    public enum Reason {
        INVALID_FORECAST, STALE_FORECAST, WORKLOAD_NOT_REGISTERED, ACCESS_DENIED, POLICY_NOT_FOUND,
        POLICY_DISABLED, INVALID_POLICY, POLICY_CHANGED, WORKLOAD_NOT_READY, STATE_CHANGED, COOLDOWN_ACTIVE,
        TARGET_ALREADY_MET, PLAN_EXPIRED, CONFLICT, START_PUBLICATION_FAILED, DEPENDENCY_UNAVAILABLE,
        SCALING_REQUEST_FAILED, SCALING_RESULT_UNKNOWN, READINESS_TIMEOUT
    }
}
