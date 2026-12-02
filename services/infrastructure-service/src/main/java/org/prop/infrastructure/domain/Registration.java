package org.prop.infrastructure.domain;

import java.util.List;
import java.util.UUID;

public final class Registration {

    private Registration() {
    }

    public record Cluster(UUID clusterId, String clusterRef, String name) {
    }

    public record Identity(UUID workloadId, UUID clusterId, UUID applicationId, String namespace,
                           String deploymentName, String clusterRef) {
    }

    public record ReplicaState(int desiredReplicas, int readyReplicas) {
    }

    public record Workload(Identity identity, boolean authorized, ReplicaState state) {
    }

    public record Edge(UUID sourceWorkloadId, UUID targetWorkloadId) {
    }

    public record Topology(UUID applicationId, List<Identity> workloads, List<Edge> edges) {
    }
}
