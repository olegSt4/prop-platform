package org.prop.execution.domain;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

public final class ExecutionTypes {

    private ExecutionTypes() {
    }

    public record Identity(@NotNull UUID workloadId, @NotNull UUID clusterId, @NotNull UUID applicationId,
                           @NotBlank String namespace, @NotBlank String deploymentName, @NotBlank String clusterRef) {
    }

    public record ReplicaState(@NotNull @PositiveOrZero Integer desiredReplicas,
                               @NotNull @PositiveOrZero Integer readyReplicas) {
        public boolean ready() {
            return desiredReplicas.equals(readyReplicas);
        }

        public boolean atTarget(int target) {
            return ready() && desiredReplicas == target;
        }
    }

    public record Workload(@NotNull @Valid Identity identity, @NotNull Boolean authorized,
                           @NotNull @Valid ReplicaState state) {
    }

    public record Edge(@NotNull UUID sourceWorkloadId, @NotNull UUID targetWorkloadId) {
    }

    public record Topology(@NotNull UUID applicationId, @NotNull List<@NotNull @Valid Identity> workloads,
                           @NotNull List<@NotNull @Valid Edge> edges) {
        public boolean matches(Identity identity) {
            if (!applicationId.equals(identity.applicationId()) || !workloads.contains(identity)) {
                return false;
            }
            var ids = new HashSet<UUID>();
            for (Identity workload : workloads) {
                if (!applicationId.equals(workload.applicationId()) || !ids.add(workload.workloadId())) {
                    return false;
                }
            }
            return edges.stream().allMatch(edge -> ids.contains(edge.sourceWorkloadId())
                    && ids.contains(edge.targetWorkloadId()));
        }
    }

    public record Model(@NotBlank String modelId, @NotBlank String version, @NotBlank String type,
                        @NotNull @Valid Parameters parameters) {
    }

    public record Parameters(@NotNull Integer windowSize, @NotNull Integer forecastHorizonSeconds) {
    }

    public record Prediction(@NotNull Double rps, @NotNull Double cpuPercent, @NotNull Double networkBytesPerSecond) {
        public boolean finite() {
            return Double.isFinite(rps) && Double.isFinite(cpuPercent) && Double.isFinite(networkBytesPerSecond);
        }
    }

    public record Forecast(@NotNull UUID forecastId, @NotNull UUID correlationId, @NotNull @Valid Identity workload,
                           @NotNull @Valid Model model, @NotNull @Valid Topology topology,
                           @NotNull Instant windowStart, @NotNull Instant windowEnd, @NotNull @Valid Prediction predicted,
                           @NotNull Instant generatedAt, @NotNull Instant targetAt, @NotNull Instant validUntil) {
    }

    public record PolicySettings(@NotNull Integer minReplicas, @NotNull Integer maxReplicas,
                                 @NotNull Double maxRpsPerReplica, @NotNull Integer cooldownSeconds,
                                 @NotNull Boolean enabled) {
        public boolean valid() {
            return minReplicas >= 1 && maxReplicas >= minReplicas && Double.isFinite(maxRpsPerReplica)
                    && maxRpsPerReplica > 0 && cooldownSeconds >= 0;
        }
    }

    public record Policy(@NotNull UUID workloadId, @NotNull UUID policyId, @NotNull @Positive Long version,
                         @NotNull @Valid PolicySettings settings) {
    }

    public enum Decision { SCALE_UP, SCALE_DOWN }

    public enum Warning { CAPACITY_LIMIT_REACHED }

    public enum Status { ACTIVE, COMPLETED, FAILED }

    public enum Reason {
        INVALID_FORECAST, WORKLOAD_NOT_REGISTERED, ACCESS_DENIED, POLICY_NOT_FOUND, POLICY_DISABLED,
        INVALID_POLICY, POLICY_CHANGED, WORKLOAD_NOT_READY, STATE_CHANGED, COOLDOWN_ACTIVE, PLAN_EXPIRED, CONFLICT,
        START_PUBLICATION_FAILED, DEPENDENCY_UNAVAILABLE, SCALING_REQUEST_FAILED, SCALING_RESULT_UNKNOWN, READINESS_TIMEOUT
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Operation(UUID operationId, UUID planId, UUID correlationId, Identity workload, int targetReplicas,
                            Status status, Reason reason, ReplicaState observedState, Instant createdAt,
                            Instant completedAt) {
    }
}
